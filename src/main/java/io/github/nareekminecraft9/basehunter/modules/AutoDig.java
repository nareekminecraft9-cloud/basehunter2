package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

public class AutoDig extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> digObsidian = sg.add(new BoolSetting.Builder()
        .name("dig-obsidian")
        .description("周りの、黒曜石を、自動で、ピッケルで、掘る。")
        .defaultValue(true).build());

    private final Setting<Boolean> breakWeb = sg.add(new BoolSetting.Builder()
        .name("break-web")
        .description("周りの、クモの巣を、自動で、剣で、壊す。")
        .defaultValue(true).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private int breakProgress = 0;
    private BlockPos breakingPos = null;
    private int prevSlotBeforeSwitch = -1;

    public AutoDig() {
        super(BaseHunterAddon.CATEGORY, "auto-dig",
            "周りに、黒曜石が来たら、ピッケルに、クモの巣が来たら、剣に、自動で、持ち替えて、掘る。");
    }

    @Override
    public void onDeactivate() {
        restoreSlot();
        breakingPos = null;
        breakProgress = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        // 今、掘っている、場所が、まだ、有効か、確認
        if (breakingPos != null) {
            if (mc.world.getBlockState(breakingPos).isAir()) {
                // 壊し終わった
                restoreSlot();
                breakingPos = null;
                breakProgress = 0;
                return;
            }
            continueBreaking(breakingPos);
            return;
        }

        // 新しく、掘るべき、ブロックを、探す
        BlockPos target = findTargetBlock();
        if (target == null) return;

        startBreaking(target);
    }

    private BlockPos findTargetBlock() {
        BlockPos pos = mc.player.getBlockPos();
        BlockPos[] sides = {
            pos.north(), pos.south(), pos.east(), pos.west(),
            pos.up(), pos.up().north(), pos.up().south(), pos.up().east(), pos.up().west()
        };

        for (BlockPos s : sides) {
            Block block = mc.world.getBlockState(s).getBlock();

            if (digObsidian.get() && isObsidianLike(block)) {
                return s;
            }
            if (breakWeb.get() && block == Blocks.COBWEB) {
                return s;
            }
        }
        return null;
    }

    private boolean isObsidianLike(Block block) {
        return block == Blocks.OBSIDIAN || block == Blocks.CRYING_OBSIDIAN;
    }

    private void startBreaking(BlockPos pos) {
        Block block = mc.world.getBlockState(pos).getBlock();

        Item toolNeeded;
        if (isObsidianLike(block)) {
            toolNeeded = findBestPickaxe();
        } else if (block == Blocks.COBWEB) {
            toolNeeded = findBestSword();
        } else {
            return;
        }

        if (toolNeeded == null) return;

        FindItemResult result = InvUtils.findInHotbar(toolNeeded);
        if (!result.found()) return;

        prevSlotBeforeSwitch = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        breakingPos = pos;
        breakProgress = 0;

        if (notify.get()) {
            ChatUtils.info("AutoDig: 掘削開始 -> %s (%d, %d, %d)",
                block.getName().getString(), pos.getX(), pos.getY(), pos.getZ());
        }
    }

    private void continueBreaking(BlockPos pos) {
        Direction dir = Direction.UP; // どの方向からでも、壊せるよう、簡易的に、UPとする
        mc.interactionManager.attackBlock(pos, dir);
        mc.player.swingHand(Hand.MAIN_HAND);
        breakProgress++;
    }

    private void restoreSlot() {
        if (prevSlotBeforeSwitch >= 0) {
            InvUtils.swap(prevSlotBeforeSwitch, false);
            prevSlotBeforeSwitch = -1;
        }
    }

    private Item findBestPickaxe() {
        Item[] pickaxes = {
            Items.NETHERITE_PICKAXE, Items.DIAMOND_PICKAXE, Items.IRON_PICKAXE,
            Items.STONE_PICKAXE, Items.GOLDEN_PICKAXE, Items.WOODEN_PICKAXE
        };
        for (Item p : pickaxes) {
            if (InvUtils.findInHotbar(p).found()) return p;
        }
        return null;
    }

    private Item findBestSword() {
        Item[] swords = {
            Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
            Items.STONE_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD
        };
        for (Item s : swords) {
            if (InvUtils.findInHotbar(s).found()) return s;
        }
        return null;
    }

    @Override
    public String getInfoString() {
        return breakingPos != null ? "掘削中" : "待機中";
    }
}
