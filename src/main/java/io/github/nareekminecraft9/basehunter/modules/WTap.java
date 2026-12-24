package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.input.Input;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public class WTap extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    /** 攻撃を依頼してから、実行されるまでの間、次の依頼を止める tick 数。 */
    private static final int QUEUE_GUARD_TICKS = 3;

    /** 攻撃後、相手が近すぎる間は、Wキーを離したままにする。その延長の上限(tick)。 */
    private static final int MAX_EXTRA_RELEASE_TICKS = 10;

    /** 横移動(ストレイフ)の種類。 */
    public enum StrafeMode {
        /** 何もしない。 */
        OFF,
        /** 相手の周りを、同じ向きに回り込む(視点は、AimAssist などで、相手に向け続ける)。 */
        CIRCLE,
        /** 左右を、ランダムな間隔で、切り替える。 */
        LEFT_RIGHT
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgCombo = settings.createGroup("Combo");
    private final SettingGroup sgAim = settings.createGroup("Aim-Sync");
    private final SettingGroup sgStrafe = settings.createGroup("Strafe");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("この距離以内の相手を、自動で、攻撃する。")
        .defaultValue(3.0).min(1).sliderMax(6).build());

    private final Setting<Integer> releaseTicks = sgGeneral.add(new IntSetting.Builder()
        .name("release-ticks")
        .description("攻撃後、Wキーを、離す長さ(tick)。")
        .defaultValue(2).min(1).sliderMax(10).build());

    private final Setting<Double> repressDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("repress-distance")
        .description("攻撃後、相手がこの距離より近い間は、Wキーを離したままにする(近づきすぎて、反撃を受けないため。最大10tick)。0で無効。")
        .defaultValue(0.0).min(0).sliderMax(4).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(false).build());

    private final Setting<Integer> attackCooldownTicks = sgCombo.add(new IntSetting.Builder()
        .name("attack-cooldown-ticks")
        .defaultValue(10).min(1).sliderMax(30).build());

    private final Setting<Boolean> autoWalkToTarget = sgCombo.add(new BoolSetting.Builder()
        .name("auto-walk-to-target")
        .defaultValue(true).build());

    private final Setting<Boolean> requireSprint = sgCombo.add(new BoolSetting.Builder()
        .name("require-sprint")
        .description("ダッシュしているときだけ攻撃する(ダッシュ攻撃の、ノックバックを、確実に出すため)。")
        .defaultValue(false).build());

    // ---- Aim-Sync(AimAssistとの、連携) ----
    private final Setting<Boolean> requireAimLock = sgAim.add(new BoolSetting.Builder()
        .name("require-aim-lock")
        .description("照準が、相手に、ある程度、合っているときだけ、攻撃する(AimAssistと、連携)。")
        .defaultValue(true).build());

    private final Setting<Double> aimToleranceDegrees = sgAim.add(new DoubleSetting.Builder()
        .name("aim-tolerance-degrees")
        .description("この角度以内に、照準が、向いていれば、「合っている」と、判定する。")
        .defaultValue(15.0).min(1).sliderMax(90).build());

    // ---- Strafe(横移動) ----
    private final Setting<StrafeMode> strafeMode = sgStrafe.add(new EnumSetting.Builder<StrafeMode>()
        .name("strafe-mode")
        .description("OFF: 何もしない / CIRCLE: 相手の周りを回り込む / LEFT_RIGHT: 左右に、切り替えながら動く。視点は、AimAssist などで、相手に向けておく。")
        .defaultValue(StrafeMode.OFF).build());

    private final Setting<Double> strafeRange = sgStrafe.add(new DoubleSetting.Builder()
        .name("strafe-range")
        .description("この距離以内に、相手がいるときだけ、横に動く。")
        .defaultValue(4.0).min(1).sliderMax(8).build());

    private final Setting<Integer> strafeSwitchTicks = sgStrafe.add(new IntSetting.Builder()
        .name("strafe-switch-ticks")
        .description("LEFT_RIGHT で、左右を切り替える、おおよその間隔(tick)。毎回、少しランダムにずらす。")
        .defaultValue(10).min(3).sliderMax(40).build());

    private int attackCooldown = 0;

    /** 依頼の世代。古い依頼のコールバックが、新しい状態(キー操作)を書き換えないための印。 */
    private int requestId = 0;
    private boolean releasing = false;
    private int releaseCounter = 0;

    /** auto-walk-to-target が、Wキーを押している状態か。 */
    private boolean autoWalking = false;

    /** 最後に殴った相手。攻撃後に、相手との距離を測るために使う。 */
    private PlayerEntity lastVictim = null;

    /** 横移動のキー(A/D)を、こちらで押している状態か。 */
    private boolean strafing = false;

    /** 回避の向き。1 = 右、-1 = 左、0 = まだ決めていない。 */
    private int strafeDir = 0;

    /** LEFT_RIGHT で、次に向きを切り替えるまでの、残りtick。 */
    private int strafeTimer = 0;

    public WTap() {
        super(BaseHunterAddon.CATEGORY, "w-tap",
            "照準が、相手に、合ったときだけ、自動攻撃しながら、Wキーをタップして、コンボを安定させる。");
    }

    @Override
    public void onActivate() {
        requestId++;
        attackCooldown = 0;
        releasing = false;
        releaseCounter = 0;
        autoWalking = false;
        lastVictim = null;
        strafing = false;
        strafeDir = 0;
    }

    @Override
    public void onDeactivate() {
        requestId++;
        releasing = false;
        autoWalking = false;
        lastVictim = null;
        strafeDir = 0;
        stopStrafe();
        restoreForwardKey();
    }

    /** Wキーを、離している最中か。SprintPlus が、ダッシュの再開を、待つために参照する。 */
    public boolean isReleasing() {
        return releasing;
    }

    /** 死亡・リスポーン・ディメンション移動・再接続で、プレイヤーが入れ替わったことを検出する。 */
    private Object lastPlayer = null;

    /** 古いプレイヤーの状態を捨てる。古いスロット番号を、新しいプレイヤーに適用しないため、持ち替えはしない。 */
    private void resetForNewPlayer() {
        requestId++;
        releasing = false;
        releaseCounter = 0;
        autoWalking = false;
        attackCooldown = 0;
        lastVictim = null;
        strafeDir = 0;
        stopStrafe();
        restoreForwardKey();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player != lastPlayer) {
            lastPlayer = mc.player;
            resetForNewPlayer();
        }
        if (mc.player == null || mc.world == null) return;

        if (attackCooldown > 0) attackCooldown--;

        PlayerEntity target = findAimedTarget();
        double reach = Math.min(range.get(), mc.player.getEntityInteractionRange());
        boolean inReach = target != null && eyeToBoxDistanceSq(target) <= reach * reach;

        // ---- Wキーの扱い(ユーザーの操作を、上書きしたままにしない) ----
        if (releasing) {
            releaseCounter++;

            // 離す長さは、最低でも release-ticks。そのあと、相手が近すぎる間は、押し直さない(上限あり)
            boolean minDone = releaseCounter >= releaseTicks.get();
            boolean tooClose = isTooCloseToLastVictim();
            boolean extensionOver = releaseCounter >= releaseTicks.get() + MAX_EXTRA_RELEASE_TICKS;

            if (minDone && (!tooClose || extensionOver)) {
                releasing = false;
                restoreForwardKey();
            } else {
                Input.setKeyState(mc.options.forwardKey, false);
            }
        } else {
            updateAutoWalk(target != null);
            // Wを押しているだけでは、ダッシュにならないので、ダッシュを開始する(W二度押しと同じ状態)
            if (target != null) startSprint();
        }

        // ---- 横移動(ストレイフ) ----
        updateStrafe();

        // ---- 攻撃 ----
        if (target == null || !inReach) return;
        if (attackCooldown > 0) return;
        if (mc.player.getAttackCooldownProgress(0.5f) < 0.9f) return;

        // 「Wを押す → ヒットする → Wを離す」の順番を守るため、ダッシュ中だけ攻撃する設定
        if (requireSprint.get() && !mc.player.isSprinting()) return;

        // 照準を要求する設定のときは、実際に、クロスヘアが、相手に合っているときだけ攻撃する
        if (requireAimLock.get() && !isCrosshairOn(target)) return;

        final PlayerEntity victim = target;
        final Object requester = mc.player;
        final int id = ++requestId;

        // 依頼したのに、まだ実行されていない間の、二重の依頼を防ぐ(実際の待ち時間は、実行時に設定する)
        attackCooldown = QUEUE_GUARD_TICKS;

        // 攻撃が実行されたときにだけ、Wキーを離す状態へ進む
        rotateTo(victim.getBoundingBox().getCenter(), () -> {
            if (id != requestId || !isActive() || mc.player != requester || mc.interactionManager == null || !victim.isAlive()) return;
            mc.interactionManager.attackEntity(mc.player, victim);
            mc.player.swingHand(Hand.MAIN_HAND);

            attackCooldown = attackCooldownTicks.get();
            lastVictim = victim;
            releasing = true;
            releaseCounter = 0;
            autoWalking = false;
            Input.setKeyState(mc.options.forwardKey, false);
            mc.player.setSprinting(false);

            if (notify.get()) {
                ChatUtils.info("WTap: 攻撃 -> %s", victim.getName().getString());
            }
        });
    }

    /** Wを押している間、条件を満たせば、ダッシュする。 */
    private void startSprint() {
        if (mc.player.isSprinting() || !mc.options.forwardKey.isPressed()) return;
        if (mc.player.isSneaking() || mc.player.isUsingItem()) return;
        boolean hungry = mc.player.getHungerManager().getFoodLevel() <= 6;
        if (hungry && !mc.player.getAbilities().allowFlying) return;
        mc.player.setSprinting(true);
    }

    /** 最後に殴った相手が、repress-distance より近くにいるか。 */
    private boolean isTooCloseToLastVictim() {
        double limit = repressDistance.get();
        if (limit <= 0 || lastVictim == null || !lastVictim.isAlive()) return false;
        return eyeToBoxDistanceSq(lastVictim) < limit * limit;
    }

    /**
     * 横移動。strafe-range 以内に相手がいるときだけ、A/D を押す。
     * ユーザーが、自分で A/D を押しているときは、邪魔をしない。
     */
    private void updateStrafe() {
        StrafeMode mode = strafeMode.get();
        if (mode == StrafeMode.OFF) {
            stopStrafe();
            strafeDir = 0;
            return;
        }

        PlayerEntity near = nearestPlayerWithin(strafeRange.get());
        if (near == null) {
            stopStrafe();
            strafeDir = 0; // 相手を見失ったら、回り込む向きも、決め直す
            return;
        }

        if (!strafing) {
            // こちらが押す前に、ユーザーが自分で押していたら、何もしない
            if (Input.isPressed(mc.options.leftKey) || Input.isPressed(mc.options.rightKey)) return;

            strafing = true;
            if (strafeDir == 0) strafeDir = Math.random() < 0.5 ? 1 : -1;
            strafeTimer = nextStrafeInterval();
        }

        // CIRCLE は向きを変えない。LEFT_RIGHT だけ、一定の間隔で、左右を入れ替える
        if (mode == StrafeMode.LEFT_RIGHT && --strafeTimer <= 0) {
            strafeDir = -strafeDir;
            strafeTimer = nextStrafeInterval();
        }

        Input.setKeyState(strafeDir > 0 ? mc.options.rightKey : mc.options.leftKey, true);
        Input.setKeyState(strafeDir > 0 ? mc.options.leftKey : mc.options.rightKey, false);
    }

    /** 横移動で押した A/D を、キーボードの実際の押下状態に戻す。 */
    private void stopStrafe() {
        if (!strafing) return;
        strafing = false;
        if (mc.options == null) return;
        Input.setKeyState(mc.options.leftKey, Input.isPressed(mc.options.leftKey));
        Input.setKeyState(mc.options.rightKey, Input.isPressed(mc.options.rightKey));
    }

    /** 切り替えの間隔。設定値を、中心に、前後40%ほど、ランダムにずらす。 */
    private int nextStrafeInterval() {
        double base = strafeSwitchTicks.get();
        return Math.max(2, (int) Math.round(base * (0.6 + Math.random() * 0.8)));
    }

    private PlayerEntity nearestPlayerWithin(double range) {
        double rangeSq = range * range;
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

    /**
     * ユーザーがWを押していないときだけ、相手に近づくために前進入力を足す。
     * 条件を外れたら、物理的なキーの状態に戻す。
     */
    private void updateAutoWalk(boolean shouldWalk) {
        boolean physicallyPressed = Input.isPressed(mc.options.forwardKey);

        if (autoWalkToTarget.get() && shouldWalk && !physicallyPressed) {
            Input.setKeyState(mc.options.forwardKey, true);
            autoWalking = true;
        } else if (autoWalking) {
            restoreForwardKey();
            autoWalking = false;
        }
    }

    /** Wキーを、キーボードの実際の押下状態に戻す。 */
    private void restoreForwardKey() {
        if (mc.options == null) return;
        Input.setKeyState(mc.options.forwardKey, Input.isPressed(mc.options.forwardKey));
    }

    private boolean isCrosshairOn(Entity target) {
        return mc.crosshairTarget instanceof EntityHitResult hit && hit.getEntity() == target;
    }

    // 「照準が、合っている、相手だけ」を、見つける(AimAssistと、同じ方向を、見ているとき、発動)
    private PlayerEntity findAimedTarget() {
        double searchRange = range.get() + 2;
        double rangeSq = searchRange * searchRange;
        PlayerEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;

            double distSq = mc.player.squaredDistanceTo(p);
            if (distSq > rangeSq || distSq >= bestDistSq) continue;
            if (requireAimLock.get() && !isAimedAt(p)) continue;

            best = p;
            bestDistSq = distSq;
        }
        return best;
    }

    // 自分の、今の、視線の、向きと、相手への、方向の、角度差を、計算する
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
