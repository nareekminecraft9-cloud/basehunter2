package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class WTap extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgCombo = settings.createGroup("Combo");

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

    // ---- Combo(自動攻撃の、間隔) ----
    private final Setting<Integer> attackCooldownTicks = sgCombo.add(new IntSetting.Builder()
        .name("attack-cooldown-ticks")
        .description("何tickごとに、攻撃するか(剣の、クールダウンに、合わせる。通常10tickが、フルチャージ)。")
        .defaultValue(10).min(1).sliderMax(30).build());

    private final Setting<Boolean> autoWalkToTarget = sgCombo.add(new BoolSetting.Builder()
        .name("auto-walk-to-target")
        .description("自動で、相手の方向に、歩く(Wキーを、自動で、押す)。")
        .defaultValue(true).build());

    private int tickCounter = 0;
    private int attackCooldown = 0;
    private boolean releasing = false;
    private int releaseCounter = 0;

    public WTap() {
        super(BaseHunterAddon.CATEGORY, "w-tap",
            "近くの敵を、自動で攻撃しながら、Wキーを、タップして、コンボを、安定させる。");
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

        PlayerEntity target = findTarget();

        if (target == null) {
            if (autoWalkToTarget.get()) {
                mc.options.forwardKey.setPressed(false);
            }
            return;
        }

        // Wキーの、管理(離している、途中なら、優先)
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
            lookAt(target);
        }

        // 攻撃の、クールダウン管理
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

    private PlayerEntity findTarget() {
        List<PlayerEntity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .map(e -> (PlayerEntity) e)
            .filter(p -> mc.player.distanceTo(p) <= range.get() + 2)
            .sorted(Comparator.comparingDouble(p -> mc.player.distanceTo((Entity) p)))
            .collect(Collectors.toList());
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private void lookAt(Entity target) {
        var eyes = mc.player.getEyePos();
        var pos = target.getBoundingBox().getCenter();
        double dx = pos.x - eyes.x, dy = pos.y - eyes.y, dz = pos.z - eyes.z;
        double dist = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, dist));
        mc.player.setYaw(yaw);
        mc.player.setPitch(pitch);
    }
}
