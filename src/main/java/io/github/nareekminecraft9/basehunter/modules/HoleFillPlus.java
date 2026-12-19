package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.FallingBlock;
import net.minecraft.block.TntBlock;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;

public class HoleFillPlus extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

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

        FindItemResult filler = findFillerBlock();
        if (!filler.found()) return;

        BlockPos playerPos = mc.player.getBlockPos();
        BlockPos below = playerPos.down();

        // fill-below: 足元の穴を埋めるか。prioritize-below: それを、周囲より先に処理するか
        boolean belowHole = fillBelow.get() && mc.world.getBlockState(below).isAir();

        if (belowHole && prioritizeBelow.get()) {
            if (tryPlace(below, filler)) return;
        }

        int r = radius.get();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx == 0 && dz == 0) continue;

                BlockPos checkBelow = playerPos.add(dx, -1, dz);
                if (mc.world.getBlockState(checkBelow).isAir() && isAdjacentToStandable(checkBelow)) {
                    if (tryPlace(checkBelow, filler)) return;
                }
            }
        }

        // 足元の優先度が低い設定のときは、周囲の穴を埋めたあとに、足元を処理する
        if (belowHole && !prioritizeBelow.get()) {
            tryPlace(below, filler);
        }
    }

    private boolean isAdjacentToStandable(BlockPos pos) {
        BlockPos[] neighbors = {pos.north(), pos.south(), pos.east(), pos.west()};
        for (BlockPos n : neighbors) {
            if (!mc.world.getBlockState(n).isAir() && mc.world.getBlockState(n.up()).isAir()) {
                return true;
            }
        }
        return false;
    }

    /** 設置を発行できたら true。面の計算・回転・持ち替えは、Meteor に任せる。 */
    private boolean tryPlace(BlockPos pos, FindItemResult filler) {
        return BlockUtils.place(pos, filler, true, ROTATION_PRIORITY, true, true);
    }

    /** 黒曜石を優先し、無ければ、ふつうのフルブロックを使う(TNT・チェスト・砂などは、除く)。 */
    private FindItemResult findFillerBlock() {
        FindItemResult obsidian = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (obsidian.found()) return obsidian;
        return InvUtils.findInHotbar(this::isSafeFullBlock);
    }

    private boolean isSafeFullBlock(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem blockItem)) return false;

        Block block = blockItem.getBlock();
        if (block instanceof FallingBlock) return false;
        if (block instanceof BlockWithEntity) return false;
        if (block instanceof TntBlock) return false;

        return block.getDefaultState().isFullCube(mc.world, BlockPos.ORIGIN);
    }
}
