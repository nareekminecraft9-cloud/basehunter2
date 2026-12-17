package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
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
        .name("range")
        .description("この距離以内の相手にだけ反応する。")
        .defaultValue(3.5).min(1).sliderMax(10).build());

    private final Setting<Double> fov = sg.add(new DoubleSetting.Builder()
        .name("fov")
        .description("この視野角(度)以内の相手だけ狙う。狭いほど、画面の端の相手を無視する。")
        .defaultValue(45.0).min(1).sliderMax(180).build());

    private final Setting<Double> strength = sg.add(new DoubleSetting.Builder()
        .name("strength")
        .description("視点を、相手に寄せる強さ(0〜1)。低いほど、ゆっくり、自然に動く。")
        .defaultValue(0.1).min(0.01).sliderMax(1).build());

    private final Setting<Double> randomness = sg.add(new DoubleSetting.Builder()
        .name("randomness")
        .description("動きの強さを、毎回、少しランダムにブレさせる(0で完全固定)。")
        .defaultValue(0.1).min(0).sliderMax(0.5).build());

    private final Setting<Boolean> onlyWhileAttacking = sg.add(new BoolSetting.Builder()
        .name("only-while-attacking")
        .description("自分がクリックしているときだけ働く。")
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
        if (randomness.get() > 0) {
            s += (float) ((Math.random() - 0.5) * randomness.get());
            s = Math.max(0.01f, Math.min(1f, s));
        }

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
