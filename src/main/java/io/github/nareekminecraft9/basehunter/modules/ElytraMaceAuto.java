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
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public class ElytraMaceAuto extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    /** ダイブ・立て直しで、1tickに視点を動かす最大角度(度)。 */
    private static final float MAX_TURN_PER_TICK = 25f;

    /** ダイブ中、地面までの距離がこれを切ったら、攻撃距離外でも立て直す。 */
    private static final double SAFE_GROUND_DISTANCE = 4.0;

    /** 立て直し中に目指す視線の上向き角度(度)。 */
    private static final float RECOVER_PITCH = -30f;

    /** ロケット花火を使う最小間隔(tick)。 */
    private static final int FIREWORK_INTERVAL_TICKS = 20;

    /** 立て直しを諦めるまでの最大tick数。 */
    private static final int RECOVER_TIMEOUT_TICKS = 100;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgDive = settings.createGroup("Dive");
    private final SettingGroup sgRecover = settings.createGroup("Recover");
    private final SettingGroup sgNatural = settings.createGroup("Natural");

    private final Setting<Double> targetRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("target-range")
        .description("この距離以内に、相手が真下にいたら、ダイブを始める。")
        .defaultValue(13.0).min(2).sliderMax(60).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Double> diveAngleTolerance = sgDive.add(new DoubleSetting.Builder()
        .name("angle-tolerance")
        .description("相手が、自分の真下(この角度以内)にいたら、ダイブを始める。")
        .defaultValue(9.0).min(1).sliderMax(60).build());

    private final Setting<Double> hitRange = sgDive.add(new DoubleSetting.Builder()
        .name("hit-range")
        .description("この距離まで近づいたら、メイスで殴る(実際の攻撃可能距離を、超えない)。")
        .defaultValue(3.0).min(1).sliderMax(10).build());

    private final Setting<Boolean> autoRecover = sgRecover.add(new BoolSetting.Builder()
        .name("auto-recover")
        .description("殴ったあと、自動でロケット花火を使い、エリトラを再び開く。")
        .defaultValue(true).build());

    private final Setting<Double> minHeightAboveGround = sgRecover.add(new DoubleSetting.Builder()
        .name("min-height-above-ground")
        .description("ダイブを始めてよい、地面からの最低の高さ。ダイブ中に地面が近づいたら、自動で立て直す。")
        .defaultValue(11.0).min(2).sliderMax(30).build());

    // ---- Natural(自然な動きにするための設定) ----
    private final Setting<Double> diveChance = sgNatural.add(new DoubleSetting.Builder()
        .name("dive-chance")
        .description("条件が揃ったとき、実際にダイブを始める確率(1.0で、必ず始める)。")
        .defaultValue(0.85).min(0.1).sliderMax(1.0).build());

    private final Setting<Integer> reactionDelayMin = sgNatural.add(new IntSetting.Builder()
        .name("reaction-delay-min-ms")
        .description("条件が揃ってから、ダイブを始めるまでの、最短の遅延(ミリ秒)。")
        .defaultValue(100).min(0).sliderMax(1000).build());

    private final Setting<Integer> reactionDelayMax = sgNatural.add(new IntSetting.Builder()
        .name("reaction-delay-max-ms")
        .description("条件が揃ってから、ダイブを始めるまでの、最長の遅延(ミリ秒)。")
        .defaultValue(350).min(0).sliderMax(1500).build());

    private enum State { IDLE, PENDING, DIVING, RECOVERING }
    private State state = State.IDLE;
    private long pendingSince = 0;
    private long pendingDelay = 0;

    private long ticks = 0;
    private long recoverStartedAt = 0;
    private long lastFireworkAt = -100;

    /** ダイブ開始時に狙いを固定する(ダイブ中は、角度の条件を見ない)。 */
    private PlayerEntity lockedTarget = null;

    /** メイスに持ち替える前の、ホットバーのスロット。 */
    private int previousSlot = -1;

    /** 攻撃を依頼して、まだ実行されていない間は true。二重の依頼と、早すぎるスロット復元を防ぐ。 */
    private boolean attackQueued = false;
    private int queuedTicks = 0;

    /** 依頼の世代。古い依頼のコールバックが、新しい状態を書き換えないための印。 */
    private int requestId = 0;

    public ElytraMaceAuto() {
        super(BaseHunterAddon.CATEGORY, "elytra-mace-auto",
            "相手の真上に来たら、急降下してメイスで殴り、自動でエリトラを立て直す。");
    }

    @Override
    public void onActivate() {
        requestId++;
        state = State.IDLE;
        ticks = 0;
        lastFireworkAt = -100;
        lockedTarget = null;
        previousSlot = -1;
        attackQueued = false;
    }

    @Override
    public void onDeactivate() {
        restoreSlot();
        lockedTarget = null;
        state = State.IDLE;
    }

    /** 死亡・リスポーン・ディメンション移動・再接続で、プレイヤーが入れ替わったことを検出する。 */
    private Object lastPlayer = null;

    /** 古いプレイヤーの状態を捨てる。古いスロット番号を、新しいプレイヤーに適用しないため、持ち替えはしない。 */
    private void resetForNewPlayer() {
        requestId++;
        state = State.IDLE;
        lockedTarget = null;
        previousSlot = -1;
        attackQueued = false;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player != lastPlayer) {
            lastPlayer = mc.player;
            resetForNewPlayer();
        }
        if (mc.player == null || mc.world == null) return;
        ticks++;

        switch (state) {
            case IDLE -> tickIdle();
            case PENDING -> tickPending();
            case DIVING -> tickDiving();
            case RECOVERING -> tickRecovering();
        }
    }

    private void tickIdle() {
        if (!isGliding()) return;
        if (estimateHeightAboveGround() < minHeightAboveGround.get()) return;

        PlayerEntity target = findTargetBelow();
        if (target == null) return;

        // 確率で、そもそも反応しないことがある(人間らしい、見逃し・迷い)
        if (Math.random() > diveChance.get()) return;

        // 反応遅延を、ランダムに決める
        int min = reactionDelayMin.get();
        int max = Math.max(min, reactionDelayMax.get());
        pendingDelay = min + (long) (Math.random() * (max - min));
        pendingSince = System.currentTimeMillis();
        state = State.PENDING;
    }

    private void tickPending() {
        // 遅延の間に、対象を見失ったら、やめる
        PlayerEntity target = findTargetBelow();
        if (target == null || !isGliding()) {
            state = State.IDLE;
            return;
        }

        if (System.currentTimeMillis() - pendingSince < pendingDelay) return;

        // メイスが無ければ、ダイブしない。あれば、ここで1回だけ持ち替える
        if (!InvUtils.findInHotbar(Items.MACE).found()) {
            state = State.IDLE;
            return;
        }
        previousSlot = mc.player.getInventory().getSelectedSlot();
        switchToMace();

        lockedTarget = target;
        state = State.DIVING;
        if (notify.get()) {
            ChatUtils.info("ElytraMaceAuto: ダイブ開始 -> %s", target.getName().getString());
        }
    }

    private void tickDiving() {
        if (!isGliding() || !isLockedTargetValid()) {
            beginRecover();
            return;
        }

        // 攻撃を依頼した直後は、実行されるのを待つ(実行前にスロットを戻すと、別の武器で殴ってしまう)
        if (attackQueued) {
            if (++queuedTicks > 5) {
                attackQueued = false;
                requestId++; // 実行されなかった依頼は、後から実行されても、無効にする
            }
            return;
        }

        // 他モジュールに持ち替えられていたら、メイスを持ち直す(このtickは殴らない)
        if (!mc.player.getMainHandStack().isOf(Items.MACE)) {
            switchToMace();
            return;
        }

        // 相手の方へ視線を向け続けて、急降下する
        Vec3d aim = lockedTarget.getBoundingBox().getCenter();
        float[] angles = anglesTo(aim);
        turnToward(angles[0], angles[1]);

        double reach = Math.min(hitRange.get(), mc.player.getEntityInteractionRange());
        if (eyeToBoxDistanceSq(lockedTarget) <= reach * reach
            && mc.player.getAttackCooldownProgress(0.5f) >= 0.9f) {

            final PlayerEntity victim = lockedTarget;
            final Object requester = mc.player;
            attackQueued = true;
            queuedTicks = 0;
            final int id = ++requestId;

            // 回転が反映されてから、この中が実行される。攻撃が終わってから、次の状態へ進む
            Rotations.rotate(angles[0], angles[1], ROTATION_PRIORITY, () -> {
                // 古い依頼は、何も変えずに終わる(新しい状態を、壊さない)
                if (id != requestId) return;
                if (!isActive() || mc.player != requester) {
                    attackQueued = false;
                    return;
                }
                if (mc.player != null && mc.interactionManager != null && victim.isAlive()) {
                    mc.interactionManager.attackEntity(mc.player, victim);
                    mc.player.swingHand(Hand.MAIN_HAND);

                    if (notify.get()) {
                        ChatUtils.info("ElytraMaceAuto: ヒット -> %s", victim.getName().getString());
                    }
                }

                attackQueued = false;
                if (autoRecover.get()) {
                    beginRecover();
                } else {
                    finish();
                }
            });
            return;
        }

        // 攻撃距離に入らないまま地面が近づいたら、立て直す
        if (estimateHeightAboveGround() < SAFE_GROUND_DISTANCE) {
            beginRecover();
        }
    }

    private void tickRecovering() {
        if (mc.player.isOnGround() || !isGliding() || ticks - recoverStartedAt > RECOVER_TIMEOUT_TICKS) {
            finish();
            return;
        }

        // 視線を上へ向けてから、ロケット花火で加速する(下向きのまま使うと、地面に突っ込むため)
        turnToward(mc.player.getYaw(), RECOVER_PITCH);

        if (autoRecover.get()
            && mc.player.getPitch() <= RECOVER_PITCH + 20f
            && ticks - lastFireworkAt >= FIREWORK_INTERVAL_TICKS) {
            useFirework();
            lastFireworkAt = ticks;
        }

        if (mc.player.getVelocity().y > -0.2) {
            finish();
        }
    }

    private void beginRecover() {
        requestId++;
        attackQueued = false;
        state = State.RECOVERING;
        recoverStartedAt = ticks;
    }

    private void finish() {
        requestId++;
        attackQueued = false;
        restoreSlot();
        lockedTarget = null;
        state = State.IDLE;
    }

    private boolean isGliding() {
        return mc.player.isGliding();
    }

    private boolean isLockedTargetValid() {
        if (lockedTarget == null || !lockedTarget.isAlive() || lockedTarget.isSpectator()) return false;
        if (Friends.get().isFriend(lockedTarget)) return false;
        double limit = targetRange.get() * 1.5;
        return mc.player.squaredDistanceTo(lockedTarget) <= limit * limit;
    }

    private PlayerEntity findTargetBelow() {
        double rangeSq = targetRange.get() * targetRange.get();
        PlayerEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;
            if (p.getY() >= mc.player.getY()) continue;

            double distSq = mc.player.squaredDistanceTo(p);
            if (distSq > rangeSq || distSq >= bestDistSq) continue;
            if (!isRoughlyBelow(p)) continue;

            best = p;
            bestDistSq = distSq;
        }
        return best;
    }

    private boolean isRoughlyBelow(Entity e) {
        double dx = e.getX() - mc.player.getX();
        double dz = e.getZ() - mc.player.getZ();
        double horizontalDist = Math.sqrt(dx * dx + dz * dz);
        double verticalDist = mc.player.getY() - e.getY();

        if (verticalDist <= 0) return false;

        double angleFromVertical = Math.toDegrees(Math.atan2(horizontalDist, verticalDist));
        return angleFromVertical <= diveAngleTolerance.get();
    }

    private double estimateHeightAboveGround() {
        BlockPos pos = mc.player.getBlockPos();
        for (int dy = 0; dy < 60; dy++) {
            if (!mc.world.getBlockState(pos.down(dy)).isAir()) {
                return dy;
            }
        }
        return 60;
    }

    // ---------------------------------------------------------------- 視線・距離

    /** 自分の目から、指定した点へ向く、[yaw, pitch]。 */
    private float[] anglesTo(Vec3d point) {
        Vec3d eyes = mc.player.getEyePos();
        double dx = point.x - eyes.x, dy = point.y - eyes.y, dz = point.z - eyes.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float currentYaw = mc.player.getYaw();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        yaw = currentYaw + MathHelper.wrapDegrees(yaw - currentYaw);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        return new float[]{yaw, pitch};
    }

    /** 1tickに動かす角度を制限しながら、視線を目標へ近づける(エリトラの進行方向を変える)。 */
    private void turnToward(float yaw, float pitch) {
        float dYaw = MathHelper.wrapDegrees(yaw - mc.player.getYaw());
        float dPitch = pitch - mc.player.getPitch();

        mc.player.setYaw(mc.player.getYaw() + MathHelper.clamp(dYaw, -MAX_TURN_PER_TICK, MAX_TURN_PER_TICK));
        float newPitch = mc.player.getPitch() + MathHelper.clamp(dPitch, -MAX_TURN_PER_TICK, MAX_TURN_PER_TICK);
        mc.player.setPitch(MathHelper.clamp(newPitch, -90f, 90f));
    }

    private double eyeToBoxDistanceSq(Entity e) {
        Vec3d eyes = mc.player.getEyePos();
        Box box = e.getBoundingBox();
        double x = MathHelper.clamp(eyes.x, box.minX, box.maxX);
        double y = MathHelper.clamp(eyes.y, box.minY, box.maxY);
        double z = MathHelper.clamp(eyes.z, box.minZ, box.maxZ);
        return eyes.squaredDistanceTo(x, y, z);
    }

    // ---------------------------------------------------------------- アイテム

    private void switchToMace() {
        FindItemResult result = InvUtils.findInHotbar(Items.MACE);
        if (result.found()) {
            InvUtils.swap(result.slot(), false);
        }
    }

    private void restoreSlot() {
        if (previousSlot >= 0 && mc.player != null) {
            InvUtils.swap(previousSlot, false);
        }
        previousSlot = -1;
    }

    private void useFirework() {
        FindItemResult result = InvUtils.findInHotbar(Items.FIREWORK_ROCKET);
        if (!result.found()) return;

        InvUtils.swap(result.slot(), true);
        mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        InvUtils.swapBack();
    }
}
