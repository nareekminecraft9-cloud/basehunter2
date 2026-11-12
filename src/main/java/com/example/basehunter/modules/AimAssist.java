package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Vec3d;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class AimAssist extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder()
        .name("range").defaultValue(5.0).min(1).sliderMax(10).build());

    private final Setting<Double> fov = sg.add(new DoubleSetting.Builder()
        .name("fov").defaultValue(60).min(1).sliderMax(180).build());

    private final Setting<Double> strength = sg.add(new DoubleSetting.Builder()
        .name("strength").description("視点を、相手に寄せる強さ(0〜1)。1で即座に合わせる。")
        .defaultValue(0.3).min(0.01).sliderMax(1).build());

    private final Setting<Boolean> onlyWhileAttacking = sg.add(new BoolSetting.Builder()
        .name("only-while-attacking").description("自分がクリックしているときだけ働く。")
        .defaultValue(true).build());

    public AimAssist() {
        super(BaseHunterAddon.CATEGORY, "aim-assist", "近くの相手に、視点を軽く寄せる。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;
        if (onlyWhileAttacking.get() && !mc.options.attackKey.isPressed()) return;

        Entity target = findTarget();
        if (target == null) return;

        Vec3d eyes = mc.player.getEyePos();
        Vec3d targetPos = target.getBoundingBox().getCenter();

        double dx = targetPos.x - eyes.x;
        double dy = targetPos.y - eyes.y;
        double dz = targetPos.z - eyes.z;
        double dist = Math.sqrt(dx * dx + dz * dz);

        float desiredYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        float desiredPitch = (float) -Math.toDegrees(Math.atan2(dy, dist));

        float s = strength.get().floatValue();
        mc.player.setYaw(lerpAngle(mc.player.getYaw(), desiredYaw, s));
        mc.player.setPitch(mc.player.getPitch() + (desiredPitch - mc.player.getPitch()) * s);
    }

    private Entity findTarget() {
        List<Entity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .filter(e -> mc.player.distanceTo(e) <= range.get())
            .sorted(Comparator.comparingDouble(e -> mc.player.distanceTo((Entity) e)))
            .collect(Collectors.toList());
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private float lerpAngle(float current, float target, float t) {
        float diff = wrapDegrees(target - current);
        return current + diff * t;
    }

    private float wrapDegrees(float deg) {
        deg = deg % 360f;
        if (deg >= 180f) deg -= 360f;
        if (deg < -180f) deg += 360f;
        return deg;
    }
}
