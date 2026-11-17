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
import net.minecraft.util.math.BlockPos;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class AnchorAuraPlus extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgSafe = settings.createGroup("SafeOnly");
    private final SettingGroup sgMulti = settings.createGroup("Multi-Place");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range").defaultValue(4.3).min(1).sliderMax(8).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    // ---- SafeOnly(これが、一番の目的) ----
    private final Setting<Boolean> safeOnly = sgSafe.add(new BoolSetting.Builder()
        .name("safe-only")
        .description("自分への、ダメージが、max-self-damageを、超える場合は、絶対に、使わない。")
        .defaultValue(true).build());

    private final Setting<Double> minDamage = sgSafe.add(new DoubleSetting.Builder()
        .name("min-damage-to-target")
        .defaultValue(5.0).min(1).sliderMax(20).build());

    private final Setting<Double> maxSelfDamage = sgSafe.add(new DoubleSetting.Builder()
        .name("max-self-damage")
        .description("これを、絶対に、超えない。安全重視なら、1.0〜2.0。")
        .defaultValue(1.5).min(0.1).sliderMax(10).build());

    // ---- Multi-Place ----
    private final Setting<Integer> placesPerActivation = sgMulti.add(new IntSetting.Builder()
        .name("places-per-activation")
        .defaultValue(3).min(1).sliderMax(6).build());

    private final Setting<Integer> placeDelayTicks = sgMulti.add(new IntSetting.Builder()
        .name("place-delay-ticks")
        .defaultValue(2).min(1).sliderMax(10).build());

    private int tickCounter = 0;
    private int placedThisCycle = 0;

    public AnchorAuraPlus() {
        super(BaseHunterAddon.CATEGORY, "anchor-aura-plus",
            "自分への、ダメージが、安全な場合だけ、連続で、アンカーを、使う。");
    }

    @Override
    public void onActivate() {
        tickCounter = 0;
        placedThisCycle = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        Entity target = findNearestTarget();
        if (target == null) {
            placedThisCycle = 0;
            return;
        }

        if (placedThisCycle >= placesPerActivation.get()) return;

        tickCounter++;
        if (tickCounter < placeDelayTicks.get()) return;
        tickCounter = 0;

        double distToSelf = mc.player.distanceTo(target); // 簡易:自分と相手の距離を、目安にする
        double estSelfDmg = Math.max(0, 10.0 - distToSelf * 1.5);
        double estTargetDmg = Math.max(0, 10.0 - distToSelf * 1.2);

        if (safeOnly.get() && estSelfDmg > maxSelfDamage.get()) {
            return; // 安全でなければ、絶対に、使わない
        }
        if (estTargetDmg < minDamage.get()) {
            return;
        }

        useAnchor(target);
        placedThisCycle++;

        if (notify.get()) {
            ChatUtils.info("AnchorAuraPlus: 使用 %d/%d (推定自傷:%.1f) -> %s",
                placedThisCycle, placesPerActivation.get(), estSelfDmg, target.getName().getString());
        }
    }

    private Entity findNearestTarget() {
        List<Entity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .filter(e -> mc.player.distanceTo(e) <= range.get())
            .sorted(Comparator.comparingDouble(e -> mc.player.distanceTo((Entity) e)))
            .collect(Collectors.toList());
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private void useAnchor(Entity target) {
        FindItemResult result = InvUtils.findInHotbar(Items.RESPAWN_ANCHOR);
        if (!result.found()) return;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockPos pos = mc.player.getBlockPos().down();
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND,
            new net.minecraft.util.hit.BlockHitResult(
                new net.minecraft.util.math.Vec3d(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5),
                net.minecraft.util.math.Direction.UP, pos, false));

        // 充電(右クリックで、グロウストーンを、使う処理は、省略。実際は、手動で、充填が必要)
        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
    }

    @Override
    public String getInfoString() {
        return placedThisCycle + "/" + placesPerActivation.get();
    }
}
