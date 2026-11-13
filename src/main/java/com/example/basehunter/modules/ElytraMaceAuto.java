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
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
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

    // ---- General ----
    private final Setting<Double> targetRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("target-range")
        .description("この距離以内に、相手が真下にいたら、ダイブを始める。")
        .defaultValue(20.0).min(2).sliderMax(60).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    // ---- Dive(急降下) ----
    private final Setting<Double> diveAngleTolerance = sgDive.add(new DoubleSetting.Builder()
        .name("angle-tolerance")
        .description("相手が、自分の真下(この角度以内)にいたら、ダイブを始める。")
        .defaultValue(15.0).min(1).sliderMax(60).build());

    private final Setting<Double> hitRange = sgDive.add(new DoubleSetting.Builder()
        .name("hit-range")
        .description("この距離まで近づいたら、メイスで殴る。")
        .defaultValue(4.0).min(1).sliderMax(10).build());

    // ---- Recover(再発進) ----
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

    // ---- IDLE: 相手が真下にいないか、常に見張る ----
    private void tickIdle() {
        if (!mc.player.getAbilities().flying && !isGliding()) return; // エリトラ飛行中だけ動作する

        Entity target = findTargetBelow();
        if (target == null) return;

        state = State.DIVING;
        if (notify.get()) {
            ChatUtils.info("ElytraMaceAuto: ダイブ開始 -> %s", target.getName().getString());
        }
    }

    // ---- DIVING: エリトラを閉じて、落下し、十分近づいたら殴る ----
    private void tickDiving() {
        Entity target = findTargetBelow();

        if (target == null) {
            // 対象を見失ったら、安全のため回復へ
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

        // 地面に近づきすぎたら、殴れなくても回復に入る
        double heightAboveGround = estimateHeightAboveGround();
        if (heightAboveGround < minHeightAboveGround.get()) {
            state = State.RECOVERING;
        }
    }

    // ---- RECOVERING: ロケット花火を使って、エリトラを開き直す ----
    private void tickRecovering() {
        if (!isGliding()) {
            // 落下速度が速すぎる、または地面に着いた
            if (mc.player.isOnGround()) {
                state = State.IDLE;
                return;
            }
        }

        if (autoRecover.get()) {
            useFirework();
        }

        // 上昇・水平に戻ったら、通常状態へ
        if (mc.player.getVelocity().y > -0.2) {
            state = State.IDLE;
        }
    }

    // ---- 補助関数 ----

    private boolean isGliding() {
        return mc.player.isFallFlying();
    }

    private Entity findTargetBelow() {
        List<Entity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .filter(e -> mc.player.distanceTo(e) <= targetRange.get())
            .filter(e -> e.getY() < mc.player.getY()) // 自分より下にいる
            .filter(this::isRoughlyBelow)
            .sorted(Comparator.comparingDouble(e -> mc.player.distanceTo((Entity) e)))
            .collect(Collectors.toList());

        return candidates.isEmpty() ? null : candidates.get(0);
    }

    // 水平方向の角度が、ほぼ真下(自分の真下)かどうか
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

        int prevSlot = mc.player.getInventory().selectedSlot;
        InvUtils.swap(result.slot(), false);
        mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        InvUtils.swap(prevSlot, false);
    }
}
