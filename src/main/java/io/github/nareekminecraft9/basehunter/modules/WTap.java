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

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgCombo = settings.createGroup("Combo");
    private final SettingGroup sgAim = settings.createGroup("Aim-Sync");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("この距離以内の相手を、自動で、攻撃する。")
        .defaultValue(3.0).min(1).sliderMax(6).build());

    private final Setting<Integer> releaseTicks = sgGeneral.add(new IntSetting.Builder()
        .name("release-ticks")
        .description("攻撃後、Wキーを、離す長さ(tick)。")
        .defaultValue(2).min(1).sliderMax(10).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(false).build());

    private final Setting<Integer> attackCooldownTicks = sgCombo.add(new IntSetting.Builder()
        .name("attack-cooldown-ticks")
        .defaultValue(10).min(1).sliderMax(30).build());

    private final Setting<Boolean> autoWalkToTarget = sgCombo.add(new BoolSetting.Builder()
        .name("auto-walk-to-target")
        .defaultValue(true).build());

    // ---- Aim-Sync(AimAssistとの、連携) ----
    private final Setting<Boolean> requireAimLock = sgAim.add(new BoolSetting.Builder()
        .name("require-aim-lock")
        .description("照準が、相手に、ある程度、合っているときだけ、攻撃する(AimAssistと、連携)。")
        .defaultValue(true).build());

    private final Setting<Double> aimToleranceDegrees = sgAim.add(new DoubleSetting.Builder()
        .name("aim-tolerance-degrees")
        .description("この角度以内に、照準が、向いていれば、「合っている」と、判定する。")
        .defaultValue(15.0).min(1).sliderMax(90).build());

    private int attackCooldown = 0;

    /** 依頼の世代。古い依頼のコールバックが、新しい状態(キー操作)を書き換えないための印。 */
    private int requestId = 0;
    private boolean releasing = false;
    private int releaseCounter = 0;

    /** auto-walk-to-target が、Wキーを押している状態か。 */
    private boolean autoWalking = false;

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
    }

    @Override
    public void onDeactivate() {
        requestId++;
        releasing = false;
        autoWalking = false;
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
            if (releaseCounter >= releaseTicks.get()) {
                releasing = false;
                restoreForwardKey();
            } else {
                Input.setKeyState(mc.options.forwardKey, false);
            }
        } else {
            updateAutoWalk(target != null && inReach);
        }

        // ---- 攻撃 ----
        if (target == null || !inReach) return;
        if (attackCooldown > 0) return;
        if (mc.player.getAttackCooldownProgress(0.5f) < 0.9f) return;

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
            releasing = true;
            releaseCounter = 0;
            autoWalking = false;
            Input.setKeyState(mc.options.forwardKey, false);

            if (notify.get()) {
                ChatUtils.info("WTap: 攻撃 -> %s", victim.getName().getString());
            }
        });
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
