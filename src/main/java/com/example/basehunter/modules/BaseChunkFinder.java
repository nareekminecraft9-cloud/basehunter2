package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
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
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.*;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class BaseChunkFinder extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgBlocks = settings.createGroup("Blocks");
    private final SettingGroup sgValuable = settings.createGroup("Valuables");
    private final SettingGroup sgLoot = settings.createGroup("LootDrop");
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

    // ---- LootDrop ----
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

    private record Result(int score, String reason) {}
    private record Drop(BlockPos pos, long time, String reason, boolean checkBlock) {}

    private static final Pattern INT = Pattern.compile("-?\\d+");

    private final Map<ChunkPos, Result> found = new ConcurrentHashMap<>();
    private final Map<ChunkPos, List<BlockPos>> valuables = new ConcurrentHashMap<>();
    private final Map<BlockPos, Drop> drops = new ConcurrentHashMap<>();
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
        found.clear();
        valuables.clear();
        drops.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world != lastWorld) {
            clearAll();
            lastWorld = mc.world;
        }
        if (mc.world == null) return;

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

        // 貴重品ブロックが無くなっていたら、表示から消す
        tickCounter++;
        if (tickCounter % 40 == 0) {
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
        }
    }

    private Set<Block> lootSet() {
        Set<Block> set = new HashSet<>(lootBlocks.get());
        if (valuableAsLoot.get()) set.addAll(valuableBlocks.get());
        return set;
    }

    // ---------------- 拠点チャンク・貴重品の検出 ----------------

    @EventHandler
    private void onChunkData(ChunkDataEvent event) {
        final WorldChunk chunk = event.chunk();
        final Set<Block> blockSet = new HashSet<>(artificialBlocks.get());
        final Set<Block> valSet = valuableEnabled.get() ? new HashSet<>(valuableBlocks.get()) : new HashSet<>();
        final int valPoints = valuableScore.get();
        final boolean flagVal = flagOnValuable.get();
        MeteorExecutor.execute(() -> scan(chunk, blockSet, valSet, valPoints, flagVal));
    }

    private void scan(WorldChunk chunk, Set<Block> blockSet, Set<Block> valSet, int valPoints, boolean flagVal) {
        try {
            ChunkPos pos = chunk.getPos();

            if (Math.max(Math.abs(pos.x), Math.abs(pos.z)) < ignoreRadius.get()) {
                found.remove(pos);
                valuables.remove(pos);
                return;
            }

            // 名前 -> {個数, 点数}
            Map<String, int[]> parts = new HashMap<>();

            for (BlockEntity be : new ArrayList<>(chunk.getBlockEntities().values())) {
                int w = weight(be);
                if (w <= 0) continue;
                int[] a = parts.computeIfAbsent(label(be), k -> new int[2]);
                a[0]++;
                a[1] += w;
            }

            List<BlockPos> valPositions = new ArrayList<>();
            int valTotal = 0;

            if (!blockSet.isEmpty() || !valSet.isEmpty()) {
                Map<Block, Integer> counts = new HashMap<>();
                Map<Block, Integer> valCounts = new HashMap<>();

                ChunkSection[] sections = chunk.getSectionArray();
                for (int i = 0; i < sections.length; i++) {
                    ChunkSection section = sections[i];
                    if (section == null || section.isEmpty()) continue;
                    if (!section.hasAny(state -> blockSet.contains(state.getBlock()) || valSet.contains(state.getBlock()))) continue;

                    int baseY = (chunk.getBottomSectionCoord() + i) << 4;

                    for (int x = 0; x < 16; x++) {
                        for (int y = 0; y < 16; y++) {
                            for (int z = 0; z < 16; z++) {
                                Block b = section.getBlockState(x, y, z).getBlock();
                                if (valSet.contains(b)) {
                                    valCounts.merge(b, 1, Integer::sum);
                                    if (valPositions.size() < 256) {
                                        valPositions.add(new BlockPos(pos.getStartX() + x, baseY + y, pos.getStartZ() + z));
                                    }
                                } else if (blockSet.contains(b)) {
                                    counts.merge(b, 1, Integer::sum);
                                }
                            }
                        }
                    }
                }

                for (Map.Entry<Block, Integer> e : counts.entrySet()) {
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

            if (valPositions.isEmpty()) {
                valuables.remove(pos);
            } else {
                valuables.put(pos, valPositions);
            }

            int score = 0;
            for (int[] a : parts.values()) score += a[1];

            boolean flagged = score >= threshold.get() || (flagVal && valTotal > 0);

            if (flagged) {
                String reason = describe(parts);
                boolean isNew = found.put(pos, new Result(score, reason)) == null;
                if (isNew && notify.get()) {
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
        } catch (Exception ignored) {
        }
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

    // ---------------- LootDrop 検知 ----------------

    @EventHandler
    private void onBlockUpdate(BlockUpdateEvent event) {
        if (!lootEnabled.get() || mc.world == null || mc.player == null) return;

        Set<Block> lootSet = lootSet();
        Block newBlock = event.newState.getBlock();
        Block oldBlock = event.oldState.getBlock();

        if (!lootSet.contains(newBlock) || oldBlock == newBlock) return;

        BlockPos pos = event.pos.toImmutable();

        // 近くに他のプレイヤーがいたら、プレイヤーが置いたものとして無視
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
        if (msg.contains("BaseHunter")) return; // 自分の通知は無視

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

    private BlockPos parseCoords(String s) {
        List<Integer> nums = new ArrayList<>();
        Matcher m = INT.matcher(s);
        while (m.find()) {
            try {
                nums.add(Integer.parseInt(m.group()));
            } catch (NumberFormatException ignored) {
            }
        }

        int n = nums.size();
        if (n >= 3) {
            int bottom = mc.world.getBottomY();
            int y = Math.max(bottom, Math.min(bottom + mc.world.getHeight(), nums.get(n - 2)));
            return new BlockPos(nums.get(n - 3), y, nums.get(n - 1));
        }
        if (n == 2) {
            return new BlockPos(nums.get(0), mc.player.getBlockY(), nums.get(1));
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

        // LootDrop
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
        return found.size() + "/" + drops.size();
    }
}
