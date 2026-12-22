package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import io.github.nareekminecraft9.basehunter.utils.ChunkScanQueue;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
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
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class AmethystESP extends Module {
    private static final Logger LOG = LoggerFactory.getLogger(AmethystESP.class);

    /** 範囲外になったチャンクの記録を掃除する間隔(tick)。 */
    private static final int CLEANUP_INTERVAL_TICKS = 100;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgBaseCheck = settings.createGroup("BaseLikelihood");

    private final Setting<List<Block>> blocks = sgGeneral.add(new BlockListSetting.Builder()
        .name("blocks")
        .defaultValue(Blocks.BUDDING_AMETHYST, Blocks.AMETHYST_CLUSTER)
        .build());

    private final Setting<Integer> renderDistance = sgGeneral.add(new IntSetting.Builder()
        .name("render-distance").defaultValue(32).min(1).sliderMax(256).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<SettingColor> side = sgGeneral.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(150, 50, 255, 50)).build());
    private final Setting<SettingColor> line = sgGeneral.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(150, 50, 255, 255)).build());

    // ---- BaseLikelihood(拠点の、可能性、判定) ----
    private final Setting<Boolean> checkBaseLikelihood = sgBaseCheck.add(new BoolSetting.Builder()
        .name("check-base-likelihood")
        .description("周りに、人工的な、ブロックが、あるか、確認し、拠点の、可能性を、判定する。")
        .defaultValue(true).build());

    private final Setting<Integer> checkRadius = sgBaseCheck.add(new IntSetting.Builder()
        .name("check-radius")
        .description("この、半径(ブロック)を、確認する。")
        .defaultValue(6).min(1).sliderMax(16).build());

    private final Setting<List<Block>> artificialIndicators = sgBaseCheck.add(new BlockListSetting.Builder()
        .name("artificial-indicators")
        .description("これらが、近くに、あれば、拠点の、可能性が、高いと、判定する。")
        .defaultValue(
            Blocks.GLASS, Blocks.CHEST, Blocks.BARREL, Blocks.ENDER_CHEST,
            Blocks.STONE_BRICKS, Blocks.SMOOTH_STONE, Blocks.BOOKSHELF,
            Blocks.CRAFTING_TABLE, Blocks.FURNACE, Blocks.TORCH,
            Blocks.LANTERN, Blocks.SEA_LANTERN, Blocks.POLISHED_ANDESITE
        ).build());

    private final Setting<SettingColor> likelyBaseSide = sgBaseCheck.add(new ColorSetting.Builder()
        .name("likely-base-side-color").defaultValue(new SettingColor(255, 0, 255, 60)).build());
    private final Setting<SettingColor> likelyBaseLine = sgBaseCheck.add(new ColorSetting.Builder()
        .name("likely-base-line-color").defaultValue(new SettingColor(255, 0, 255, 255)).build());

    private record Found(BlockPos pos, boolean likelyBase, int artificialCount) {}

    private final Map<ChunkPos, List<Found>> found = new ConcurrentHashMap<>();

    /**
     * ワールドの世代。ワールド切替・無効化のたびに増やし、
     * 古い世代で始まったスキャンの結果は、捨てる。
     */
    private volatile int generation = 0;
    /** スキャン依頼の待ち行列。溜めすぎず、同じチャンクの古い依頼は、捨てる。 */
    private final ChunkScanQueue scanQueue = new ChunkScanQueue(4);
    /** 世代の確認と結果の登録を、ワールド切替による消去と、同時に行わないための鍵。 */
    private final Object scanLock = new Object();
    private ClientWorld lastWorld = null;
    private int cleanupCounter = 0;

    public AmethystESP() {
        super(BaseHunterAddon.CATEGORY, "amethyst-esp",
            "芽生えのアメジストなどを検知し、周りの、人工ブロックから、拠点の可能性を判定する。");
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
        Set<Block> set = new HashSet<>(blocks.get());
        Set<Block> indicators = new HashSet<>(artificialIndicators.get());

        // 設定値は、メインスレッドで読み取り、スナップショットとして、渡す
        boolean checkLikelihood = checkBaseLikelihood.get();
        int radius = checkRadius.get();
        boolean notifyEnabled = notify.get();
        int gen = generation;

        return () -> scan(chunk, set, indicators, checkLikelihood, radius, notifyEnabled, gen);
    }

    private void scan(WorldChunk chunk, Set<Block> set, Set<Block> indicators,
                      boolean checkLikelihood, int radius, boolean notifyEnabled, int gen) {
        try {
            ChunkPos pos = chunk.getPos();
            List<BlockPos> rawList = new ArrayList<>();
            ChunkSection[] sections = chunk.getSectionArray();

            for (int i = 0; i < sections.length; i++) {
                ChunkSection s = sections[i];
                if (s == null || s.isEmpty()) continue;
                if (!s.hasAny(state -> set.contains(state.getBlock()))) continue;

                int baseY = (chunk.getBottomSectionCoord() + i) << 4;
                for (int x = 0; x < 16; x++)
                    for (int y = 0; y < 16; y++)
                        for (int z = 0; z < 16; z++)
                            if (set.contains(s.getBlockState(x, y, z).getBlock()))
                                rawList.add(new BlockPos(pos.getStartX() + x, baseY + y, pos.getStartZ() + z));
            }

            // 古い世代のスキャン結果は、捨てる
            if (gen != generation) return;

            if (rawList.isEmpty()) {
                synchronized (scanLock) {
                    if (gen == generation) found.remove(pos);
                }
                return;
            }

            List<Found> resultList = new ArrayList<>();
            Found firstLikely = null;
            int likelyCount = 0;

            for (BlockPos p : rawList) {
                int artCount = 0;
                boolean likely = false;

                if (checkLikelihood) {
                    artCount = countNearbyArtificial(chunk, p, indicators, radius);
                    likely = artCount >= 3; // 3個以上の、人工ブロックが、あれば、拠点の、可能性、ありと判定
                }
                Found f = new Found(p, likely, artCount);
                resultList.add(f);

                if (likely) {
                    likelyCount++;
                    if (firstLikely == null) firstLikely = f;
                }
            }

            // このチャンクに、以前から、拠点候補が、あったか(再受信で、同じ通知を、繰り返さないため)
            List<Found> previous = found.get(pos);
            boolean hadLikely = false;
            if (previous != null) {
                for (Found f : previous) {
                    if (f.likelyBase()) { hadLikely = true; break; }
                }
            }

            if (gen != generation) return;
            // 世代の確認と登録を、切替による消去と、同時に行わない
            synchronized (scanLock) {
                if (gen != generation) return;
                found.put(pos, resultList);
            }

            // 通知は、チャンクごとに、新しく見つかったときだけ、1回。メインスレッドで出す
            if (notifyEnabled && !hadLikely && firstLikely != null) {
                final Found first = firstLikely;
                final int others = likelyCount - 1;
                mc.execute(() -> ChatUtils.info(
                    "AmethystESP: 拠点の、可能性(人工ブロック:%d個) -> (%d, %d, %d)%s",
                    first.artificialCount(),
                    first.pos().getX(), first.pos().getY(), first.pos().getZ(),
                    others > 0 ? "(他" + others + "件)" : ""));
            }
        } catch (Exception e) {
            LOG.error("AmethystESP: チャンクのスキャンに失敗しました", e);
        }
    }

    // 指定した、アメジストブロックの、周りの、人工ブロックの、数を、数える(同じチャンク内だけ)
    private int countNearbyArtificial(WorldChunk chunk, BlockPos center, Set<Block> indicators, int radius) {
        ChunkPos cp = chunk.getPos();
        int bottomY = chunk.getBottomY();
        int topY = bottomY + chunk.getHeight() - 1;

        // 範囲を、先に、チャンクと世界の高さに、収めておく(ループの中で、判定しない)
        int x0 = Math.max(center.getX() - radius, cp.getStartX());
        int x1 = Math.min(center.getX() + radius, cp.getStartX() + 15);
        int z0 = Math.max(center.getZ() - radius, cp.getStartZ());
        int z1 = Math.min(center.getZ() + radius, cp.getStartZ() + 15);
        int y0 = Math.max(center.getY() - radius, bottomY);
        int y1 = Math.min(center.getY() + radius, topY);

        BlockPos.Mutable cursor = new BlockPos.Mutable();
        int count = 0;

        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    if (indicators.contains(chunk.getBlockState(cursor.set(x, y, z)).getBlock())) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.player == null) return;
        int pcx = mc.player.getChunkPos().x, pcz = mc.player.getChunkPos().z;

        for (Map.Entry<ChunkPos, List<Found>> e : found.entrySet()) {
            ChunkPos cp = e.getKey();
            if (Math.max(Math.abs(cp.x - pcx), Math.abs(cp.z - pcz)) > renderDistance.get()) continue;

            for (Found f : e.getValue()) {
                BlockPos p = f.pos();
                SettingColor s = f.likelyBase() ? likelyBaseSide.get() : side.get();
                SettingColor l = f.likelyBase() ? likelyBaseLine.get() : line.get();

                event.renderer.box(p.getX(), p.getY(), p.getZ(), p.getX() + 1, p.getY() + 1, p.getZ() + 1,
                    s, l, ShapeMode.Both, 0);
            }
        }
    }

    @Override
    public String getInfoString() {
        int total = 0, likely = 0;
        for (List<Found> list : found.values()) {
            total += list.size();
            for (Found f : list) if (f.likelyBase()) likely++;
        }
        return total + " (拠点候補:" + likely + ")";
    }
}
