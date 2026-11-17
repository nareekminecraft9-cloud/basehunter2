
package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.Vec3d;

public class ScaffoldPlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> rotate = sg.add(new BoolSetting.Builder()
        .name("rotate")
        .description("ブロック設置時に下を向く")
        .defaultValue(true).build());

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

        if (!mc.player.getAbilities().flying && mc.player.isOnGround()) {
            BlockPos below = mc.player.getBlockPos().down();

            if (mc.world.getBlockState(below).isAir()) {
                placeBlockBelow(below);
            }
        }
    }

    private void placeBlockBelow(BlockPos below) {
        FindItemResult result = findPlaceableBlock();
        if (!result.found()) return;

        int prevSlot = mc.player.getInventory().getSelectedSlot();

        InvUtils.swap(result.slot(), false);

        BlockPos supportPos = below.down();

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
            mc.player, Hand.MAIN_HAND, hit
        );

        if (swing.get()) {
            mc.player.swingHand(Hand.MAIN_HAND);
        }

        InvUtils.swap(prevSlot, false);
    }

    private FindItemResult findPlaceableBlock() {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);

            if (stack.getItem() instanceof BlockItem) {
                return new FindItemResult(i, stack.getCount());
            }
        }

        return new FindItemResult(-1, 0);
    }
}
