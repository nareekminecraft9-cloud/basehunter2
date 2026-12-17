package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.ChunkDataEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.network.MeteorExecutor;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class AmethystESP extends Module {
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

    public AmethystESP() {
        super(BaseHunterAddon.CATEGORY, "amethyst-esp",
            "芽生えのアメジストなどを検知し、周りの、人工ブロックから、拠点の可能性を判定する。");
    }

    @Override
    public void onDeactivate() {
        found.clear();
    }

    @EventHandler
    private void onChunkData(ChunkDataEvent event) {
        WorldChunk chunk = event.chunk();
        Set<Block> set = new HashSet<>(blocks.get());
        Set<Block> indicators = new HashSet<>(artificialIndicators.get());
        boolean checkLikelihood = checkBaseLikelihood.get();
        int radius = checkRadius.get();
        MeteorExecutor.execute(() -> scan(chunk, set, indicators, checkLikelihood, radius));
    }

    private void scan(WorldChunk chunk, Set<Block> set, Set<Block> indicators,
                       boolean checkLikelihood, int radius) {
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

            if (rawList.isEmpty()) {
                found.remove(pos);
                return;
            }

            List<Found> resultList = new ArrayList<>();
            for (BlockPos p : rawList) {
                int artCount = 0;
                boolean likely = false;

                if (checkLikelihood) {
                    artCount = countNearbyArtificial(chunk, p, indicators, radius);
                    likely = artCount >= 3; // 3個以上の、人工ブロックが、あれば、拠点の、可能性、ありと判定
                }
                resultList.add(new Found(p, likely, artCount));

                if (likely && notify.get()) {
                    ChatUtils.info("AmethystESP: 拠点の、可能性(人工ブロック:%d個) -> (%d, %d, %d)",
                        artCount, p.getX(), p.getY(), p.getZ());
                }
            }

            found.put(pos, resultList);
        } catch (Exception ignored) {
        }
    }

    // 指定した、アメジストブロックの、周りの、人工ブロックの、数を、数える
    private int countNearbyArtificial(WorldChunk chunk, BlockPos center, Set<Block> indicators, int radius) {
        int count = 0;
        int minY = chunk.getBottomY();
        int maxY = minY + chunk.getHeight();

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int y = center.getY() + dy;
                    if (y < minY || y >= maxY) continue;

                    BlockPos check = center.add(dx, dy, dz);

                    // 同じ、チャンク内かどうか、確認(チャンク外は、スキップして、処理を、軽くする)
                    if ((check.getX() >> 4) != (center.getX() >> 4)) continue;
                    if ((check.getZ() >> 4) != (center.getZ() >> 4)) continue;

                    try {
                        if (indicators.contains(chunk.getBlockState(check).getBlock())) {
                            count++;
                        }
                    } catch (Exception ignored) {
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
