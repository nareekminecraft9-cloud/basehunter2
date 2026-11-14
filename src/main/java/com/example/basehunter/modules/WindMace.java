package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class WindMace extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgNatural = settings.createGroup("Natural");

    private final Setting<Double> targetRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("target-range")
        .description("この距離以内に、相手が真下にいたら、自動で攻撃準備に入る。")
        .defaultValue(10.0).min(2).sliderMax(40).build());

    private final Setting<Double> minFallDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-fall-distance")
        .description("この落下距離に達したら、メイスに切り替えて、攻撃を試みる(重撃を活かす)。")
        .defaultValue(3.0).min(0.5).sliderMax(15).build());

    private final Setting<Double> angleTolerance = sgGeneral.add(new DoubleSetting.Builder()
        .name("angle-tolerance")
        .defaultValue(12.0).min(1).sliderMax(60).build());

    private final Setting<Double> hitRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("hit-range")
        .defaultValue(3.0).min(1).sliderMax(10).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    // ---- Natural ----
    private final Setting<Double> hitChance = sgNatural.add(new DoubleSetting.Builder()
        .name("hit-chance")
        .description("条件が揃ったとき、実際に攻撃を試みる確率。")
        .defaultValue(0.9).min(0.1).sliderMax(1.0).build());

    private final Setting<Integer> reactionDelayMin = sgNatural.add(new IntSetting.Builder()
        .name("reaction-delay-min-ms")
        .defaultValue(60).min(0).sliderMax(500).build());

    private final Setting<Integer> reactionDelayMax = sgNatural.add(new IntSetting.Builder()
        .name("reaction-delay-max-ms")
        .defaultValue(200).min(0).sliderMax(800).build());

    private enum State { WATCHING, PENDING, ARMED }
    private State state = State.WATCHING;
    private long pendingSince = 0;
    private long pendingDelay = 0;
    private Entity lockedTarget = null;

    public WindMace() {
        super(BaseHunterAddon.CATEGORY, "wind-mace",
            "ウィンドチャージやブロックで自力で登ったあと、落下中に、自動でメイス攻撃する。");
    }

    @Override
    public void onActivate() {
        state = State.WATCHING;
        lockedTarget = null;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        // 地面にいる間は、常に監視状態にリセット
        if (mc.player.isOnGround()) {
            state = State.WATCHING;
            lockedTarget = null;
            return;
        }

        switch (state) {
            case WATCHING -> tickWatching();
            case PENDING -> tickPending();
            case ARMED -> tickArmed();
        }
    }

    // 落下中(落下距離が条件を満たす)で、真下に敵がいるか、常に監視
    private void tickWatching() {
        if (mc.player.fallDistance < minFallDistance.get()) return;

        Entity target = findTargetBelow();
        if (target == null) return;

        if (Math.random() > hitChance.get()) return;

        lockedTarget = target;
        int min = reactionDelayMin.get();
        int max = Math.max(min, reactionDelayMax.get());
        pendingDelay = min + (long) (Math.random() * (max - min));
        pendingSince = System.currentTimeMillis();
        state = State.PENDING;
    }

    private void tickPending() {
        if (lockedTarget == null || !lockedTarget.isAlive()
            || mc.player.distanceTo(lockedTarget) > targetRange.get()) {
            state = State.WATCHING;
            lockedTarget = null;
            return;
        }

        if (System.currentTimeMillis() - pendingSince >= pendingDelay) {
            switchToMace();
            state = State.ARMED;
        }
    }

    // メイスを持って、殴れる距離に入るのを待つ
    private void tickArmed() {
        if (lockedTarget == null || !lockedTarget.isAlive()) {
            state = State.WATCHING;
            lockedTarget = null;
            return;
        }

        double dist = mc.player.distanceTo(lockedTarget);

        if (dist <= hitRange.get()) {
            mc.interactionManager.attackEntity(mc.player, lockedTarget);
            mc.player.swingHand(Hand.MAIN_HAND);

            if (notify.get()) {
                ChatUtils.info("WindMace: ヒット -> %s", lockedTarget.getName().getString());
            }

            state = State.WATCHING;
            lockedTarget = null;
        }
    }

    private Entity findTargetBelow() {
        List<Entity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .filter(e -> mc.player.distanceTo(e) <= targetRange.get())
            .filter(e -> e.getY() < mc.player.getY())
            .filter(this::isRoughlyBelow)
            .sorted(Comparator.comparingDouble(e -> mc.player.distanceTo((Entity) e)))
            .collect(Collectors.toList());

        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private boolean isRoughlyBelow(Entity e) {
        double dx = e.getX() - mc.player.getX();
        double dz = e.getZ() - mc.player.getZ();
        double horizontalDist = Math.sqrt(dx * dx + dz * dz);
        double verticalDist = mc.player.getY() - e.getY();

        if (verticalDist <= 0) return false;

        double angleFromVertical = Math.toDegrees(Math.atan2(horizontalDist, verticalDist));
        return angleFromVertical <= angleTolerance.get();
    }

    private void switchToMace() {
        FindItemResult result = InvUtils.findInHotbar(Items.MACE);
        if (result.found()) {
            InvUtils.swap(result.slot(), false);
        }
    }
}
