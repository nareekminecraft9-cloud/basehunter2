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
import net.minecraft.util.math.BlockPos;

public class ScaffoldPlus extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> swing = sg.add(new BoolSetting.Builder()
        .name("swing")
        .description("設置時に手を振る")
        .defaultValue(true).build());

    public ScaffoldPlus() {
        super(BaseHunterAddon.CATEGORY, "scaffold-plus",
            "足元に自動でブロックを設置する");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;
        if (mc.player.getAbilities().flying) return;

        BlockPos below = mc.player.getBlockPos().down();

        if (mc.world.getBlockState(below).isAir()) {
            placeBlockBelow(below);
        }
    }

    private void placeBlockBelow(BlockPos below) {
        FindItemResult result = findPlaceableBlock();
        if (!result.found()) return;

        // 隣り合う面の探索・回転・持ち替えと元のスロットへの復帰は、Meteor 側に任せる
        BlockUtils.place(below, result, true, ROTATION_PRIORITY, swing.get(), true);
    }

    /** 足場に向いた、ふつうの、フルブロックだけを探す(TNT・チェスト・砂・松明などは、除く)。 */
    private FindItemResult findPlaceableBlock() {
        return InvUtils.findInHotbar(this::isSafeScaffoldBlock);
    }

    private boolean isSafeScaffoldBlock(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem blockItem)) return false;

        Block block = blockItem.getBlock();
        if (block instanceof FallingBlock) return false;
        if (block instanceof BlockWithEntity) return false;
        if (block instanceof TntBlock) return false;

        return block.getDefaultState().isFullCube(mc.world, BlockPos.ORIGIN);
    }
}
