package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public class AutoDig extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    /** 1つのブロックを掘るのに、使ってよい最大tick数。超えたら諦める。 */
    private static final int MAX_BREAK_TICKS = 200;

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

    /** 掘削に費やしたtick数。タイムアウトの判定に使う。 */
    private int breakProgress = 0;
    private BlockPos breakingPos = null;
    private Block breakingBlock = null;
    private int toolSlot = -1;
    private int prevSlotBeforeSwitch = -1;
    private ClientWorld lastWorld = null;

    public AutoDig() {
        super(BaseHunterAddon.CATEGORY, "auto-dig",
            "周りに、黒曜石が来たら、ピッケルに、クモの巣が来たら、剣に、自動で、持ち替えて、掘る。");
    }

    @Override
    public void onActivate() {
        resetState();
        prevSlotBeforeSwitch = -1;
        lastWorld = mc.world;
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        // 古いワールドの掘削状態や、スロット番号を、次のワールドに持ち越さない
        resetState();
        prevSlotBeforeSwitch = -1;
        lastWorld = null;
    }

    @Override
    public void onDeactivate() {
        cancelBreaking();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world != lastWorld) {
            resetState();
            prevSlotBeforeSwitch = -1;
            lastWorld = mc.world;
        }
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;

        if (breakingPos != null) {
            tickBreaking();
            return;
        }

        // 新しく、掘るべき、ブロックを、探す
        BlockPos target = findTargetBlock();
        if (target == null) return;

        startBreaking(target);
    }

    // ---------------------------------------------------------------- 掘削

    private void tickBreaking() {
        // 壊れた、または別のブロックに置き換わった
        if (mc.world.getBlockState(breakingPos).getBlock() != breakingBlock) {
            finishBreaking();
            return;
        }

        // 時間がかかりすぎている、届かない、面が露出していない場合は、諦める
        if (breakProgress > MAX_BREAK_TICKS || !withinReach(breakingPos)) {
            cancelBreaking();
            return;
        }
        Direction face = findExposedFace(breakingPos);
        if (face == null) {
            cancelBreaking();
            return;
        }

        // 他のモジュールに持ち替えられていたら、ツールを持ち直す
        if (toolSlot >= 0 && mc.player.getInventory().getSelectedSlot() != toolSlot) {
            InvUtils.swap(toolSlot, false);
        }

        final BlockPos pos = breakingPos;
        final Direction dir = face;
        Vec3d faceCenter = Vec3d.ofCenter(pos).add(
            dir.getOffsetX() * 0.5, dir.getOffsetY() * 0.5, dir.getOffsetZ() * 0.5);

        rotateTo(faceCenter, () -> {
            if (mc.player == null || mc.interactionManager == null) return;
            mc.interactionManager.updateBlockBreakingProgress(pos, dir);
            mc.player.swingHand(Hand.MAIN_HAND);
        });
        breakProgress++;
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
        toolSlot = result.slot();
        InvUtils.swap(toolSlot, false);

        breakingPos = pos;
        breakingBlock = block;
        breakProgress = 0;

        if (notify.get()) {
            ChatUtils.info("AutoDig: 掘削開始 -> %s (%d, %d, %d)",
                block.getName().getString(), pos.getX(), pos.getY(), pos.getZ());
        }
    }

    /** 掘り終わった。元のスロットに戻す。 */
    private void finishBreaking() {
        restoreSlot();
        resetState();
    }

    /** 掘削を中断する。サーバーにも、中断を伝える。 */
    private void cancelBreaking() {
        if (breakingPos != null && mc.interactionManager != null) {
            mc.interactionManager.cancelBlockBreaking();
        }
        restoreSlot();
        resetState();
    }

    private void resetState() {
        breakingPos = null;
        breakingBlock = null;
        toolSlot = -1;
        breakProgress = 0;
    }

    private void restoreSlot() {
        if (prevSlotBeforeSwitch >= 0 && mc.player != null) {
            InvUtils.swap(prevSlotBeforeSwitch, false);
        }
        prevSlotBeforeSwitch = -1;
    }

    // ---------------------------------------------------------------- 対象の選定

    private BlockPos findTargetBlock() {
        BlockPos pos = mc.player.getBlockPos();
        BlockPos[] sides = {
            pos.north(), pos.south(), pos.east(), pos.west(),
            pos.up(), pos.up().north(), pos.up().south(), pos.up().east(), pos.up().west()
        };

        boolean skipObsidian = isBlockPlacerActive();

        for (BlockPos s : sides) {
            Block block = mc.world.getBlockState(s).getBlock();

            boolean wanted = (digObsidian.get() && !skipObsidian && isObsidianLike(block))
                || (breakWeb.get() && block == Blocks.COBWEB);
            if (!wanted) continue;

            if (!withinReach(s)) continue;
            if (findExposedFace(s) == null) continue;
            return s;
        }
        return null;
    }

    private boolean isObsidianLike(Block block) {
        return block == Blocks.OBSIDIAN || block == Blocks.CRYING_OBSIDIAN;
    }

    /**
     * 自分で黒曜石を置くモジュールが動いている間は、黒曜石を掘らない
     * (置く → 掘る → 置く の無限ループになるため)。
     */
    private boolean isBlockPlacerActive() {
        return isActive(SurroundPlus.class)
            || isActive(TrapPlus.class)
            || isActive(HoleFillPlus.class)
            || isActive(CrystalAuraPlus.class);
    }

    private boolean isActive(Class<? extends Module> clazz) {
        Module module = Modules.get().get(clazz);
        return module != null && module.isActive();
    }

    private boolean withinReach(BlockPos pos) {
        return mc.player.getEyePos().distanceTo(Vec3d.ofCenter(pos)) <= mc.player.getBlockInteractionRange();
    }

    /** 隣が固体でない面のうち、自分の目に一番近い面。無ければ null。 */
    private Direction findExposedFace(BlockPos pos) {
        Vec3d eyes = mc.player.getEyePos();
        Direction best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (Direction d : Direction.values()) {
            BlockPos neighbor = pos.offset(d);
            if (mc.world.getBlockState(neighbor).isSolidBlock(mc.world, neighbor)) continue;

            Vec3d faceCenter = Vec3d.ofCenter(pos).add(
                d.getOffsetX() * 0.5, d.getOffsetY() * 0.5, d.getOffsetZ() * 0.5);
            double distSq = eyes.squaredDistanceTo(faceCenter);
            if (distSq < bestDistSq) {
                best = d;
                bestDistSq = distSq;
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- 視線・ツール

    private void rotateTo(Vec3d point, Runnable action) {
        Vec3d eyes = mc.player.getEyePos();
        double dx = point.x - eyes.x, dy = point.y - eyes.y, dz = point.z - eyes.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float currentYaw = mc.player.getYaw();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        yaw = currentYaw + MathHelper.wrapDegrees(yaw - currentYaw);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));

        Rotations.rotate(yaw, pitch, ROTATION_PRIORITY, action);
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
