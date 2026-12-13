package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class HitCrystalModule extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder()
        .name("range").defaultValue(3.0).min(1).sliderMax(6).build());

    private final Setting<Double> airborneThreshold = sg.add(new DoubleSetting.Builder()
        .name("airborne-velocity-threshold")
        .description("相手の、上向きの速度が、これを超えたら「浮いている」と判定する。")
        .defaultValue(0.15).min(0.01).sliderMax(1.0).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    public HitCrystalModule() {
        super(BaseHunterAddon.CATEGORY, "hit-crystal",
            "黒曜石があれば剣で殴り、相手が浮いた瞬間にクリスタルに切り替えて爆発させる。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        PlayerEntity target = findTarget();
        if (target == null) return;

        boolean airborne = target.getVelocity().y > airborneThreshold.get();

        BlockPos obsidianSpot = findNearbyObsidianTop(target);

        if (airborne && obsidianSpot != null) {
            // 浮いている瞬間 → クリスタルに持ち替えて、爆発させる
            placeCrystal(obsidianSpot);
            if (notify.get()) {
                ChatUtils.info("HitCrystal: 浮いた瞬間を検知 -> クリスタル設置");
            }
        } else if (mc.player.distanceTo(target) <= range.get()) {
            // 通常時 → 剣で殴る
            switchToSword();
            mc.interactionManager.attackEntity(mc.player, target);
            mc.player.swingHand(Hand.MAIN_HAND);
        }
    }

    private PlayerEntity findTarget() {
        List<PlayerEntity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .map(e -> (PlayerEntity) e)
            .filter(p -> mc.player.distanceTo(p) <= range.get() + 3)
            .sorted(Comparator.comparingDouble(p -> mc.player.distanceTo((Entity) p)))
            .collect(Collectors.toList());
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    // 相手の近くに、黒曜石があり、その上が空いているか確認
    private BlockPos findNearbyObsidianTop(PlayerEntity target) {
        BlockPos base = target.getBlockPos();
        BlockPos[] candidates = {
            base, base.north(), base.south(), base.east(), base.west()
        };

        for (BlockPos spot : candidates) {
            BlockPos below = spot.down();
            Block belowBlock = mc.world.getBlockState(below).getBlock();

            boolean isObsidianLike = belowBlock == Blocks.OBSIDIAN || belowBlock == Blocks.CRYING_OBSIDIAN
                || belowBlock == Blocks.BEDROCK || belowBlock == Blocks.RESPAWN_ANCHOR;

            if (isObsidianLike && mc.world.getBlockState(spot).isAir()
                && mc.player.getEyePos().distanceTo(new Vec3d(spot.getX() + 0.5, spot.getY() + 0.5, spot.getZ() + 0.5)) <= range.get() + 2) {
                return spot;
            }
        }
        return null;
    }

    private void switchToSword() {
        Item[] swords = {
            Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
            Items.STONE_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD
        };
        for (Item sword : swords) {
            FindItemResult result = InvUtils.findInHotbar(sword);
            if (result.found()) {
                InvUtils.swap(result.slot(), false);
                return;
            }
        }
    }

    private void placeCrystal(BlockPos pos) {
        FindItemResult result = InvUtils.findInHotbar(Items.END_CRYSTAL);
        if (!result.found()) return;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockHitResult hit = new BlockHitResult(
            new Vec3d(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5),
            Direction.UP, pos.down(), false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
    }
}
