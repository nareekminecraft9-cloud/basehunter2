package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import io.github.nareekminecraft9.basehunter.utils.ChunkScanQueue;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.game.ReceiveMessageEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.BlockUpdateEvent;
import meteordevelopment.meteorclient.events.world.ChunkDataEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.network.MeteorExecutor;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.block.entity.*;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class BaseChunkFinder extends Module {
    private static final Logger LOG = LoggerFactory.getLogger(BaseChunkFinder.class);

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgBlocks = settings.createGroup("Blocks");
    private final SettingGroup sgValuable = settings.createGroup("Valuables");
    private final SettingGroup sgLoot = settings.createGroup("LootDrop");
    private final SettingGroup sgExisting = settings.createGroup("ExistingLootDrop");
    private final SettingGroup sgRender = settings.createGroup("Render");

    // ---- General ----
    private final Setting<Integer> threshold = sgGeneral.add(new IntSetting.Builder()
        .name("score-threshold")
        .description("このスコア以上のチャンクを拠点候補として表示する。")
        .defaultValue(8).min(1).sliderMax(100).build());

    private final Setting<Integer> ignoreRadius = sgGeneral.add(new IntSetting.Builder()
        .name("ignore-spawn-radius")
        .description("原点(0,0)からこのチャンク数以内は無視する。")
        .defaultValue(100).min(0).sliderMax(2000).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify")
        .description("候補を見つけたら、座標と理由をチャットに表示する。")
        .defaultValue(true).build());

    // ---- Blocks ----
    private final Setting<List<Block>> artificialBlocks = sgBlocks.add(new BlockListSetting.Builder()
        .name("artificial-blocks")
        .description("人工物っぽいブロック。1個につき1点。")
        .defaultValue(
            Blocks.GLASS, Blocks.GLASS_PANE, Blocks.SMOOTH_STONE,
            Blocks.WHITE_CONCRETE, Blocks.GRAY_CONCRETE, Blocks.BLACK_CONCRETE,
            Blocks.BOOKSHELF, Blocks.CRAFTING_TABLE, Blocks.SEA_LANTERN,
            Blocks.REDSTONE_LAMP, Blocks.OBSERVER, Blocks.PISTON, Blocks.STICKY_PISTON,
            Blocks.END_ROD, Blocks.LANTERN, Blocks.BEACON, Blocks.ENCHANTING_TABLE)
        .build());

    // ---- Valuables ----
    private final Setting<Boolean> valuableEnabled = sgValuable.add(new BoolSetting.Builder()
        .name("valuable-detect")
        .description("貴重品ブロックを検知する。")
        .defaultValue(true).build());

    private final Setting<List<Block>> valuableBlocks = sgValuable.add(new BlockListSetting.Builder()
        .name("valuable-blocks")
        .description("貴重品として扱うブロック。")
        .defaultValue(
            Blocks.NETHERITE_BLOCK, Blocks.DIAMOND_BLOCK, Blocks.EMERALD_BLOCK,
            Blocks.GOLD_BLOCK, Blocks.LAPIS_BLOCK)
        .build());

    private final Setting<Integer> valuableScore = sgValuable.add(new IntSetting.Builder()
        .name("valuable-score")
        .description("貴重品ブロック1個あたりのスコア。")
        .defaultValue(5).min(1).sliderMax(50).build());

    private final Setting<Boolean> flagOnValuable = sgValuable.add(new BoolSetting.Builder()
        .name("flag-on-valuable")
        .description("貴重品が1個でもあれば、スコアが足りなくても候補にする。")
        .defaultValue(true).build());

    private final Setting<Boolean> valuableAsLoot = sgValuable.add(new BoolSetting.Builder()
        .name("valuable-appear-as-lootdrop")
        .description("近くに誰もいないのに貴重品ブロックが出現したらLootDropとして扱う。")
        .defaultValue(true).build());

    private final Setting<SettingColor> valSide = sgValuable.add(new ColorSetting.Builder()
        .name("valuable-side-color").defaultValue(new SettingColor(0, 220, 255, 50)).build());

    private final Setting<SettingColor> valLine = sgValuable.add(new ColorSetting.Builder()
        .name("valuable-line-color").defaultValue(new SettingColor(0, 220, 255, 255)).build());

    // ---- LootDrop (出現を検知) ----
    private final Setting<Boolean> lootEnabled = sgLoot.add(new BoolSetting.Builder()
        .name("lootdrop-detect")
        .description("LootDropを検知する。")
        .defaultValue(true).build());

    private final Setting<List<Block>> lootBlocks = sgLoot.add(new BlockListSetting.Builder()
        .name("lootdrop-blocks")
        .description("LootDropとして扱うブロック。サーバーに合わせて変更する。")
        .defaultValue(Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.BARREL, Blocks.ENDER_CHEST)
        .build());

    private final Setting<Integer> playerDistance = sgLoot.add(new IntSetting.Builder()
        .name("ignore-near-players")
        .description("他のプレイヤーがこの距離(ブロック)以内にいたら、プレイヤーが置いたものとして無視する。")
        .defaultValue(6).min(0).sliderMax(30).build());

    private final Setting<List<String>> chatKeywords = sgLoot.add(new StringListSetting.Builder()
        .name("chat-keywords")
        .description("チャットにこの言葉と座標があれば、LootDropとして扱う。")
        .defaultValue(List.of("loot", "airdrop", "supply"))
        .build());

    private final Setting<Integer> lootTimeout = sgLoot.add(new IntSetting.Builder()
        .name("lootdrop-timeout-minutes")
        .description("この分数が過ぎたらLootDropの表示を消す。")
        .defaultValue(10).min(1).sliderMax(60).build());

    private final Setting<Boolean> lootTracer = sgLoot.add(new BoolSetting.Builder()
        .name("lootdrop-tracer")
        .description("LootDropへ線を引く。")
        .defaultValue(true).build());

    private final Setting<SettingColor> lootSide = sgLoot.add(new ColorSetting.Builder()
        .name("lootdrop-side-color").defaultValue(new SettingColor(255, 215, 0, 40)).build());

    private final Setting<SettingColor> lootLine = sgLoot.add(new ColorSetting.Builder()
        .name("lootdrop-line-color").defaultValue(new SettingColor(255, 215, 0, 255)).build());

    // ---- ExistingLootDrop (設置済みを検知) ----
    private final Setting<Boolean> existingEnabled = sgExisting.add(new BoolSetting.Builder()
        .name("existing-lootdrop-detect")
        .description("すでに置いてあるLootDropを、貴重品ブロックのまとまりから検知する。")
        .defaultValue(true).build());

    private final Setting<List<Block>> ldBlocks = sgExisting.add(new BlockListSetting.Builder()
        .name("ld-valuable-blocks")
        .description("LootDropの目印にするブロック。天然では生成されないものがおすすめ。")
        .defaultValue(Blocks.NETHERITE_BLOCK, Blocks.DIAMOND_BLOCK, Blocks.EMERALD_BLOCK)
        .build());

    private final Setting<Boolean> onlyUnderwater = sgExisting.add(new BoolSetting.Builder()
        .name("only-underwater")
        .description("水に接しているブロックだけ対象にする(海中のLootDrop用)。")
        .defaultValue(true).build());

    private final Setting<Integer> minLdValuables = sgExisting.add(new IntSetting.Builder()
        .name("min-valuables")
        .description("同じチャンクにこの個数以上あれば検知する。")
        .defaultValue(1).min(1).sliderMax(50).build());

    private final Setting<Integer> minLdBarrels = sgExisting.add(new IntSetting.Builder()
        .name("min-barrels")
        .description("同じチャンクに樽がこの数以上必要。0なら樽は不要。")
        .defaultValue(0).min(0).sliderMax(50).build());

    private final Setting<SettingColor> existSide = sgExisting.add(new ColorSetting.Builder()
        .name("existing-side-color").defaultValue(new SettingColor(255, 0, 255, 40)).build());

    private final Setting<SettingColor> existLine = sgExisting.add(new ColorSetting.Builder()
        .name("existing-line-color").defaultValue(new SettingColor(255, 0, 255, 255)).build());

    // ---- Render ----
    private final Setting<Integer> renderDistance = sgRender.add(new IntSetting.Builder()
        .name("render-distance")
        .description("この距離(チャンク)以内の候補だけ描画する。")
        .defaultValue(64).min(1).sliderMax(512).build());

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode").defaultValue(ShapeMode.Both).build());

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(255, 80, 0, 25)).build());

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(255, 80, 0, 255)).build());

    private final Setting<Boolean> tracers = sgRender.add(new BoolSetting.Builder()
        .name("tracers").description("候補チャンクへ線を引く。").defaultValue(false).build());

    // ---- Entities ----
    private final SettingGroup sgEntity = settings.createGroup("Entities");

    private final Setting<Boolean> entityDetect = sgEntity.add(new BoolSetting.Builder()
        .name("entity-detect")
        .description("防具立て・額縁・絵画・ホッパー付きトロッコ・ボートなどを検知する。")
        .defaultValue(true).build());

    private final Setting<Integer> entityThreshold = sgEntity.add(new IntSetting.Builder()
        .name("entity-threshold")
        .description("チャンク内のエンティティの点数が、これ以上なら表示する(防具立て・額縁は1個3点)。")
        .defaultValue(6).min(1).sliderMax(40).build());

    private final Setting<SettingColor> entitySide = sgEntity.add(new ColorSetting.Builder()
        .name("entity-side-color").defaultValue(new SettingColor(0, 255, 120, 25)).build());

    private final Setting<SettingColor> entityLine = sgEntity.add(new ColorSetting.Builder()
        .name("entity-line-color").defaultValue(new SettingColor(0, 255, 120, 255)).build());

    // ---- Filter / Traces ----
    private final SettingGroup sgFilter = settings.createGroup("Filter");

    private final Setting<Boolean> excludeNatural = sgFilter.add(new BoolSetting.Builder()
        .name("exclude-natural-structures")
        .description("スポナー・試練の間・村の鐘・スカルクシュリーカー・エンドポータル枠があるチャンクは、チェストなどを数えない(シュルカー・エンダーチェスト・貴重品は数える)。")
        .defaultValue(true).build());

    private final Setting<Integer> maxSameType = sgFilter.add(new IntSetting.Builder()
        .name("max-same-type")
        .description("同じ種類のブロックが、チャンク内にこの数より多いときは、その種類を数えない(自然地形や単調な建材の誤検知対策)。")
        .defaultValue(64).min(4).sliderMax(512).build());

    private final Setting<List<Block>> scatteredBlocks = sgFilter.add(new BlockListSetting.Builder()
        .name("scattered-blocks")
        .description("雑に置かれがちなブロック(松明・作業台など)。1個につき1点。")
        .defaultValue(Blocks.TORCH, Blocks.WALL_TORCH, Blocks.SOUL_TORCH, Blocks.SOUL_WALL_TORCH,
            Blocks.CRAFTING_TABLE, Blocks.FURNACE, Blocks.LADDER, Blocks.SCAFFOLDING)
        .build());

    private final Setting<Boolean> orphanLeaves = sgFilter.add(new BoolSetting.Builder()
        .name("orphan-leaves")
        .description("原木を失って、枯れる前の葉(伐採の跡)を検知する。")
        .defaultValue(true).build());

    private final Setting<Integer> orphanLeavesMin = sgFilter.add(new IntSetting.Builder()
        .name("orphan-leaves-min")
        .description("この枚数以上あれば、伐採の跡とみなす。")
        .defaultValue(12).min(1).sliderMax(100).build());

    private final Setting<Boolean> newChunkHighlight = sgFilter.add(new BoolSetting.Builder()
        .name("new-chunk-highlight")
        .description("新しく生成されたと思われるチャンク(水や溶岩が流れ始めた)に印を付ける。印の無い帯が、誰かの通った跡の目安。")
        .defaultValue(false).build());

    private final Setting<SettingColor> newChunkColor = sgFilter.add(new ColorSetting.Builder()
        .name("new-chunk-color").defaultValue(new SettingColor(255, 40, 40, 160)).build());

    private final Setting<Boolean> machineDetect = sgFilter.add(new BoolSetting.Builder()
        .name("machine-detect")
        .description("ホッパー・ディスペンサー・オブザーバー・ピストンなどの、装置の密集を検知する。")
        .defaultValue(true).build());

    private final Setting<Integer> machineMin = sgFilter.add(new IntSetting.Builder()
        .name("machine-min")
        .description("チャンク内の装置の部品が、この数以上なら、密集とみなす。")
        .defaultValue(8).min(2).sliderMax(64).build());

    private final Setting<Integer> machineScore = sgFilter.add(new IntSetting.Builder()
        .name("machine-score")
        .description("装置の密集に加える点数。")
        .defaultValue(10).min(1).sliderMax(50).build());

    /** 装置の部品(ホッパーとディスペンサーは、ブロックエンティティとして別に数える)。 */
    private static final Set<Block> MACHINE_BLOCKS = Set.of(
        Blocks.REPEATER, Blocks.COMPARATOR, Blocks.REDSTONE_WIRE, Blocks.REDSTONE_TORCH,
        Blocks.REDSTONE_WALL_TORCH, Blocks.REDSTONE_BLOCK, Blocks.OBSERVER, Blocks.PISTON,
        Blocks.STICKY_PISTON, Blocks.SLIME_BLOCK, Blocks.HONEY_BLOCK, Blocks.TARGET);

    /** このブロックがあるチャンクは、自然の構造物とみなす。 */
    private static final Set<Block> NATURAL_MARKERS = Set.of(
        Blocks.SPAWNER, Blocks.TRIAL_SPAWNER, Blocks.VAULT, Blocks.BELL,
        Blocks.SCULK_SHRIEKER, Blocks.END_PORTAL_FRAME);

    private record Result(int score, String reason) {}
    private record Drop(BlockPos pos, long time, String reason, boolean checkBlock) {}
    private record Cluster(List<BlockPos> positions, BlockPos min, BlockPos max, String reason) {}

    /**
     * 座標の書式。x y z / x, y, z / X: x Y: y Z: z など、区切りだけで並んだ3つの整数。
     * 関係のない数字(時刻、個数など)を、座標に混ぜないため、数字同士が、隣り合っていることを要求する。
     */
    private static final Pattern COORD3 = Pattern.compile(
        "(?i)(?:\\bx\\s*[:=]?\\s*)?(-?\\d+)\\s*[,/\\s]\\s*(?:\\by\\s*[:=]?\\s*)?(-?\\d+)\\s*[,/\\s]\\s*(?:\\bz\\s*[:=]?\\s*)?(-?\\d+)");
    private static final Pattern COORD2 = Pattern.compile(
        "(?i)(?:\\bx\\s*[:=]?\\s*)?(-?\\d+)\\s*[,/\\s]\\s*(?:\\bz\\s*[:=]?\\s*)?(-?\\d+)");

    /**
     * スキャン開始時に、メインスレッドで読み取った設定値。
     * ワーカースレッドから、Setting を直接読まないために使う。
     */
    private record ScanConfig(int ignoreRadius, boolean existingEnabled, Set<Block> ldSet,
                              boolean underwaterOnly, int minLdValuables, int minLdBarrels,
                              boolean notifyEnabled, int threshold,
                              boolean excludeNatural, int maxSameType, Set<Block> scattered,
                              boolean orphanLeaves, int orphanLeavesMin,
                              boolean machineDetect, int machineMin, int machineScore) {}

    /** ワールドの世代。無効化・切断・ワールド切替のたびに増やし、古い世代のスキャン結果は、捨てる。 */
    private volatile int generation = 0;
    /** スキャン依頼の待ち行列。溜めすぎず、同じチャンクの古い依頼は、捨てる。 */
    private final ChunkScanQueue scanQueue = new ChunkScanQueue(4);
    /** 世代の確認と結果の登録を、ワールド切替による消去と、同時に行わないための鍵。 */
    private final Object scanLock = new Object();

    private final Map<ChunkPos, Result> found = new ConcurrentHashMap<>();
    private final Map<ChunkPos, List<BlockPos>> valuables = new ConcurrentHashMap<>();
    private final Map<ChunkPos, Cluster> existingLoot = new ConcurrentHashMap<>();
    private final Map<BlockPos, Drop> drops = new ConcurrentHashMap<>();
    /** エンティティから見つかった候補。一度見つけたら、ワールドが変わるまで覚えておく。 */
    private final Map<ChunkPos, Result> entityFound = new ConcurrentHashMap<>();
    private final Set<ChunkPos> newChunks = ConcurrentHashMap.newKeySet();
    private ClientWorld lastWorld;
    private int tickCounter = 0;

    public BaseChunkFinder() {
        super(BaseHunterAddon.CATEGORY, "base-chunk-finder",
            "拠点がありそうなチャンク、貴重品ブロック、LootDropを検出してハイライトする。");
    }

    @Override
    public void onActivate() {
        clearAll();
        lastWorld = mc.world;
    }

    @Override
    public void onDeactivate() {
        clearAll();
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        clearAll();
    }

    private void clearAll() {
        scanQueue.clear();
        synchronized (scanLock) {
            generation++;
            found.clear();
            valuables.clear();
            existingLoot.clear();
            drops.clear();
            entityFound.clear();
            newChunks.clear();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world != lastWorld) {
            clearAll();
            lastWorld = mc.world;
        }
        if (mc.world == null) return;

        scanQueue.pump(this::createScanTask);

        long now = System.currentTimeMillis();
        long timeout = lootTimeout.get() * 60_000L;
        Set<Block> lootSet = lootSet();

        for (Drop d : drops.values()) {
            BlockPos p = d.pos();
            if (now - d.time() > timeout) {
                drops.remove(p);
                continue;
            }
            if (d.checkBlock() && mc.world.getChunkManager().isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) {
                if (!lootSet.contains(mc.world.getBlockState(p).getBlock())) {
                    drops.remove(p);
                }
            }
        }

        tickCounter++;
        if (tickCounter % 40 == 0) {
            if (entityDetect.get()) scanEntities();

            // 貴重品ブロックが無くなっていたら、表示から消す
            Set<Block> valSet = new HashSet<>(valuableBlocks.get());
            for (Map.Entry<ChunkPos, List<BlockPos>> e : valuables.entrySet()) {
                ChunkPos cp = e.getKey();
                if (!mc.world.getChunkManager().isChunkLoaded(cp.x, cp.z)) continue;

                List<BlockPos> keep = new ArrayList<>();
                for (BlockPos p : e.getValue()) {
                    if (valSet.contains(mc.world.getBlockState(p).getBlock())) keep.add(p);
                }
                if (keep.isEmpty()) {
                    valuables.remove(cp);
                } else if (keep.size() != e.getValue().size()) {
                    valuables.put(cp, keep);
                }
            }

            // 設置済みLootDropの目印が無くなっていたら、表示から消す
            Set<Block> ldSet = new HashSet<>(ldBlocks.get());
            for (Map.Entry<ChunkPos, Cluster> e : existingLoot.entrySet()) {
                ChunkPos cp = e.getKey();
                if (!mc.world.getChunkManager().isChunkLoaded(cp.x, cp.z)) continue;

                boolean any = false;
                for (BlockPos p : e.getValue().positions()) {
                    if (ldSet.contains(mc.world.getBlockState(p).getBlock())) {
                        any = true;
                        break;
                    }
                }
                if (!any) existingLoot.remove(cp);
            }
        }
    }

    /** 読み込まれているエンティティを、チャンクごとに点数にする(メインスレッド)。 */
    private void scanEntities() {
        Map<ChunkPos, Map<String, int[]>> byChunk = new HashMap<>();

        for (Entity e : mc.world.getEntities()) {
            String id = Registries.ENTITY_TYPE.getId(e.getType()).getPath();
            int points = entityWeight(id);
            if (points <= 0) continue;

            ChunkPos cp = e.getChunkPos();
            if (Math.max(Math.abs(cp.x), Math.abs(cp.z)) < ignoreRadius.get()) continue;

            int[] a = byChunk.computeIfAbsent(cp, k -> new HashMap<>())
                .computeIfAbsent(e.getType().getName().getString(), k -> new int[2]);
            a[0]++;
            a[1] += points;
        }

        for (Map.Entry<ChunkPos, Map<String, int[]>> entry : byChunk.entrySet()) {
            int score = 0;
            for (int[] a : entry.getValue().values()) score += a[1];
            if (score < entityThreshold.get()) continue;

            ChunkPos cp = entry.getKey();
            String reason = describe(entry.getValue());
            boolean isNew = entityFound.put(cp, new Result(score, reason)) == null;
            if (isNew && notify.get()) {
                ChatUtils.info("BaseHunter: エンティティ候補 chunk (%d, %d) / block (%d, %d)",
                    cp.x, cp.z, cp.getStartX(), cp.getStartZ());
                ChatUtils.info("BaseHunter:   理由: %s", reason);
            }
        }
    }

    /** エンティティ1体の点数。チェスト付きトロッコは、廃坑に自然に湧くので、低くしている。 */
    private static int entityWeight(String id) {
        if (id.equals("armor_stand") || id.endsWith("item_frame")) return 3;
        if (id.equals("hopper_minecart") || id.endsWith("_chest_boat") || id.equals("bamboo_chest_raft")) return 3;
        if (id.equals("painting") || id.equals("furnace_minecart") || id.equals("tnt_minecart")) return 2;
        if (id.equals("chest_minecart") || id.endsWith("_boat") || id.equals("bamboo_raft")) return 1;
        return 0;
    }

    private Set<Block> lootSet() {
        Set<Block> set = new HashSet<>(lootBlocks.get());
        if (valuableAsLoot.get()) set.addAll(valuableBlocks.get());
        return set;
    }

    // ---------------- 拠点チャンク・貴重品・設置済みLootDropの検出 ----------------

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
        final Set<Block> blockSet = new HashSet<>(artificialBlocks.get());
        final Set<Block> valSet = valuableEnabled.get() ? new HashSet<>(valuableBlocks.get()) : new HashSet<>();
        final int valPoints = valuableScore.get();
        final boolean flagVal = flagOnValuable.get();

        // ワーカースレッドで使う設定値は、すべて、ここで(メインスレッドで)読み取る
        final ScanConfig cfg = new ScanConfig(
            ignoreRadius.get(),
            existingEnabled.get(),
            existingEnabled.get() ? new HashSet<>(ldBlocks.get()) : new HashSet<>(),
            onlyUnderwater.get(),
            minLdValuables.get(),
            minLdBarrels.get(),
            notify.get(),
            threshold.get(),
            excludeNatural.get(),
            maxSameType.get(),
            new HashSet<>(scatteredBlocks.get()),
            orphanLeaves.get(),
            orphanLeavesMin.get(),
            machineDetect.get(),
            machineMin.get(),
            machineScore.get());
        final int gen = generation;

        return () -> scan(chunk, blockSet, valSet, valPoints, flagVal, cfg, gen);
    }

    private void scan(WorldChunk chunk, Set<Block> blockSet, Set<Block> valSet, int valPoints,
                      boolean flagVal, ScanConfig cfg, int gen) {
        try {
            ChunkPos pos = chunk.getPos();

            if (gen != generation) return;

            if (Math.max(Math.abs(pos.x), Math.abs(pos.z)) < cfg.ignoreRadius()) {
                synchronized (scanLock) {
                    if (gen == generation) {
                        found.remove(pos);
                        valuables.remove(pos);
                        existingLoot.remove(pos);
                    }
                }
                return;
            }

            // 名前 -> {個数, 点数}
            Map<String, int[]> parts = new HashMap<>();
            List<BlockPos> barrels = new ArrayList<>();

            for (BlockEntity be : new ArrayList<>(chunk.getBlockEntities().values())) {
                if (be instanceof BarrelBlockEntity) barrels.add(be.getPos());
                int w = weight(be);
                if (w <= 0) continue;
                int[] a = parts.computeIfAbsent(label(be), k -> new int[2]);
                a[0]++;
                a[1] += w;
            }

            Set<Block> ldSet = cfg.ldSet();
            boolean underwaterOnly = cfg.underwaterOnly();

            List<BlockPos> valPositions = new ArrayList<>();
            List<BlockPos> ldPositions = new ArrayList<>();
            int valTotal = 0;

            boolean natural = false;
            int orphan = 0;
            int machineBlocks = 0;
            Set<Block> scattered = cfg.scattered();

            {
                Map<Block, Integer> counts = new HashMap<>();
                Map<Block, Integer> valCounts = new HashMap<>();

                ChunkSection[] sections = chunk.getSectionArray();
                for (int i = 0; i < sections.length; i++) {
                    ChunkSection section = sections[i];
                    if (section == null || section.isEmpty()) continue;
                    if (!section.hasAny(state -> {
                        Block bl = state.getBlock();
                        return blockSet.contains(bl) || valSet.contains(bl) || ldSet.contains(bl)
                            || scattered.contains(bl) || NATURAL_MARKERS.contains(bl)
                            || (cfg.orphanLeaves() && bl instanceof LeavesBlock)
                            || (cfg.machineDetect() && MACHINE_BLOCKS.contains(bl));
                    })) continue;

                    int baseY = (chunk.getBottomSectionCoord() + i) << 4;

                    for (int x = 0; x < 16; x++) {
                        for (int y = 0; y < 16; y++) {
                            for (int z = 0; z < 16; z++) {
                                BlockState blockState = section.getBlockState(x, y, z);
                                Block b = blockState.getBlock();

                                if (NATURAL_MARKERS.contains(b)) natural = true;
                                if (cfg.machineDetect() && MACHINE_BLOCKS.contains(b)) machineBlocks++;

                                // 原木から離れて、枯れる予定の葉(人が置いた葉は除く)
                                if (cfg.orphanLeaves() && b instanceof LeavesBlock
                                    && !blockState.get(LeavesBlock.PERSISTENT)
                                    && blockState.get(LeavesBlock.DISTANCE) == 7) {
                                    orphan++;
                                }

                                if (valSet.contains(b)) {
                                    valCounts.merge(b, 1, Integer::sum);
                                    if (valPositions.size() < 256) {
                                        valPositions.add(new BlockPos(pos.getStartX() + x, baseY + y, pos.getStartZ() + z));
                                    }
                                } else if (blockSet.contains(b) || scattered.contains(b)) {
                                    counts.merge(b, 1, Integer::sum);
                                }

                                if (ldSet.contains(b) && ldPositions.size() < 256) {
                                    BlockPos bp = new BlockPos(pos.getStartX() + x, baseY + y, pos.getStartZ() + z);
                                    if (!underwaterOnly || nearWater(chunk, bp)) ldPositions.add(bp);
                                }
                            }
                        }
                    }
                }

                for (Map.Entry<Block, Integer> e : counts.entrySet()) {
                    // 同じ種類が多すぎるものは、数えない
                    if (e.getValue() > cfg.maxSameType()) continue;
                    int[] a = parts.computeIfAbsent(e.getKey().getName().getString(), k -> new int[2]);
                    a[0] += e.getValue();
                    a[1] += e.getValue();
                }

                for (Map.Entry<Block, Integer> e : valCounts.entrySet()) {
                    int[] a = parts.computeIfAbsent(e.getKey().getName().getString() + "(貴重品)", k -> new int[2]);
                    a[0] += e.getValue();
                    a[1] += e.getValue() * valPoints;
                    valTotal += e.getValue();
                }
            }

            if (orphan >= cfg.orphanLeavesMin()) {
                parts.put("原木の無い葉(伐採跡)", new int[]{orphan, Math.min(10, Math.max(1, orphan / 3))});
            }

            // 装置の密集(ホッパー・ディスペンサーと、回路の部品の合計)
            if (cfg.machineDetect()) {
                int total = machineBlocks;
                for (String name : new String[]{"ホッパー", "ディスペンサー/ドロッパー"}) {
                    int[] a = parts.get(name);
                    if (a != null) total += a[0];
                }
                if (total >= cfg.machineMin()) {
                    parts.put("装置の密集", new int[]{total, cfg.machineScore()});
                }
            }

            // 自然の構造物では、ありふれたものを数えない
            if (natural && cfg.excludeNatural()) {
                parts.keySet().removeIf(k -> !(k.equals("シュルカーボックス")
                    || k.equals("エンダーチェスト") || k.endsWith("(貴重品)")));
            }

            // 世代の確認と登録を、切替による消去と、同時に行わない
            synchronized (scanLock) {
                // 古い世代(ワールド切替・無効化の前に始まった)のスキャン結果は、登録しない
                if (gen != generation) return;

                if (valPositions.isEmpty()) {
                    valuables.remove(pos);
                } else {
                    valuables.put(pos, valPositions);
                }

                // ---- 設置済みLootDrop判定 ----
                if (cfg.existingEnabled()
                    && ldPositions.size() >= cfg.minLdValuables()
                    && barrels.size() >= cfg.minLdBarrels()) {

                    int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                    int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
                    for (BlockPos p : ldPositions) {
                        minX = Math.min(minX, p.getX());
                        minY = Math.min(minY, p.getY());
                        minZ = Math.min(minZ, p.getZ());
                        maxX = Math.max(maxX, p.getX());
                        maxY = Math.max(maxY, p.getY());
                        maxZ = Math.max(maxZ, p.getZ());
                    }

                    String r = (underwaterOnly ? "海中の" : "") + "貴重品ブロック x" + ldPositions.size()
                        + " / 樽 x" + barrels.size();
                    Cluster cluster = new Cluster(new ArrayList<>(ldPositions),
                        new BlockPos(minX, minY, minZ), new BlockPos(maxX, maxY, maxZ), r);

                    boolean isNew = existingLoot.put(pos, cluster) == null;
                    if (isNew && cfg.notifyEnabled()) {
                        final BlockPos first = ldPositions.get(0);
                        mc.execute(() -> {
                            ChatUtils.info("BaseHunter: LootDrop候補(設置済み) chunk (%d, %d) / (%d, %d, %d)",
                                pos.x, pos.z, first.getX(), first.getY(), first.getZ());
                            ChatUtils.info("BaseHunter:   理由: %s", r);
                        });
                    }
                } else {
                    existingLoot.remove(pos);
                }

                // ---- 拠点判定 ----
                int score = 0;
                for (int[] a : parts.values()) score += a[1];

                boolean flagged = score >= cfg.threshold() || (flagVal && valTotal > 0);

                if (flagged) {
                    String reason = describe(parts);
                    boolean isNew = found.put(pos, new Result(score, reason)) == null;
                    if (isNew && cfg.notifyEnabled()) {
                        final int s = score;
                        final BlockPos first = valPositions.isEmpty() ? null : valPositions.get(0);
                        mc.execute(() -> {
                            ChatUtils.info("BaseHunter: 候補 chunk (%d, %d) / block (%d, %d) / score %d",
                                pos.x, pos.z, pos.getStartX(), pos.getStartZ(), s);
                            ChatUtils.info("BaseHunter:   理由: %s", reason);
                            if (first != null) {
                                ChatUtils.info("BaseHunter:   貴重品の位置(例): (%d, %d, %d)",
                                    first.getX(), first.getY(), first.getZ());
                            }
                        });
                    }
                } else {
                    found.remove(pos);
                }
            }
        } catch (Exception e) {
            LOG.error("BaseChunkFinder: チャンクのスキャンに失敗しました", e);
        }
    }

    // 上下左右(同じチャンク内)に水があるか
    private boolean nearWater(WorldChunk chunk, BlockPos p) {
        int[][] d = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};
        ChunkPos cp = chunk.getPos();
        int bottom = chunk.getBottomY();
        int top = bottom + chunk.getHeight();

        for (int[] o : d) {
            int x = p.getX() + o[0];
            int y = p.getY() + o[1];
            int z = p.getZ() + o[2];
            if (x < cp.getStartX() || x > cp.getEndX() || z < cp.getStartZ() || z > cp.getEndZ()) continue;
            if (y < bottom || y >= top) continue;
            try {
                if (chunk.getBlockState(new BlockPos(x, y, z)).isOf(Blocks.WATER)) return true;
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private String describe(Map<String, int[]> parts) {
        List<Map.Entry<String, int[]>> list = new ArrayList<>(parts.entrySet());
        list.sort((a, b) -> Integer.compare(b.getValue()[1], a.getValue()[1]));

        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, int[]> e : list) {
            if (n >= 6) break;
            if (n > 0) sb.append(", ");
            sb.append(e.getKey()).append(" x").append(e.getValue()[0])
              .append("(+").append(e.getValue()[1]).append(")");
            n++;
        }
        if (list.size() > 6) sb.append(" ...");
        return sb.toString();
    }

    private String label(BlockEntity be) {
        if (be instanceof EnderChestBlockEntity) return "エンダーチェスト";
        if (be instanceof ShulkerBoxBlockEntity) return "シュルカーボックス";
        if (be instanceof BarrelBlockEntity) return "樽";
        if (be instanceof HopperBlockEntity) return "ホッパー";
        if (be instanceof DispenserBlockEntity) return "ディスペンサー/ドロッパー";
        if (be instanceof BrewingStandBlockEntity) return "醸造台";
        if (be instanceof ChestBlockEntity) return "チェスト";
        if (be instanceof AbstractFurnaceBlockEntity) return "かまど系";
        if (be instanceof BedBlockEntity) return "ベッド";
        if (be instanceof SignBlockEntity) return "看板";
        return "その他";
    }

    private int weight(BlockEntity be) {
        if (be instanceof EnderChestBlockEntity) return 5;
        if (be instanceof ShulkerBoxBlockEntity) return 4;
        if (be instanceof BarrelBlockEntity) return 3;
        if (be instanceof HopperBlockEntity) return 3;
        if (be instanceof DispenserBlockEntity) return 3;
        if (be instanceof BrewingStandBlockEntity) return 2;
        if (be instanceof ChestBlockEntity) return 2;
        if (be instanceof AbstractFurnaceBlockEntity) return 2;
        if (be instanceof BedBlockEntity) return 1;
        if (be instanceof SignBlockEntity) return 2;
        return 0;
    }

    // ---------------- LootDrop 出現の検知 ----------------

    @EventHandler
    private void onBlockUpdate(BlockUpdateEvent event) {
        // 水や溶岩が、流れ始めた場所は、生成されたばかりのチャンクの目安
        if (newChunkHighlight.get() && !event.newState.getFluidState().isEmpty()
            && !event.newState.getFluidState().isStill()) {
            newChunks.add(new ChunkPos(event.pos));
        }

        if (!lootEnabled.get() || mc.world == null || mc.player == null) return;

        Set<Block> lootSet = lootSet();
        Block newBlock = event.newState.getBlock();
        Block oldBlock = event.oldState.getBlock();

        if (!lootSet.contains(newBlock) || oldBlock == newBlock) return;

        BlockPos pos = event.pos.toImmutable();

        double limit = playerDistance.get();
        if (limit > 0) {
            for (PlayerEntity p : mc.world.getPlayers()) {
                if (p == mc.player) continue;
                if (p.squaredDistanceTo(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) < limit * limit) return;
            }
        }

        if (drops.containsKey(pos)) return;

        String reason = "近くに誰もいないのに " + newBlock.getName().getString() + " が出現した";
        drops.put(pos, new Drop(pos, System.currentTimeMillis(), reason, true));

        if (notify.get()) {
            ChatUtils.info("BaseHunter: LootDrop検知 (%d, %d, %d)", pos.getX(), pos.getY(), pos.getZ());
            ChatUtils.info("BaseHunter:   理由: %s", reason);
        }
    }

    @EventHandler
    private void onMessage(ReceiveMessageEvent event) {
        if (!lootEnabled.get() || mc.world == null || mc.player == null) return;

        String msg = event.getMessage().getString();
        if (msg.contains("BaseHunter")) return;

        String lower = msg.toLowerCase();
        String hit = null;
        for (String k : chatKeywords.get()) {
            if (!k.isBlank() && lower.contains(k.toLowerCase())) {
                hit = k;
                break;
            }
        }
        if (hit == null) return;

        BlockPos pos = parseCoords(msg);
        if (pos == null) return;

        if (drops.containsKey(pos)) return;

        String reason = "チャットに「" + hit + "」と座標があった";
        drops.put(pos, new Drop(pos, System.currentTimeMillis(), reason, false));

        if (notify.get()) {
            ChatUtils.info("BaseHunter: LootDrop検知 (%d, %d, %d)", pos.getX(), pos.getY(), pos.getZ());
            ChatUtils.info("BaseHunter:   理由: %s", reason);
        }
    }

    /**
     * メッセージ中の座標を取り出す。数字が隣り合って並んでいる、最後の組だけを座標とみなす。
     * 3つ(x y z)が見つかればそれを、無ければ2つ(x z)を使う。見つからなければ null。
     */
    private BlockPos parseCoords(String s) {
        Matcher m3 = COORD3.matcher(s);
        int[] last3 = null;
        while (m3.find()) {
            try {
                last3 = new int[]{
                    Integer.parseInt(m3.group(1)), Integer.parseInt(m3.group(2)), Integer.parseInt(m3.group(3))
                };
            } catch (NumberFormatException ignored) {
                // 桁数が大きすぎる数字は、座標として扱わない
            }
        }

        if (last3 != null) {
            // 有効なブロック座標の範囲(下限〜上限-1)に収める
            int bottom = mc.world.getBottomY();
            int top = bottom + mc.world.getHeight() - 1;
            int y = Math.max(bottom, Math.min(top, last3[1]));
            return new BlockPos(last3[0], y, last3[2]);
        }

        Matcher m2 = COORD2.matcher(s);
        int[] last2 = null;
        while (m2.find()) {
            try {
                last2 = new int[]{Integer.parseInt(m2.group(1)), Integer.parseInt(m2.group(2))};
            } catch (NumberFormatException ignored) {
                // 桁数が大きすぎる数字は、座標として扱わない
            }
        }

        if (last2 != null) {
            return new BlockPos(last2[0], mc.player.getBlockY(), last2[1]);
        }
        return null;
    }

    // ---------------- 描画 ----------------

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.world == null) return;

        double minY = mc.world.getBottomY();
        double maxY = mc.world.getBottomY() + mc.world.getHeight();
        int pcx = mc.player.getChunkPos().x;
        int pcz = mc.player.getChunkPos().z;
        int maxDist = renderDistance.get();

        // 拠点候補のチャンク
        for (Map.Entry<ChunkPos, Result> e : found.entrySet()) {
            ChunkPos p = e.getKey();
            if (Math.max(Math.abs(p.x - pcx), Math.abs(p.z - pcz)) > maxDist) continue;

            event.renderer.box(
                p.getStartX(), minY, p.getStartZ(),
                p.getEndX() + 1, maxY, p.getEndZ() + 1,
                sideColor.get(), lineColor.get(), shapeMode.get(), 0);

            if (tracers.get()) {
                event.renderer.line(
                    RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    p.getCenterX(), mc.player.getY(), p.getCenterZ(),
                    lineColor.get());
            }
        }

        // エンティティの候補チャンク
        for (ChunkPos p : entityFound.keySet()) {
            if (Math.max(Math.abs(p.x - pcx), Math.abs(p.z - pcz)) > maxDist) continue;

            event.renderer.box(
                p.getStartX(), minY, p.getStartZ(),
                p.getEndX() + 1, maxY, p.getEndZ() + 1,
                entitySide.get(), entityLine.get(), shapeMode.get(), 0);

            if (tracers.get()) {
                event.renderer.line(
                    RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    p.getCenterX(), mc.player.getY(), p.getCenterZ(),
                    entityLine.get());
            }
        }

        // 新しく生成されたと思われるチャンク
        if (newChunkHighlight.get()) {
            double y = mc.player.getY() - 1;
            for (ChunkPos p : newChunks) {
                if (Math.max(Math.abs(p.x - pcx), Math.abs(p.z - pcz)) > maxDist) continue;
                event.renderer.box(
                    p.getStartX(), y, p.getStartZ(),
                    p.getEndX() + 1, y + 0.05, p.getEndZ() + 1,
                    newChunkColor.get(), newChunkColor.get(), ShapeMode.Lines, 0);
            }
        }

        // 貴重品ブロック
        for (Map.Entry<ChunkPos, List<BlockPos>> e : valuables.entrySet()) {
            ChunkPos cp = e.getKey();
            if (Math.max(Math.abs(cp.x - pcx), Math.abs(cp.z - pcz)) > maxDist) continue;

            for (BlockPos p : e.getValue()) {
                event.renderer.box(
                    p.getX(), p.getY(), p.getZ(),
                    p.getX() + 1, p.getY() + 1, p.getZ() + 1,
                    valSide.get(), valLine.get(), ShapeMode.Both, 0);
            }
        }

        // 設置済みLootDrop(まとまり)
        for (Map.Entry<ChunkPos, Cluster> e : existingLoot.entrySet()) {
            ChunkPos cp = e.getKey();
            if (Math.max(Math.abs(cp.x - pcx), Math.abs(cp.z - pcz)) > maxDist) continue;

            Cluster c = e.getValue();
            BlockPos a = c.min();
            BlockPos b = c.max();

            event.renderer.box(
                a.getX() - 1, a.getY() - 1, a.getZ() - 1,
                b.getX() + 2, b.getY() + 2, b.getZ() + 2,
                existSide.get(), existLine.get(), ShapeMode.Both, 0);

            double cx = (a.getX() + b.getX()) / 2.0 + 0.5;
            double cz = (a.getZ() + b.getZ()) / 2.0 + 0.5;
            double cy = (a.getY() + b.getY()) / 2.0 + 0.5;

            event.renderer.box(
                cx - 0.1, minY, cz - 0.1,
                cx + 0.1, maxY, cz + 0.1,
                existSide.get(), existLine.get(), ShapeMode.Lines, 0);

            if (lootTracer.get()) {
                event.renderer.line(
                    RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    cx, cy, cz,
                    existLine.get());
            }
        }

        // LootDrop(出現)
        for (Drop d : drops.values()) {
            BlockPos p = d.pos();

            event.renderer.box(
                p.getX(), p.getY(), p.getZ(),
                p.getX() + 1, p.getY() + 1, p.getZ() + 1,
                lootSide.get(), lootLine.get(), ShapeMode.Both, 0);

            event.renderer.box(
                p.getX() + 0.4, minY, p.getZ() + 0.4,
                p.getX() + 0.6, maxY, p.getZ() + 0.6,
                lootSide.get(), lootLine.get(), ShapeMode.Lines, 0);

            if (lootTracer.get()) {
                event.renderer.line(
                    RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5,
                    lootLine.get());
            }
        }
    }

    @Override
    public String getInfoString() {
        return found.size() + "/" + existingLoot.size() + "/" + drops.size() + "/" + entityFound.size();
    }
}
