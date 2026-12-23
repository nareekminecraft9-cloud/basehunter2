package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import io.github.nareekminecraft9.basehunter.utils.ChunkScanQueue;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.ChunkDataEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.network.MeteorExecutor;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.WorldChunk;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class BuriedTreasureFinder extends Module {
    private static final Logger LOG = LoggerFactory.getLogger(BuriedTreasureFinder.class);

    /** 範囲外になったチャンクの記録を掃除する間隔(tick)。 */
    private static final int CLEANUP_INTERVAL_TICKS = 100;

    /** 拠点らしさを示す、人工ブロック。呼び出しのたびに生成しない。 */
    private static final Set<Block> SUSPICIOUS = Set.of(
        Blocks.GLASS, Blocks.STONE_BRICKS, Blocks.BOOKSHELF,
        Blocks.CRAFTING_TABLE, Blocks.FURNACE, Blocks.TORCH, Blocks.LANTERN
    );

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Integer> checkRadius = sg.add(new IntSetting.Builder()
        .name("check-radius")
        .description("チェストの、周りの、この範囲を、確認する。")
        .defaultValue(3).min(1).sliderMax(8).build());

    private final Setting<Integer> maxNearbyChests = sg.add(new IntSetting.Builder()
        .name("max-nearby-chests")
        .description("この数より、多い、チェストが、近くに、あれば、拠点と、みなし、除外する。")
        .defaultValue(1).min(1).sliderMax(10).build());

    private final Setting<Integer> minSandGravel = sg.add(new IntSetting.Builder()
        .name("min-sand-gravel-ratio")
        .description("周りの、ブロックのうち、砂・砂利の、割合が、この%以上なら、候補にする。")
        .defaultValue(60).min(10).sliderMax(100).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Integer> renderDistance = sg.add(new IntSetting.Builder()
        .name("render-distance").defaultValue(64).min(8).sliderMax(256).build());

    private final Setting<SettingColor> buriedSide = sg.add(new ColorSetting.Builder()
        .name("buried-side-color")
        .description("まだ、掘られていない、宝の、色。")
        .defaultValue(new SettingColor(255, 215, 0, 60)).build());
    private final Setting<SettingColor> buriedLine = sg.add(new ColorSetting.Builder()
        .name("buried-line-color").defaultValue(new SettingColor(255, 215, 0, 255)).build());

    private final Setting<SettingColor> dugSide = sg.add(new ColorSetting.Builder()
        .name("dug-side-color")
        .description("すでに、掘られている、宝の、色(中身、残っている、可能性)。")
        .defaultValue(new SettingColor(0, 255, 100, 60)).build());
    private final Setting<SettingColor> dugLine = sg.add(new ColorSetting.Builder()
        .name("dug-line-color").defaultValue(new SettingColor(0, 255, 100, 255)).build());

    private record Found(BlockPos pos, boolean alreadyDug) {}

    private final Map<ChunkPos, List<Found>> found = new ConcurrentHashMap<>();

    /** ワールドの世代。古い世代で始まったスキャンの結果は、捨てる。 */
    private volatile int generation = 0;
    /** スキャン依頼の待ち行列。溜めすぎず、同じチャンクの古い依頼は、捨てる。 */
    private final ChunkScanQueue scanQueue = new ChunkScanQueue(4);
    /** 世代の確認と結果の登録を、ワールド切替による消去と、同時に行わないための鍵。 */
    private final Object scanLock = new Object();
    private ClientWorld lastWorld = null;
    private int cleanupCounter = 0;

    public BuriedTreasureFinder() {
        super(BaseHunterAddon.CATEGORY, "buried-treasure-finder",
            "砂・砂利の下の、単独の、チェストを、検知する(埋もれた宝の、可能性)。掘削済みかも、判定。");
    }

    @Override
    public void onActivate() {
        resetResults();
        lastWorld = mc.world;
    }

    @Override
    public void onDeactivate() {
        resetResults();
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        resetResults();
        lastWorld = null;
    }

    private void resetResults() {
        scanQueue.clear();
        synchronized (scanLock) {
            generation++;
            found.clear();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        // ワールドが変わったら、前のワールドの結果を捨てる
        if (mc.world != lastWorld) {
            resetResults();
            lastWorld = mc.world;
        }
        if (mc.world == null) return;

        scanQueue.pump(this::createScanTask);

        // アンロードされたチャンクの記録を、一定間隔で掃除する
        cleanupCounter++;
        if (cleanupCounter < CLEANUP_INTERVAL_TICKS) return;
        cleanupCounter = 0;

        found.keySet().removeIf(cp -> !mc.world.getChunkManager().isChunkLoaded(cp.x, cp.z));
    }

    @EventHandler
    private void onChunkData(ChunkDataEvent event) {
        // チャンクのデータそのものは、持たず、座標だけを、依頼する
        scanQueue.request(event.chunk().getPos());
    }

    /**
     * 待っているチャンクから、ワーカーで実行する処理を作る。
     * 設定値は、ここ(メインスレッド)で読み取って、スナップショットとして、渡す。
     * すでに、アンロードされたチャンクは、null を返して、飛ばす。
     */
    private Runnable createScanTask(ChunkPos pos) {
        if (mc.world == null || !mc.world.getChunkManager().isChunkLoaded(pos.x, pos.z)) return null;
        final WorldChunk chunk = mc.world.getChunk(pos.x, pos.z);

        // 設定値は、メインスレッドで読み取り、スナップショットとして、渡す
        int radius = checkRadius.get();
        int maxChests = maxNearbyChests.get();
        int minRatio = minSandGravel.get();
        boolean notifyEnabled = notify.get();
        int gen = generation;

        return () -> scan(chunk, radius, maxChests, minRatio, notifyEnabled, gen);
    }

    private void scan(WorldChunk chunk, int radius, int maxChests, int minRatio,
                      boolean notifyEnabled, int gen) {
        try {
            ChunkPos pos = chunk.getPos();
            List<BlockPos> chestPositions = new ArrayList<>();

            // ブロックエンティティは、メインスレッドで、増減する。コピーしてから、走査する
            for (var entry : new ArrayList<>(chunk.getBlockEntities().entrySet())) {
                if (entry.getValue() instanceof ChestBlockEntity) {
                    chestPositions.add(entry.getKey());
                }
            }

            // 古い世代のスキャン結果は、捨てる
            if (gen != generation) return;

            if (chestPositions.isEmpty()) {
                synchronized (scanLock) {
                    if (gen == generation) found.remove(pos);
                }
                return;
            }

            List<Found> candidates = new ArrayList<>();
            Found first = null;
            int firstRatio = 0;

            for (BlockPos chestPos : chestPositions) {
                int nearbyChests = countNearbyChests(chestPositions, chestPos, radius);
                if (nearbyChests > maxChests) continue;

                int ratio = calculateSandGravelRatio(chunk, chestPos, radius);
                if (ratio < minRatio) continue;

                if (hasOtherArtificialBlocks(chunk, chestPos, radius)) continue;

                boolean alreadyDug = isAlreadyDug(chunk, chestPos);
                Found f = new Found(chestPos, alreadyDug);
                candidates.add(f);

                if (first == null) {
                    first = f;
                    firstRatio = ratio;
                }
            }

            if (gen != generation) return;

            List<Found> previous = found.get(pos);
            boolean hadCandidates = previous != null && !previous.isEmpty();

            if (candidates.isEmpty()) {
                synchronized (scanLock) {
                    if (gen == generation) found.remove(pos);
                }
                return;
            }
            // 世代の確認と登録を、切替による消去と、同時に行わない
            synchronized (scanLock) {
                if (gen != generation) return;
                found.put(pos, candidates);
            }

            // 通知は、チャンクごとに、新しく見つかったときだけ、1回。メインスレッドで出す
            if (notifyEnabled && !hadCandidates && first != null) {
                final Found f0 = first;
                final int ratio0 = firstRatio;
                final int others = candidates.size() - 1;
                final String status = f0.alreadyDug() ? "掘削済み(すぐ取れる可能性)" : "未発掘";
                mc.execute(() -> ChatUtils.info(
                    "BuriedTreasureFinder: %s(砂利率:%d%%) -> (%d, %d, %d)%s",
                    status, ratio0,
                    f0.pos().getX(), f0.pos().getY(), f0.pos().getZ(),
                    others > 0 ? "(他" + others + "件)" : ""));
            }
        } catch (Exception e) {
            LOG.error("BuriedTreasureFinder: チャンクのスキャンに失敗しました", e);
        }
    }

    // チェストの、真上が、空気なら、誰かが、すでに、掘った、跡
    private boolean isAlreadyDug(WorldChunk chunk, BlockPos chestPos) {
        try {
            return chunk.getBlockState(chestPos.up()).isAir();
        } catch (Exception e) {
            return false;
        }
    }

    private int countNearbyChests(List<BlockPos> allChests, BlockPos center, int radius) {
        int count = 0;
        for (BlockPos p : allChests) {
            if (p.equals(center)) continue;
            if (p.isWithinDistance(center, radius * 2)) count++;
        }
        return count;
    }

    private int calculateSandGravelRatio(WorldChunk chunk, BlockPos center, int radius) {
        int total = 0, sandGravel = 0;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos check = center.add(dx, dy, dz);
                    if ((check.getX() >> 4) != (center.getX() >> 4)) continue;
                    if ((check.getZ() >> 4) != (center.getZ() >> 4)) continue;

                    try {
                        Block b = chunk.getBlockState(check).getBlock();
                        if (b == Blocks.AIR) continue;
                        total++;
                        if (b == Blocks.SAND || b == Blocks.GRAVEL || b == Blocks.RED_SAND) {
                            sandGravel++;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return total == 0 ? 0 : (sandGravel * 100 / total);
    }

    private boolean hasOtherArtificialBlocks(WorldChunk chunk, BlockPos center, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -1; dy <= 2; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos check = center.add(dx, dy, dz);
                    if ((check.getX() >> 4) != (center.getX() >> 4)) continue;
                    if ((check.getZ() >> 4) != (center.getZ() >> 4)) continue;

                    try {
                        if (SUSPICIOUS.contains(chunk.getBlockState(check).getBlock())) {
                            return true;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return false;
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.player == null) return;
        int pcx = mc.player.getChunkPos().x, pcz = mc.player.getChunkPos().z;

        for (var e : found.entrySet()) {
            ChunkPos cp = e.getKey();
            if (Math.max(Math.abs(cp.x - pcx), Math.abs(cp.z - pcz)) > renderDistance.get()) continue;

            for (Found f : e.getValue()) {
                BlockPos p = f.pos();
                SettingColor s = f.alreadyDug() ? dugSide.get() : buriedSide.get();
                SettingColor l = f.alreadyDug() ? dugLine.get() : buriedLine.get();

                event.renderer.box(p.getX(), p.getY(), p.getZ(), p.getX() + 1, p.getY() + 1, p.getZ() + 1,
                    s, l, ShapeMode.Both, 0);
            }
        }
    }

    @Override
    public String getInfoString() {
        int total = 0, dug = 0;
        for (List<Found> list : found.values()) {
            total += list.size();
            for (Found f : list) if (f.alreadyDug()) dug++;
        }
        return total + "(掘削済み:" + dug + ")";
    }
}
