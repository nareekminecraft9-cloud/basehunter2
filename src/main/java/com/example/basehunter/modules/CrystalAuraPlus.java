
package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.hit.BlockHitResult;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class CrystalAuraPlus extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgMulti = settings.createGroup("Multi-Place");
    private final SettingGroup sgSafety = settings.createGroup("Safety");

    private final Setting<Double> range = sgGeneral.add(
        new DoubleSetting.Builder()
            .name("range")
            .defaultValue(4.3)
            .min(1)
            .sliderMax(8)
            .build()
    );

    private final Setting<Boolean> notify = sgGeneral.add(
        new BoolSetting.Builder()
            .name("chat-notify")
            .defaultValue(true)
            .build()
    );

    private final Setting<Integer> placesPerActivation = sgMulti.add(
        new IntSetting.Builder()
            .name("places-per-activation")
            .defaultValue(3)
            .min(1)
            .sliderMax(6)
            .build()
    );

    private final Setting<Integer> placeDelayTicks = sgMulti.add(
        new IntSetting.Builder()
            .name("place-delay-ticks")
            .defaultValue(2)
            .min(1)
            .sliderMax(10)
            .build()
    );

    private final Setting<Double> minDamage = sgSafety.add(
        new DoubleSetting.Builder()
            .name("min-damage")
            .defaultValue(6.0)
            .min(1)
            .sliderMax(20)
            .build()
    );

    private final Setting<Double> maxSelfDamage = sgSafety.add(
        new DoubleSetting.Builder()
            .name("max-self-damage")
            .defaultValue(5.0)
            .min(1)
            .sliderMax(20)
            .build()
    );

    private int tickCounter = 0;
    private int placedThisCycle = 0;
    private boolean active = false;

    public CrystalAuraPlus() {
        super(BaseHunterAddon.CATEGORY, "crystal-aura-plus",
            "周囲のプレイヤーを検出するクリスタル設置モジュール");
    }

    @Override
    public void onActivate() {
        tickCounter = 0;
        placedThisCycle = 0;
        active = false;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        Entity target = findNearestTarget();

        if (target == null) {
            active = false;
            placedThisCycle = 0;
            return;
        }

        if (!active) {
            active = true;
            placedThisCycle = 0;
        }

        if (placedThisCycle >= placesPerActivation.get()) return;

        tickCounter++;

        if (tickCounter < placeDelayTicks.get()) return;

        tickCounter = 0;

        BlockPos spot = findPlacementSpot(target);

        if (spot == null) return;
        if (!estimateDamageOk(spot, target)) return;

        placeCrystal(spot);
        placedThisCycle++;

        if (notify.get()) {
            ChatUtils.info(
                "CrystalAuraPlus: 設置 %d/%d -> %s",
                placedThisCycle,
                placesPerActivation.get(),
                target.getName().getString()
            );
        }
    }

    private Entity findNearestTarget() {
        List<Entity> candidates =
            StreamSupport.stream(
                mc.world.getEntities().spliterator(), false
            )
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .filter(e -> mc.player.distanceTo(e) <= range.get())
            .sorted(
                Comparator.comparingDouble(
                    e -> mc.player.distanceTo(e)
                )
            )
            .collect(Collectors.toList());

        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private BlockPos findPlacementSpot(Entity target) {
        BlockPos base = target.getBlockPos();

        int[][] offsets = {
            {0, 0}, {1, 0}, {-1, 0},
            {0, 1}, {0, -1},
            {1, 1}, {-1, -1},
            {1, -1}, {-1, 1}
        };

        for (int[] o : offsets) {
            BlockPos below = base.add(o[0], -1, o[1]);
            BlockPos spot = base.add(o[0], 0, o[1]);

            if (!mc.world.getBlockState(spot).isAir()) continue;
            if (!mc.world.getBlockState(spot.up()).isAir()) continue;

            var belowState = mc.world.getBlockState(below);

            if (belowState.isOf(Blocks.OBSIDIAN)
                || belowState.isOf(Blocks.BEDROCK)
                || belowState.isOf(Blocks.CRYING_OBSIDIAN)) {

                double distance = mc.player.getPos().distanceTo(
                    new Vec3d(
                        spot.getX() + 0.5,
                        spot.getY(),
                        spot.getZ() + 0.5
                    )
                );

                if (distance <= range.get() + 1) {
                    return spot;
                }
            }
        }

        return null;
    }

    private boolean estimateDamageOk(BlockPos spot, Entity target) {
        Vec3d crystalPos = new Vec3d(
            spot.getX() + 0.5,
            spot.getY() + 1,
            spot.getZ() + 0.5
        );

        double distToSelf =
            mc.player.getPos().distanceTo(crystalPos);

        double distToTarget =
            target.getPos().distanceTo(crystalPos);

        double estSelfDmg =
            Math.max(0, 12.0 - distToSelf * 2.0);

        double estTargetDmg =
            Math.max(0, 12.0 - distToTarget * 2.0);

        return estTargetDmg >= minDamage.get()
            && estSelfDmg <= maxSelfDamage.get();
    }

    private void placeCrystal(BlockPos pos) {
        FindItemResult result =
            InvUtils.findInHotbar(Items.END_CRYSTAL);

        if (!result.found()) return;

        int prevSlot =
            mc.player.getInventory().getSelectedSlot();

        InvUtils.swap(result.slot(), false);

        BlockPos supportPos = pos.down();

        BlockHitResult hit = new BlockHitResult(
            new Vec3d(
                supportPos.getX() + 0.5,
                supportPos.getY() + 1,
                supportPos.getZ() + 0.5
            ),
            Direction.UP,
            supportPos,
            false
        );

        mc.interactionManager.interactBlock(
            mc.player,
            Hand.MAIN_HAND,
            hit
        );

        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
    }

    @Override
    public String getInfoString() {
        return placedThisCycle + "/" + placesPerActivation.get();
    }
}
