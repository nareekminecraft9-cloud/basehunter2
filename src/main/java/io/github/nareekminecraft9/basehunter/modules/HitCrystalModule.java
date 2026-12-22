package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.UUID;

public class HitCrystalModule extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    /** クリスタル設置の最小間隔(tick)。 */
    private static final int PLACE_COOLDOWN_TICKS = 10;

    /** 設置したクリスタルの実体が現れるのを待つ最大tick数。 */
    private static final int CONFIRM_TIMEOUT_TICKS = 20;

    /** 破壊を依頼してから、実行されるまでの間、次の依頼を止める tick 数。 */
    private static final int BREAK_GUARD_TICKS = 3;

    /** 剣として扱うアイテム(強い順)。 */
    private static final Item[] SWORDS = {
        Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
        Items.STONE_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD
    };

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgAim = settings.createGroup("Aim-Sync");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range").defaultValue(3.0).min(1).sliderMax(6).build());

    private final Setting<Double> airborneThreshold = sgGeneral.add(new DoubleSetting.Builder()
        .name("airborne-velocity-threshold")
        .description("相手の、上向きの速度が、これを超えたら「浮いている」と判定する。")
        .defaultValue(0.15).min(0.01).sliderMax(1.0).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    // ---- Aim-Sync(AimAssist/WTapとの、連携) ----
    private final Setting<Boolean> requireAimLock = sgAim.add(new BoolSetting.Builder()
        .name("require-aim-lock")
        .description("照準が、相手に、合っているときだけ、剣で殴る(AimAssistと、連携)。")
        .defaultValue(true).build());

    private final Setting<Double> aimToleranceDegrees = sgAim.add(new DoubleSetting.Builder()
        .name("aim-tolerance-degrees")
        .defaultValue(15.0).min(1).sliderMax(90).build());

    private final Setting<Boolean> crystalIgnoresAim = sgAim.add(new BoolSetting.Builder()
        .name("crystal-ignores-aim")
        .description("クリスタル設置は、照準に、関係なく、浮いた瞬間、即座に行う(爆発判定は、視点に、依存しないため)。")
        .defaultValue(true).build());

    private long ticks = 0;
    private long lastPlaceAt = -100;

    /** 浮遊判定用。対象の前tickのY座標を覚える(リモートプレイヤーの速度は、当てにならないため)。 */
    private UUID lastTargetId = null;
    private double lastTargetY = 0;

    /** 設置を発行したクリスタルの座標と時刻。実体が現れたら、壊して完了とする。 */
    private BlockPos pendingCrystal = null;
    private long pendingSince = 0;

    /** この時刻(tick)までは、破壊を依頼済みとして、次の依頼をしない。 */
    private long breakGuardUntil = 0;

    /** 破壊依頼の世代。古い依頼のコールバックが、後から実行されないための印。 */
    private int requestId = 0;

    public HitCrystalModule() {
        super(BaseHunterAddon.CATEGORY, "hit-crystal",
            "照準が合ったら剣で殴り、浮いた瞬間にクリスタルを設置して爆発させる。");
    }

    @Override
    public void onActivate() {
        requestId++;
        breakGuardUntil = 0;
        ticks = 0;
        lastPlaceAt = -100;
        lastTargetId = null;
        pendingCrystal = null;
    }

    @Override
    public void onDeactivate() {
        requestId++;
        lastTargetId = null;
        pendingCrystal = null;
    }

    private ClientWorld lastWorld = null;

    private void resetWorldState() {
        requestId++;
        pendingCrystal = null;
        lastTargetId = null;
        breakGuardUntil = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        // ワールド(ディメンション)が変わったら、旧ワールドの座標や処理待ちの状態を捨てる
        if (mc.world != lastWorld) {
            lastWorld = mc.world;
            resetWorldState();
        }
        if (mc.player == null || mc.world == null) return;
        ticks++;

        PlayerEntity target = findNearestTarget();
        if (target == null) {
            lastTargetId = null;
            return;
        }

        // 前tickからのY座標の変化量で、浮いたかどうかを判定する
        double dy = 0;
        if (target.getUuid().equals(lastTargetId)) dy = target.getY() - lastTargetY;
        lastTargetId = target.getUuid();
        lastTargetY = target.getY();

        // 設置済みのクリスタルがあれば、壊して完了とする
        if (pendingCrystal != null && breakPendingCrystal()) return;

        boolean airborne = dy > airborneThreshold.get();
        BlockPos obsidianSpot = findNearbyObsidianTop(target);

        if (airborne && obsidianSpot != null) {
            // クリスタル設置は、見た目の、照準より、タイミングが、重要なため、
            // crystal-ignores-aimがONなら、エイムの、判定を、スキップする
            boolean ready = pendingCrystal == null && ticks - lastPlaceAt >= PLACE_COOLDOWN_TICKS;
            if (ready && (crystalIgnoresAim.get() || isAimedAt(target))) {
                if (placeCrystal(obsidianSpot) && notify.get()) {
                    ChatUtils.info("HitCrystal: 浮いた瞬間を検知 -> クリスタル設置");
                }
            }
            return;
        }

        meleeAttack(target);
    }

    // ---------------------------------------------------------------- 近接攻撃

    private void meleeAttack(PlayerEntity target) {
        double reach = Math.min(range.get(), mc.player.getEntityInteractionRange());
        if (eyeToBoxDistanceSq(target) > reach * reach) return;

        // 剣での、近接攻撃は、照準が、合っているときだけ
        if (requireAimLock.get() && !isAimedAt(target)) return;

        // 持ち替えは1回だけ。持ち替えたtickは、クールダウンがリセットされるため殴らない
        if (!isHoldingSword() && switchToSword()) return;

        if (mc.player.getAttackCooldownProgress(0.5f) < 0.9f) return;

        rotateTo(target.getBoundingBox().getCenter(), () -> {
            if (mc.player == null || mc.interactionManager == null || !target.isAlive()) return;
            mc.interactionManager.attackEntity(mc.player, target);
            mc.player.swingHand(Hand.MAIN_HAND);
        });
    }

    private boolean isHoldingSword() {
        Item held = mc.player.getMainHandStack().getItem();
        for (Item sword : SWORDS) {
            if (held == sword) return true;
        }
        return false;
    }

    /** ホットバーの剣に持ち替えたら true。剣が無ければ false。 */
    private boolean switchToSword() {
        for (Item sword : SWORDS) {
            FindItemResult result = InvUtils.findInHotbar(sword);
            if (result.found()) {
                InvUtils.swap(result.slot(), false);
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- クリスタル

    /** 設置したクリスタルが現れていれば、壊して true を返す。 */
    private boolean breakPendingCrystal() {
        // 破壊を依頼した直後は、実行されるのを待つ
        if (ticks < breakGuardUntil) return true;

        List<EndCrystalEntity> crystals = mc.world.getEntitiesByClass(
            EndCrystalEntity.class, new Box(pendingCrystal), e -> e.isAlive());

        if (crystals.isEmpty()) {
            // 反映されなかった(失敗)
            if (ticks - pendingSince > CONFIRM_TIMEOUT_TICKS) pendingCrystal = null;
            return false;
        }

        EndCrystalEntity crystal = crystals.get(0);
        double reach = mc.player.getEntityInteractionRange();
        if (eyeToBoxDistanceSq(crystal) > reach * reach) {
            if (ticks - pendingSince > CONFIRM_TIMEOUT_TICKS) pendingCrystal = null;
            return false;
        }

        breakGuardUntil = ticks + BREAK_GUARD_TICKS;
        final int id = ++requestId;

        // 攻撃が実行されたときにだけ、「完了」として扱う(実行されなければ、次のtickで、やり直す)
        rotateTo(crystal.getBoundingBox().getCenter(), () -> {
            if (id != requestId || mc.player == null || mc.interactionManager == null || !crystal.isAlive()) return;
            mc.interactionManager.attackEntity(mc.player, crystal);
            mc.player.swingHand(Hand.MAIN_HAND);

            pendingCrystal = null;
            breakGuardUntil = 0;
            if (notify.get()) {
                ChatUtils.info("HitCrystal: クリスタルを爆破");
            }
        });
        return true;
    }

    /** クリスタルの設置を発行できたら true。 */
    private boolean placeCrystal(BlockPos spot) {
        FindItemResult result = InvUtils.findInHotbar(Items.END_CRYSTAL);
        if (!result.found()) return false;

        Vec3d hitPos = new Vec3d(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
        BlockHitResult hit = new BlockHitResult(hitPos, Direction.UP, spot.down(), false);
        int slot = result.slot();

        pendingCrystal = spot;
        pendingSince = ticks;
        lastPlaceAt = ticks;

        rotateTo(hitPos, () -> {
            if (mc.player == null || mc.world == null) return;
            InvUtils.swap(slot, true);
            BlockUtils.interact(hit, Hand.MAIN_HAND, true);
            InvUtils.swapBack();
        });
        return true;
    }

    /** 黒曜石・岩盤の上で、クリスタルを置ける場所を探す。 */
    private BlockPos findNearbyObsidianTop(PlayerEntity target) {
        BlockPos base = target.getBlockPos();
        BlockPos[] candidates = {
            base, base.north(), base.south(), base.east(), base.west()
        };

        double limit = Math.min(range.get() + 2, mc.player.getBlockInteractionRange());

        for (BlockPos spot : candidates) {
            Block belowBlock = mc.world.getBlockState(spot.down()).getBlock();

            // クリスタルは、黒曜石か岩盤の上にしか置けない
            boolean validBase = belowBlock == Blocks.OBSIDIAN || belowBlock == Blocks.BEDROCK;
            if (!validBase) continue;
            if (!mc.world.getBlockState(spot).isAir()) continue;
            if (!mc.world.getBlockState(spot.up()).isAir()) continue;

            Box box = new Box(spot.getX(), spot.getY(), spot.getZ(),
                spot.getX() + 1, spot.getY() + 2, spot.getZ() + 1);
            if (!mc.world.getOtherEntities(null, box).isEmpty()) continue;

            if (mc.player.getEyePos().distanceTo(Vec3d.ofCenter(spot)) > limit) continue;
            return spot;
        }
        return null;
    }

    // ---------------------------------------------------------------- 対象・照準

    private PlayerEntity findNearestTarget() {
        double searchRange = range.get() + 3;
        double rangeSq = searchRange * searchRange;
        PlayerEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;

            double distSq = mc.player.squaredDistanceTo(p);
            if (distSq > rangeSq || distSq >= bestDistSq) continue;

            best = p;
            bestDistSq = distSq;
        }
        return best;
    }

    // 自分の、今の、視線の、向きと、相手への、方向の、角度差を、計算する(WTapと同じロジック)
    private boolean isAimedAt(PlayerEntity target) {
        Vec3d eyes = mc.player.getEyePos();
        Vec3d targetPos = target.getBoundingBox().getCenter();

        double dx = targetPos.x - eyes.x;
        double dy = targetPos.y - eyes.y;
        double dz = targetPos.z - eyes.z;
        double horizontalDist = Math.sqrt(dx * dx + dz * dz);

        float desiredYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        float desiredPitch = (float) -Math.toDegrees(Math.atan2(dy, horizontalDist));

        float yawDiff = MathHelper.wrapDegrees(desiredYaw - mc.player.getYaw());
        float pitchDiff = desiredPitch - mc.player.getPitch();

        double angleDiff = Math.sqrt(yawDiff * yawDiff + pitchDiff * pitchDiff);
        return angleDiff <= aimToleranceDegrees.get();
    }

    private void rotateTo(Vec3d point, Runnable action) {
        Vec3d eyes = mc.player.getEyePos();
        double dx = point.x - eyes.x, dy = point.y - eyes.y, dz = point.z - eyes.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float currentYaw = mc.player.getYaw();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        yaw = currentYaw + MathHelper.wrapDegrees(yaw - currentYaw);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));

        Rotations.rotate(yaw, pitch, ROTATION_PRIORITY, action);
    }

    private double eyeToBoxDistanceSq(Entity e) {
        Vec3d eyes = mc.player.getEyePos();
        Box box = e.getBoundingBox();
        double x = MathHelper.clamp(eyes.x, box.minX, box.maxX);
        double y = MathHelper.clamp(eyes.y, box.minY, box.maxY);
        double z = MathHelper.clamp(eyes.z, box.minZ, box.maxZ);
        return eyes.squaredDistanceTo(x, y, z);
    }
}
