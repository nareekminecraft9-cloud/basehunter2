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

public class ElytraMaceAuto extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgDive = settings.createGroup("Dive");
    private final SettingGroup sgRecover = settings.createGroup("Recover");

    private final Setting<Double> targetRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("target-range")
        .description("この距離以内に、相手が真下にいたら、ダイブを始める。")
        .defaultValue(20.0).min(2).sliderMax(60).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Double> diveAngleTolerance = sgDive.add(new DoubleSetting.Builder()
        .name("angle-tolerance")
        .description("相手が、自分の真下(この角度以内)にいたら、ダイブを始める。")
        .defaultValue(15.0).min(1).sliderMax(60).build());

    private final Setting<Double> hitRange = sgDive.add(new DoubleSetting.Builder()
        .name("hit-range")
        .description("この距離まで近づいたら、メイスで殴る。")
        .defaultValue(4.0).min(1).sliderMax(10).build());

    private final Setting<Boolean> autoRecover = sgRecover.add(new BoolSetting.Builder()
        .name("auto-recover")
        .description("殴ったあと、自動でロケット花火を使い、エリトラを再び開く。")
        .defaultValue(true).build());

    private final Setting<Double> minHeightAboveGround = sgRecover.add(new DoubleSetting.Builder()
        .name("min-height-above-ground")
        .description("この高さを切ったら、強制的にロケット花火を使う(地面への激突防止)。")
        .defaultValue(8.0).min(2).sliderMax(30).build());

    private enum State { IDLE, DIVING, RECOVERING }
    private State state = State.IDLE;

    public ElytraMaceAuto() {
        super(BaseHunterAddon.CATEGORY, "elytra-mace-auto",
            "相手の真上に来たら、急降下してメイスで殴り、自動でエリトラを立て直す。");
    }

    @Override
    public void onActivate() {
        state = State.IDLE;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        switch (state) {
            case IDLE -> tickIdle();
            case DIVING -> tickDiving();
            case RECOVERING -> tickRecovering();
        }
    }

    private void tickIdle() {
        if (!isGliding()) return;

        Entity target = findTargetBelow();
        if (target == null) return;

        state = State.DIVING;
        if (notify.get()) {
            ChatUtils.info("ElytraMaceAuto: ダイブ開始 -> %s", target.getName().getString());
        }
    }

    private void tickDiving() {
        Entity target = findTargetBelow();

        if (target == null) {
            state = State.RECOVERING;
            return;
        }

        double dist = mc.player.distanceTo(target);

        if (dist <= hitRange.get()) {
            switchToMace();
            mc.interactionManager.attackEntity(mc.player, target);
            mc.player.swingHand(Hand.MAIN_HAND);

            if (notify.get()) {
                ChatUtils.info("ElytraMaceAuto: ヒット -> %s", target.getName().getString());
            }

            state = autoRecover.get() ? State.RECOVERING : State.IDLE;
            return;
        }

        double heightAboveGround = estimateHeightAboveGround();
        if (heightAboveGround < minHeightAboveGround.get()) {
            state = State.RECOVERING;
        }
    }

    private void tickRecovering() {
        if (mc.player.isOnGround()) {
            state = State.IDLE;
            return;
        }

        if (autoRecover.get()) {
            useFirework();
        }

        if (mc.player.getVelocity().y > -0.2) {
            state = State.IDLE;
        }
    }

    private boolean isGliding() {
        return mc.player.isGliding();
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
        return angleFromVertical <= diveAngleTolerance.get();
    }

    private double estimateHeightAboveGround() {
        net.minecraft.util.math.BlockPos pos = mc.player.getBlockPos();
        for (int dy = 0; dy < 60; dy++) {
            net.minecraft.util.math.BlockPos check = pos.down(dy);
            if (!mc.world.getBlockState(check).isAir()) {
                return dy;
            }
        }
        return 60;
    }

    private void switchToMace() {
        FindItemResult result = InvUtils.findInHotbar(Items.MACE);
        if (result.found()) {
            InvUtils.swap(result.slot(), false);
        }
    }

    private void useFirework() {
        FindItemResult result = InvUtils.findInHotbar(Items.FIREWORK_ROCKET);
        if (!result.found()) return;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);
        mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        InvUtils.swap(prevSlot, false);
    }
}
