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
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PillarBlock;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class DeepslateOrientationESP extends Module {
    private static final Logger LOG = LoggerFactory.getLogger(DeepslateOrientationESP.class);

    /** 範囲外になったチャンクの記録を掃除する間隔(tick)。 */
    private static final int CLEANUP_INTERVAL_TICKS = 100;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Integer> clusterThreshold = sg.add(new IntSetting.Builder()
        .name("cluster-threshold")
        .description("同じ向きの深層岩系ブロックが、この個数以上、隣接して、まとまっていたら、怪しいと判定する。")
        .defaultValue(6).min(2).sliderMax(30).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Integer> renderDistance = sg.add(new IntSetting.Builder()
        .name("render-distance").defaultValue(32).min(8).sliderMax(128).build());

    private final Setting<SettingColor> side = sg.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(255, 140, 0, 50)).build());
    private final Setting<SettingColor> line = sg.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(255, 140, 0, 255)).build());

    private final Map<ChunkPos, List<BlockPos>> found = new ConcurrentHashMap<>();

    /** ワールドの世代。古い世代で始まったスキャンの結果は、捨てる。 */
    private volatile int generation = 0;
    /** スキャン依頼の待ち行列。溜めすぎず、同じチャンクの古い依頼は、捨てる。 */
    private final ChunkScanQueue scanQueue = new ChunkScanQueue(4);
    /** 世代の確認と結果の登録を、ワールド切替による消去と、同時に行わないための鍵。 */
    private final Object scanLock = new Object();
    private ClientWorld lastWorld = null;
    private int cleanupCounter = 0;

    public DeepslateOrientationESP() {
        super(BaseHunterAddon.CATEGORY, "deepslate-orientation-esp",
            "深層岩系ブロックの向きが、不自然にそろっている場所を検知する(置き直しの痕跡)。");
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
        int threshold = clusterThreshold.get();
        boolean notifyEnabled = notify.get();
        int gen = generation;

        return () -> scan(chunk, threshold, notifyEnabled, gen);
    }

    private void scan(WorldChunk chunk, int threshold, boolean notifyEnabled, int gen) {
        try {
            ChunkPos pos = chunk.getPos();

            // 軸のある深層岩のうち、横向き(X軸・Z軸)のものだけを集める
            // (自然生成の深層岩は縦向き(Y軸)が基本なので、横向きがまとまっていれば、置き直しの痕跡)
            Set<BlockPos> xAxis = new HashSet<>();
            Set<BlockPos> zAxis = new HashSet<>();
            ChunkSection[] sections = chunk.getSectionArray();

            for (int i = 0; i < sections.length; i++) {
                ChunkSection s = sections[i];
                if (s == null || s.isEmpty()) continue;
                if (!s.hasAny(state -> state.isOf(Blocks.DEEPSLATE))) continue;

                int baseY = (chunk.getBottomSectionCoord() + i) << 4;
                for (int x = 0; x < 16; x++) {
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            BlockState state = s.getBlockState(x, y, z);
                            if (!isDeepslatePillar(state)) continue;

                            Direction.Axis axis = state.get(PillarBlock.AXIS);
                            if (axis == Direction.Axis.Y) continue;

                            BlockPos worldPos = new BlockPos(pos.getStartX() + x, baseY + y, pos.getStartZ() + z);
                            if (axis == Direction.Axis.X) xAxis.add(worldPos);
                            else zAxis.add(worldPos);
                        }
                    }
                }
            }

            // 隣接して、まとまっている(連結成分の大きさが、しきい値以上の)ものだけを、怪しいと判定
            List<BlockPos> suspicious = new ArrayList<>();
            collectClusters(xAxis, threshold, suspicious);
            collectClusters(zAxis, threshold, suspicious);

            // 古い世代のスキャン結果は、捨てる
            if (gen != generation) return;

            List<BlockPos> previous = found.get(pos);
            boolean hadSuspicious = previous != null && !previous.isEmpty();

            if (suspicious.isEmpty()) {
                synchronized (scanLock) {
                    if (gen == generation) found.remove(pos);
                }
                return;
            }
            // 世代の確認と登録を、切替による消去と、同時に行わない
            synchronized (scanLock) {
                if (gen != generation) return;
                found.put(pos, suspicious);
            }

            // 通知は、チャンクごとに、新しく見つかったときだけ、1回。メインスレッドで出す
            if (notifyEnabled && !hadSuspicious) {
                final int count = suspicious.size();
                mc.execute(() -> ChatUtils.info(
                    "DeepslateOrientationESP: 不自然な向きの、深層岩を検知(%d個) -> chunk(%d, %d)",
                    count, pos.x, pos.z));
            }
        } catch (Exception e) {
            LOG.error("DeepslateOrientationESP: チャンクのスキャンに失敗しました", e);
        }
    }

    /**
     * 上下左右前後で、隣り合うブロックを1つのまとまりとして数え、
     * threshold 個以上のまとまりに含まれるブロックを、result に追加する。
     */
    private void collectClusters(Set<BlockPos> blocks, int threshold, List<BlockPos> result) {
        Set<BlockPos> remaining = new HashSet<>(blocks);

        for (BlockPos start : blocks) {
            if (!remaining.remove(start)) continue;

            List<BlockPos> cluster = new ArrayList<>();
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            queue.add(start);

            while (!queue.isEmpty()) {
                BlockPos current = queue.poll();
                cluster.add(current);

                for (Direction d : Direction.values()) {
                    BlockPos next = current.offset(d);
                    if (remaining.remove(next)) queue.add(next);
                }
            }

            if (cluster.size() >= threshold) result.addAll(cluster);
        }
    }

    // 向き(axis)を持つ、自然生成の深層岩か(軸を持つのは、DEEPSLATE だけ)
    private boolean isDeepslatePillar(BlockState state) {
        return state.isOf(Blocks.DEEPSLATE) && state.contains(PillarBlock.AXIS);
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.player == null) return;
        int pcx = mc.player.getChunkPos().x, pcz = mc.player.getChunkPos().z;

        for (var e : found.entrySet()) {
            ChunkPos cp = e.getKey();
            if (Math.max(Math.abs(cp.x - pcx), Math.abs(cp.z - pcz)) > renderDistance.get()) continue;

            for (BlockPos p : e.getValue()) {
                event.renderer.box(p.getX(), p.getY(), p.getZ(), p.getX() + 1, p.getY() + 1, p.getZ() + 1,
                    side.get(), line.get(), ShapeMode.Both, 0);
            }
        }
    }

    @Override
    public String getInfoString() {
        return String.valueOf(found.values().stream().mapToInt(List::size).sum());
    }
}
