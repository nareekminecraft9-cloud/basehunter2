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
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

public class CrystalAuraPlus extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    /** 設置の結果(ブロック・クリスタルの出現)を待つ最大tick数。過ぎたら失敗として扱う。 */
    private static final int CONFIRM_TIMEOUT_TICKS = 10;

    /** クリスタルを壊す間隔(tick)。 */
    private static final int BREAK_COOLDOWN_TICKS = 2;

    /** 上限回数まで設置した後、次のサイクルを始めるまでの待機tick数。 */
    private static final int CYCLE_COOLDOWN_TICKS = 20;

    /** エンドクリスタルの爆発威力。 */
    private static final double CRYSTAL_POWER = 6.0;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgObsidian = settings.createGroup("AutoObsidian");
    private final SettingGroup sgMulti = settings.createGroup("Multi-Place");
    private final SettingGroup sgSafety = settings.createGroup("Safety");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range").defaultValue(4.3).min(1).sliderMax(8).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Boolean> autoObsidian = sgObsidian.add(new BoolSetting.Builder()
        .name("auto-obsidian")
        .description("近くに、黒曜石が、置ける場所が、あれば、自動で、設置する。")
        .defaultValue(true).build());

    private final Setting<Integer> minObsidianInInv = sgObsidian.add(new IntSetting.Builder()
        .name("min-obsidian-in-inventory")
        .defaultValue(4).min(0).sliderMax(20).build());

    private final Setting<Integer> placesPerActivation = sgMulti.add(new IntSetting.Builder()
        .name("places-per-activation")
        .defaultValue(4).min(1).sliderMax(10).build());

    private final Setting<Integer> placeDelayTicks = sgMulti.add(new IntSetting.Builder()
        .name("place-delay-ticks")
        .description("1個、置くごとの、待ち時間(tick)。速さを、優先するなら、1。")
        .defaultValue(1).min(1).sliderMax(10).build());

    private final Setting<Double> minDamage = sgSafety.add(new DoubleSetting.Builder()
        .name("min-damage").defaultValue(6.0).min(1).sliderMax(30).build());

    private final Setting<Double> maxSelfDamage = sgSafety.add(new DoubleSetting.Builder()
        .name("max-self-damage").defaultValue(6.0).min(1).sliderMax(30).build());

    private long ticks = 0;
    private int tickCounter = 0;
    private int placedThisCycle = 0;
    private long cycleResetAt = 0;
    private long lastBreakAt = -100;

    /** 設置を発行した黒曜石の座標と、その時刻。反映されるまで次の設置をしない。 */
    private BlockPos pendingObsidian = null;
    private long pendingObsidianSince = 0;

    /** 設置を発行したクリスタルの座標と、その時刻。実体が出現したら、設置成功として数える。 */
    private BlockPos pendingCrystal = null;
    private long pendingCrystalSince = 0;

    public CrystalAuraPlus() {
        super(BaseHunterAddon.CATEGORY, "crystal-aura-plus",
            "本物の爆発計算で、自動で黒曜石を設置し、クリスタルを連続で設置する。");
    }

    @Override
    public void onActivate() {
        ticks = 0;
        tickCounter = 0;
        placedThisCycle = 0;
        cycleResetAt = 0;
        lastBreakAt = -100;
        pendingObsidian = null;
        pendingCrystal = null;
    }

    private ClientWorld lastWorld = null;

    private void resetWorldState() {
        placedThisCycle = 0;
        tickCounter = 0;
        cycleResetAt = 0;
        pendingObsidian = null;
        pendingCrystal = null;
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
            placedThisCycle = 0;
            pendingObsidian = null;
            pendingCrystal = null;
            return;
        }

        // 1. 発行済みの設置が、実際に反映されたかを確認する
        confirmPendingCrystal(target);

        // 2. 設置済みのクリスタルを、条件を満たすものから壊す(設置上限に達していても行う)
        if (breakCrystals(target)) return;

        // 3. 上限まで設置したら、一定時間たってからサイクルをやり直す
        if (placedThisCycle >= placesPerActivation.get()) {
            if (ticks < cycleResetAt) return;
            placedThisCycle = 0;
        }

        tickCounter++;
        if (tickCounter < placeDelayTicks.get()) return;
        tickCounter = 0;

        // 設置結果の反映待ち
        if (pendingCrystal != null) return;
        if (pendingObsidian != null) {
            if (mc.world.getBlockState(pendingObsidian).isOf(Blocks.OBSIDIAN)) {
                pendingObsidian = null;
            } else if (ticks - pendingObsidianSince > CONFIRM_TIMEOUT_TICKS) {
                pendingObsidian = null;
            } else {
                return;
            }
        }

        FindItemResult crystalItem = InvUtils.findInHotbar(Items.END_CRYSTAL);
        if (!crystalItem.found()) return;

        BlockPos spot = findExistingBaseSpot(target);
        if (spot != null) {
            placeCrystal(spot, crystalItem);
            return;
        }

        if (autoObsidian.get()) {
            tryPlaceObsidian(target);
        }
    }

    // ---------------------------------------------------------------- 破壊・確認

    private void confirmPendingCrystal(PlayerEntity target) {
        if (pendingCrystal == null) return;

        boolean appeared = !mc.world.getEntitiesByClass(
            EndCrystalEntity.class, new Box(pendingCrystal), e -> true).isEmpty();

        if (appeared) {
            pendingCrystal = null;
            placedThisCycle++;
            if (placedThisCycle >= placesPerActivation.get()) {
                cycleResetAt = ticks + CYCLE_COOLDOWN_TICKS;
            }
            if (notify.get()) {
                ChatUtils.info("CrystalAuraPlus: 設置 %d/%d -> %s",
                    placedThisCycle, placesPerActivation.get(), target.getName().getString());
            }
        } else if (ticks - pendingCrystalSince > CONFIRM_TIMEOUT_TICKS) {
            // 設置が反映されなかった(失敗)
            pendingCrystal = null;
        }
    }

    /** 壊すべきクリスタルがあれば、回転してから攻撃し、true を返す。 */
    private boolean breakCrystals(PlayerEntity target) {
        if (ticks - lastBreakAt < BREAK_COOLDOWN_TICKS) return false;

        double reach = Math.min(range.get(), mc.player.getEntityInteractionRange());
        double reachSq = reach * reach;

        EndCrystalEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof EndCrystalEntity crystal)) continue;
            if (!crystal.isAlive()) continue;

            double distSq = eyeToBoxDistanceSq(crystal);
            if (distSq > reachSq || distSq >= bestDistSq) continue;
            if (!damageOk(new Vec3d(crystal.getX(), crystal.getY(), crystal.getZ()), target)) continue;

            best = crystal;
            bestDistSq = distSq;
        }

        if (best == null) return false;

        final EndCrystalEntity toBreak = best;
        lastBreakAt = ticks;

        rotateTo(toBreak.getBoundingBox().getCenter(), () -> {
            if (mc.player == null || mc.interactionManager == null || !toBreak.isAlive()) return;
            mc.interactionManager.attackEntity(mc.player, toBreak);
            mc.player.swingHand(Hand.MAIN_HAND);
        });
        return true;
    }

    // ---------------------------------------------------------------- 設置

    private PlayerEntity findNearestTarget() {
        double rangeSq = range.get() * range.get();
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

    private BlockPos[] candidateSpots(Entity target) {
        BlockPos base = target.getBlockPos();
        return new BlockPos[]{
            base,
            base.north(), base.south(), base.east(), base.west(),
            base.north().east(), base.north().west(),
            base.south().east(), base.south().west()
        };
    }

    /** すでに黒曜石・岩盤の土台がある場所のうち、設置できてダメージ条件も満たす場所。 */
    private BlockPos findExistingBaseSpot(PlayerEntity target) {
        for (BlockPos spot : candidateSpots(target)) {
            if (!isCrystalSpotFree(spot)) continue;
            if (!isValidBase(mc.world.getBlockState(spot.down()).getBlock())) continue;
            if (!withinReach(spot)) continue;
            if (!damageOk(crystalPos(spot), target)) continue;
            return spot;
        }
        return null;
    }

    private void tryPlaceObsidian(PlayerEntity target) {
        FindItemResult obsidian = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!obsidian.found()) return;
        if (countItem(Items.OBSIDIAN) <= minObsidianInInv.get()) return;

        for (BlockPos spot : candidateSpots(target)) {
            BlockPos below = spot.down();

            if (!isCrystalSpotFree(spot)) continue;
            if (!mc.world.getBlockState(below).isAir()) continue;
            if (!withinReach(spot) || !withinReach(below)) continue;
            if (!damageOk(crystalPos(spot), target)) continue;

            // 黒曜石の設置と、クリスタルの設置は、別のtickに行う(反映を待つため)
            if (BlockUtils.place(below, obsidian, true, ROTATION_PRIORITY, true, true)) {
                pendingObsidian = below;
                pendingObsidianSince = ticks;
                return;
            }
        }
    }

    private void placeCrystal(BlockPos spot, FindItemResult crystalItem) {
        Vec3d hitPos = new Vec3d(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
        BlockHitResult hit = new BlockHitResult(hitPos, Direction.UP, spot.down(), false);
        int slot = crystalItem.slot();

        pendingCrystal = spot;
        pendingCrystalSince = ticks;

        rotateTo(hitPos, () -> {
            if (mc.player == null || mc.world == null) return;
            InvUtils.swap(slot, true);
            BlockUtils.interact(hit, Hand.MAIN_HAND, true);
            InvUtils.swapBack();
        });
    }

    /** クリスタルは、黒曜石か岩盤の上にしか置けない。 */
    private boolean isValidBase(Block block) {
        return block == Blocks.OBSIDIAN || block == Blocks.BEDROCK;
    }

    /** クリスタルを置ける空間か(2マス分が空気で、エンティティが重なっていない)。 */
    private boolean isCrystalSpotFree(BlockPos spot) {
        if (!mc.world.getBlockState(spot).isAir()) return false;
        if (!mc.world.getBlockState(spot.up()).isAir()) return false;

        Box box = new Box(spot.getX(), spot.getY(), spot.getZ(),
            spot.getX() + 1, spot.getY() + 2, spot.getZ() + 1);
        return mc.world.getOtherEntities(null, box).isEmpty();
    }

    private boolean withinReach(BlockPos pos) {
        double limit = Math.min(range.get() + 1.5, mc.player.getBlockInteractionRange());
        return mc.player.getEyePos().distanceTo(Vec3d.ofCenter(pos)) <= limit;
    }

    private int countItem(net.minecraft.item.Item item) {
        int total = 0;
        for (int i = 0; i < mc.player.getInventory().size(); i++) {
            if (mc.player.getInventory().getStack(i).getItem() == item) {
                total += mc.player.getInventory().getStack(i).getCount();
            }
        }
        return total;
    }

    // ---------------------------------------------------------------- 回転・距離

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

    // ---------------------------------------------------------------- ダメージ推定

    /** クリスタルを置いたとき、爆発が起きる位置(クリスタル実体の位置)。 */
    private Vec3d crystalPos(BlockPos spot) {
        return new Vec3d(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
    }

    private boolean damageOk(Vec3d explosionPos, Entity target) {
        double targetDmg = calculateDamage(explosionPos, target);
        if (targetDmg < minDamage.get()) return false;
        return calculateDamage(explosionPos, mc.player) <= maxSelfDamage.get();
    }

    /**
     * バニラの爆発式による推定ダメージ(遮蔽・防具を考慮。難易度・エンチャント・効果は未考慮)。
     */
    private double calculateDamage(Vec3d explosionPos, Entity entity) {
        Box box = entity.getBoundingBox();
        Vec3d center = box.getCenter();

        Vec3d[] points = {
            center,
            new Vec3d(box.minX, box.minY, box.minZ),
            new Vec3d(box.minX, box.minY, box.maxZ),
            new Vec3d(box.minX, box.maxY, box.minZ),
            new Vec3d(box.minX, box.maxY, box.maxZ),
            new Vec3d(box.maxX, box.minY, box.minZ),
            new Vec3d(box.maxX, box.maxY, box.maxZ)
        };

        // 爆発が届かない距離なら、遮蔽の判定(レイキャスト)をする前に、打ち切る
        double distanceRatio = explosionPos.distanceTo(center) / (CRYSTAL_POWER * 2.0);
        if (distanceRatio > 1.0) return 0;

        int visible = 0;
        for (Vec3d p : points) {
            if (hasLineOfSight(explosionPos, p)) visible++;
        }
        double exposure = (double) visible / points.length;

        double impact = (1.0 - distanceRatio) * exposure;
        double damage = (impact * impact + impact) / 2.0 * 7.0 * CRYSTAL_POWER + 1.0;

        if (entity instanceof LivingEntity living) {
            double armor = living.getArmor();
            double reduction = Math.min(20.0, Math.max(armor / 5.0, armor - damage / 2.0));
            damage *= 1.0 - reduction / 25.0;
        }
        return Math.max(0, damage);
    }

    private boolean hasLineOfSight(Vec3d from, Vec3d to) {
        var hit = mc.world.raycast(new RaycastContext(
            from, to,
            RaycastContext.ShapeType.COLLIDER,
            RaycastContext.FluidHandling.NONE,
            mc.player));
        return hit.getType() == HitResult.Type.MISS
            || hit.getPos().distanceTo(from) >= from.distanceTo(to) - 0.1;
    }

    @Override
    public String getInfoString() {
        return placedThisCycle + "/" + placesPerActivation.get();
    }
}
