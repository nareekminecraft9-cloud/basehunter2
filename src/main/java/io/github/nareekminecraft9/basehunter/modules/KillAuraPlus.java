package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class KillAuraPlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder()
        .name("range").defaultValue(3.0).min(1).sliderMax(6).build());

    private final Setting<Integer> cps = sg.add(new IntSetting.Builder()
        .name("cps").defaultValue(11).min(1).sliderMax(20).build());

    private final Setting<Boolean> rotate = sg.add(new BoolSetting.Builder()
        .name("rotate").defaultValue(true).build());

    private final Setting<Boolean> requireLineOfSight = sg.add(new BoolSetting.Builder()
        .name("require-line-of-sight")
        .description("壁越しの、相手は、攻撃しない(自然さ重視)。")
        .defaultValue(true).build());

    private final Setting<Boolean> multiTarget = sg.add(new BoolSetting.Builder()
        .name("multi-target")
        .description("範囲内に、複数いたら、まとめて、攻撃する(1tickに、1体ずつ、順番に)。")
        .defaultValue(true).build());

    private int tickCounter = 0;

    public KillAuraPlus() {
        super(BaseHunterAddon.CATEGORY, "kill-aura-plus", "正確な、見通し判定つきの、近接自動攻撃。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        int interval = Math.max(1, 20 / cps.get());
        tickCounter++;
        if (tickCounter < interval) return;
        tickCounter = 0;

        List<Entity> targets = findTargets();
        if (targets.isEmpty()) return;

        Entity target = targets.get(0);

        if (rotate.get()) {
            lookAt(target.getBoundingBox().getCenter());
        }

        mc.interactionManager.attackEntity(mc.player, target);
        mc.player.swingHand(Hand.MAIN_HAND);
    }

    private List<Entity> findTargets() {
        return StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .filter(e -> mc.player.distanceTo(e) <= range.get())
            .filter(e -> !requireLineOfSight.get() || hasLineOfSight(e))
            .sorted(Comparator.comparingDouble(e -> mc.player.distanceTo((Entity) e)))
            .collect(Collectors.toList());
    }

    private boolean hasLineOfSight(Entity e) {
        Vec3d from = mc.player.getEyePos();
        Vec3d to = e.getBoundingBox().getCenter();
        var hit = mc.world.raycast(new RaycastContext(
            from, to, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        return hit.getType() == net.minecraft.util.hit.HitResult.Type.MISS;
    }

    private void lookAt(Vec3d pos) {
        Vec3d eyes = mc.player.getEyePos();
        double dx = pos.x - eyes.x, dy = pos.y - eyes.y, dz = pos.z - eyes.z;
        double dist = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, dist));
        mc.player.setYaw(yaw);
        mc.player.setPitch(pitch);
    }
}
