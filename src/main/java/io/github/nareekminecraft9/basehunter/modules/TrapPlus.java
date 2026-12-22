package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.FallingBlock;
import net.minecraft.block.TntBlock;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

public class TrapPlus extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder()
        .name("range").defaultValue(5.0).min(1).sliderMax(10).build());

    private final Setting<Integer> blocksPerTick = sg.add(new IntSetting.Builder()
        .name("blocks-per-tick")
        .description("1tickに、何個、置くか。速くしたいなら、2〜3。")
        .defaultValue(2).min(1).sliderMax(5).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private PlayerEntity lockedTarget = null;

    /** この相手に対して、1個でも設置したか(何もせずに「完了」と通知しないため)。 */
    private boolean placedAny = false;

    /** 「完了」を通知済みか。まだ置くべき場所が出てきたら、false に戻す。 */
    private boolean notifiedComplete = false;

    public TrapPlus() {
        super(BaseHunterAddon.CATEGORY, "trap-plus",
            "近くの相手の周りを、素早く、ブロックで、囲んで、閉じ込める。");
    }

    @Override
    public void onActivate() {
        lastWorld = mc.world;
        lockedTarget = null;
        placedAny = false;
        notifiedComplete = false;
    }

    private Object lastWorld = null;

    @EventHandler
    private void onTick(TickEvent.Post event) {
        // ワールドが変わったら、旧ワールドの対象と、設置の記録を捨てる
        if (mc.world != lastWorld) {
            lastWorld = mc.world;
            lockedTarget = null;
            placedAny = false;
            notifiedComplete = false;
        }
        if (mc.player == null || mc.world == null) return;

        if (lockedTarget == null || !isTargetValid(lockedTarget)) {
            lockedTarget = findTarget();
            placedAny = false;
            notifiedComplete = false;
            return;
        }

        // まだ空気のままの位置だけを、毎tick計算し直す(設置済みかどうかは、ワールドの状態で判断する)
        List<BlockPos> needed = computeTrapPositions(lockedTarget);

        if (needed.isEmpty()) {
            if (placedAny && !notifiedComplete) {
                notifiedComplete = true;
                if (notify.get()) {
                    ChatUtils.info("TrapPlus: 閉じ込め、完了 -> %s", lockedTarget.getName().getString());
                }
            }
            return;
        }
        notifiedComplete = false;

        FindItemResult item = findTrapBlock();
        if (!item.found()) return;

        int placedCount = 0;
        for (BlockPos pos : needed) {
            if (placedCount >= blocksPerTick.get()) break;
            // 面の計算・回転・持ち替えは、Meteor に任せる
            if (BlockUtils.place(pos, item, true, ROTATION_PRIORITY, true, true)) {
                placedCount++;
                placedAny = true;
            }
        }
    }

    private boolean isTargetValid(PlayerEntity p) {
        if (!p.isAlive() || p.isSpectator()) return false;
        if (Friends.get().isFriend(p)) return false;
        return mc.player.distanceTo(p) <= range.get() + 3;
    }

    private PlayerEntity findTarget() {
        double rangeSq = range.get() * range.get();
        PlayerEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;

            double distSq = mc.player.squaredDistanceTo(p);
            if (distSq > rangeSq || distSq >= bestDistSq) continue;

            best = p;
            bestDistSq = distSq;
        }
        return best;
    }

    // 相手の、周り4方向+上を、囲むための、位置を、計算する
    private List<BlockPos> computeTrapPositions(PlayerEntity target) {
        BlockPos base = target.getBlockPos();
        List<BlockPos> positions = new ArrayList<>();

        positions.add(base.north());
        positions.add(base.south());
        positions.add(base.east());
        positions.add(base.west());
        positions.add(base.up(2)); // 頭上(ジャンプ、脱出、防止)

        // 空気や水など、ブロックを置ける(置き換えられる)ところだけ、必要と判定
        positions.removeIf(p -> !mc.world.getBlockState(p).isReplaceable());
        return positions;
    }

    /** 黒曜石を優先し、無ければ、ふつうのフルブロックを使う(TNT・チェスト・砂などは、除く)。 */
    private FindItemResult findTrapBlock() {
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

    @Override
    public String getInfoString() {
        if (lockedTarget == null) return "待機中";
        return "残り" + computeTrapPositions(lockedTarget).size() + "個";
    }
}
