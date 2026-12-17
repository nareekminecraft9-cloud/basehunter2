package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class TrapPlus extends Module {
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
    private final Set<BlockPos> placedThisTrap = new HashSet<>();

    public TrapPlus() {
        super(BaseHunterAddon.CATEGORY, "trap-plus",
            "近くの相手の周りを、素早く、ブロックで、囲んで、閉じ込める。");
    }

    @Override
    public void onActivate() {
        lockedTarget = null;
        placedThisTrap.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        if (lockedTarget == null || !lockedTarget.isAlive()
            || mc.player.distanceTo(lockedTarget) > range.get() + 3) {
            lockedTarget = findTarget();
            if (lockedTarget != null) placedThisTrap.clear();
            return;
        }

        // 必要な、全部の、位置を、一度に、計算して、優先度順に、ソート
        List<BlockPos> needed = computeTrapPositions(lockedTarget);
        needed.removeIf(placedThisTrap::contains);

        if (needed.isEmpty()) return; // もう完成している

        int placedCount = 0;
        for (BlockPos pos : needed) {
            if (placedCount >= blocksPerTick.get()) break;
            if (tryPlace(pos)) {
                placedThisTrap.add(pos);
                placedCount++;
            }
        }

        // 完成を、確認
        if (placedThisTrap.size() >= computeTrapPositions(lockedTarget).size()) {
            if (notify.get()) {
                ChatUtils.info("TrapPlus: 閉じ込め、完了 -> %s", lockedTarget.getName().getString());
            }
        }
    }

    private PlayerEntity findTarget() {
        List<PlayerEntity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .map(e -> (PlayerEntity) e)
            .filter(p -> mc.player.distanceTo(p) <= range.get())
            .sorted(Comparator.comparingDouble(p -> mc.player.distanceTo((Entity) p)))
            .collect(Collectors.toList());
        return candidates.isEmpty() ? null : candidates.get(0);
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

        // 空気のところだけ、必要と判定
        positions.removeIf(p -> !mc.world.getBlockState(p).isAir());
        return positions;
    }

    private boolean tryPlace(BlockPos pos) {
        FindItemResult result = findPlaceableBlock();
        if (!result.found()) return false;

        BlockPos support = findSupport(pos);
        if (support == null) return false;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockHitResult hit = new BlockHitResult(
            new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5),
            Direction.UP, support, false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
        return true;
    }

    private BlockPos findSupport(BlockPos pos) {
        BlockPos[] candidates = {pos.down(), pos.north(), pos.south(), pos.east(), pos.west(), pos.up()};
        for (BlockPos c : candidates) {
            if (!mc.world.getBlockState(c).isAir()) return c;
        }
        return null;
    }

    private FindItemResult findPlaceableBlock() {
        for (int i = 0; i < 9; i++) {
            var stack = mc.player.getInventory().getStack(i);
            if (stack.getItem() instanceof net.minecraft.item.BlockItem) {
                return new FindItemResult(i, stack.getCount());
            }
        }
        return new FindItemResult(-1, 0);
    }

    @Override
    public String getInfoString() {
        if (lockedTarget == null) return "待機中";
        return placedThisTrap.size() + "個、設置済み";
    }
}
