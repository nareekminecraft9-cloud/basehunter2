package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

public class SurroundPlus extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    /** 1回の処理で置く、最大の個数。 */
    private static final int MAX_PLACES_PER_TICK = 2;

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

        FindItemResult obsidian = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!obsidian.found()) return;

        BlockPos playerPos = mc.player.getBlockPos();
        Direction[] sides = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

        int placed = 0;

        if (fillSides.get()) {
            for (Direction d : sides) {
                if (placed >= MAX_PLACES_PER_TICK) return;
                if (tryPlace(playerPos.offset(d), obsidian)) placed++;
            }
        }

        if (fillTop.get() && placed < MAX_PLACES_PER_TICK) {
            tryPlace(playerPos.up(2), obsidian);
        }
    }

    /** 置換できる場所(空気・水・草など)だけに置く。設置を発行できたら true。 */
    private boolean tryPlace(BlockPos pos, FindItemResult obsidian) {
        if (!mc.world.getBlockState(pos).isReplaceable()) return false;

        // 面の計算・回転・持ち替えは、Meteor に任せる
        return BlockUtils.place(pos, obsidian, true, ROTATION_PRIORITY, true, true);
    }
}
