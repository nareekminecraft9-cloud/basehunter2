package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class WTap extends Module {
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

    private int tickCounter = 0;
    private int attackCooldown = 0;
    private boolean releasing = false;
    private int releaseCounter = 0;

    public WTap() {
        super(BaseHunterAddon.CATEGORY, "w-tap",
            "照準が、相手に、合ったときだけ、自動攻撃しながら、Wキーをタップして、コンボを安定させる。");
    }

    @Override
    public void onActivate() {
        attackCooldown = 0;
        releasing = false;
        releaseCounter = 0;
    }

    @Override
    public void onDeactivate() {
        if (mc.options != null) {
            mc.options.forwardKey.setPressed(false);
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        PlayerEntity target = findAimedTarget();

        if (target == null) {
            if (autoWalkToTarget.get()) {
                mc.options.forwardKey.setPressed(false);
            }
            return;
        }

        if (releasing) {
            releaseCounter++;
            if (releaseCounter >= releaseTicks.get()) {
                releasing = false;
                if (autoWalkToTarget.get()) mc.options.forwardKey.setPressed(true);
            } else {
                mc.options.forwardKey.setPressed(false);
            }
        } else if (autoWalkToTarget.get()) {
            mc.options.forwardKey.setPressed(true);
        }

        if (attackCooldown > 0) {
            attackCooldown--;
            return;
        }

        double dist = mc.player.distanceTo(target);
        if (dist <= range.get()) {
            mc.interactionManager.attackEntity(mc.player, target);
            mc.player.swingHand(Hand.MAIN_HAND);

            attackCooldown = attackCooldownTicks.get();
            releasing = true;
            releaseCounter = 0;
            mc.options.forwardKey.setPressed(false);

            if (notify.get()) {
                ChatUtils.info("WTap: 攻撃 -> %s", target.getName().getString());
            }
        }
    }

    // 「照準が、合っている、相手だけ」を、見つける(AimAssistと、同じ方向を、見ているとき、発動)
    private PlayerEntity findAimedTarget() {
        List<PlayerEntity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .map(e -> (PlayerEntity) e)
            .filter(p -> mc.player.distanceTo(p) <= range.get() + 2)
            .filter(p -> !requireAimLock.get() || isAimedAt(p))
            .sorted(Comparator.comparingDouble(p -> mc.player.distanceTo((Entity) p)))
            .collect(Collectors.toList());
        return candidates.isEmpty() ? null : candidates.get(0);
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

        float yawDiff = wrapDegrees(desiredYaw - mc.player.getYaw());
        float pitchDiff = desiredPitch - mc.player.getPitch();

        double angleDiff = Math.sqrt(yawDiff * yawDiff + pitchDiff * pitchDiff);
        return angleDiff <= aimToleranceDegrees.get();
    }

    private float wrapDegrees(float deg) {
        deg = deg % 360f;
        if (deg >= 180f) deg -= 360f;
        if (deg < -180f) deg += 360f;
        return deg;
    }
}
