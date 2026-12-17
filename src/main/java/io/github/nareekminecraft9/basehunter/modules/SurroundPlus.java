package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

public class SurroundPlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> fillSides = sg.add(new BoolSetting.Builder()
        .name("fill-sides").description("前後左右を、埋める。").defaultValue(true).build());

    private final Setting<Boolean> fillTop = sg.add(new BoolSetting.Builder()
        .name("fill-top").description("頭上も、埋める。").defaultValue(true).build());

    private int tickCounter = 0;

    public SurroundPlus() {
        super(BaseHunterAddon.CATEGORY, "surround-plus",
            "周囲を、自動で、黒曜石で、固めて、クリスタル爆発への、耐性を、上げる。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        tickCounter++;
        if (tickCounter < 2) return;
        tickCounter = 0;

        BlockPos playerPos = mc.player.getBlockPos();
        Direction[] sides = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

        if (fillSides.get()) {
            for (Direction d : sides) {
                tryPlace(playerPos.offset(d));
            }
        }

        if (fillTop.get()) {
            tryPlace(playerPos.up(2));
        }
    }

    private void tryPlace(BlockPos pos) {
        if (!mc.world.getBlockState(pos).isAir()) return;

        FindItemResult result = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!result.found()) return;

        // 支えになる、隣接ブロックを、探す
        BlockPos[] supports = {pos.down(), pos.north(), pos.south(), pos.east(), pos.west(), pos.up()};
        BlockPos support = null;
        Direction face = null;

        for (BlockPos s : supports) {
            if (!mc.world.getBlockState(s).isAir()) {
                support = s;
                face = Direction.UP; // 簡易的に、常にUP面として、扱う
                break;
            }
        }
        if (support == null) return;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockHitResult hit = new BlockHitResult(
            new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5),
            face, support, false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
    }
}
