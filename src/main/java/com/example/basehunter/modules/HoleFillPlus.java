package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

public class HoleFillPlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Integer> radius = sg.add(new IntSetting.Builder()
        .name("radius")
        .description("自分の、周りの、この範囲(ブロック)を、確認する。")
        .defaultValue(1).min(1).sliderMax(3).build());

    private final Setting<Boolean> fillBelow = sg.add(new BoolSetting.Builder()
        .name("fill-below")
        .description("足元が、掘られていたら、埋める(落下対策)。")
        .defaultValue(true).build());

    private final Setting<Boolean> prioritizeBelow = sg.add(new BoolSetting.Builder()
        .name("prioritize-below")
        .description("足元の穴を、最優先で、埋める。")
        .defaultValue(true).build());

    private int tickCounter = 0;

    public HoleFillPlus() {
        super(BaseHunterAddon.CATEGORY, "hole-fill-plus",
            "掘られた、足元・周囲の、穴を、自動で、埋め直す。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        tickCounter++;
        if (tickCounter < 2) return;
        tickCounter = 0;

        BlockPos playerPos = mc.player.getBlockPos();

        // 最優先:足元(落下対策)
        if (fillBelow.get() && prioritizeBelow.get()) {
            BlockPos below = playerPos.down();
            if (mc.world.getBlockState(below).isAir()) {
                tryPlace(below);
                return; // 1tickに、1個までにし、不自然な、連続設置を、防ぐ
            }
        }

        // 周囲の、穴を、確認
        int r = radius.get();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx == 0 && dz == 0) continue;

                BlockPos checkBelow = playerPos.add(dx, -1, dz);
                if (mc.world.getBlockState(checkBelow).isAir()) {
                    // 自分が、立っている場所の、周囲だけ(落ちる危険がある場所)
                    if (isAdjacentToStandable(checkBelow)) {
                        tryPlace(checkBelow);
                        return;
                    }
                }
            }
        }
    }

    // 隣に、自分が、立てる、足場があるかを、確認(無関係な、遠くの穴を、埋めないため)
    private boolean isAdjacentToStandable(BlockPos pos) {
        BlockPos[] neighbors = {pos.north(), pos.south(), pos.east(), pos.west()};
        for (BlockPos n : neighbors) {
            if (!mc.world.getBlockState(n).isAir() && mc.world.getBlockState(n.up()).isAir()) {
                return true;
            }
        }
        return false;
    }

    private void tryPlace(BlockPos pos) {
        FindItemResult result = findFillerBlock();
        if (!result.found()) return;

        BlockPos support = findSupport(pos);
        if (support == null) return;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockHitResult hit = new BlockHitResult(
            new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5),
            Direction.UP, support, false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
    }

    private BlockPos findSupport(BlockPos pos) {
        BlockPos[] candidates = {pos.down(), pos.north(), pos.south(), pos.east(), pos.west(), pos.up()};
        for (BlockPos c : candidates) {
            if (!mc.world.getBlockState(c).isAir()) {
                return c;
            }
        }
        return null;
    }

    // ホットバーの、どこかにある、置けるブロックを、探す(黒曜石を、優先)
    private FindItemResult findFillerBlock() {
        FindItemResult obsidian = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (obsidian.found()) return obsidian;

        for (int i = 0; i < 9; i++) {
            var stack = mc.player.getInventory().getStack(i);
            if (stack.getItem() instanceof net.minecraft.item.BlockItem) {
                return new FindItemResult(stack.getItem(), i, stack.getCount());
            }
        }
        return new FindItemResult(null, -1, 0);
    }
}
