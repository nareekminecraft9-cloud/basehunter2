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
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PillarBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class DeepslateOrientationESP extends Module {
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

    public DeepslateOrientationESP() {
        super(BaseHunterAddon.CATEGORY, "deepslate-orientation-esp",
            "深層岩系ブロックの向きが、不自然にそろっている場所を検知する(置き直しの痕跡)。");
    }

    @Override
    public void onDeactivate() {
        found.clear();
    }

    @EventHandler
    private void onChunkData(ChunkDataEvent event) {
        WorldChunk chunk = event.chunk();
        int threshold = clusterThreshold.get();
        MeteorExecutor.execute(() -> scan(chunk, threshold));
    }

    private void scan(WorldChunk chunk, int threshold) {
        try {
            ChunkPos pos = chunk.getPos();
            // 向きごとに、ブロックの座標を、集める
            Map<Direction.Axis, List<BlockPos>> byAxis = new EnumMap<>(Direction.Axis.class);
            ChunkSection[] sections = chunk.getSectionArray();

            for (int i = 0; i < sections.length; i++) {
                ChunkSection s = sections[i];
                if (s == null || s.isEmpty()) continue;

                int baseY = (chunk.getBottomSectionCoord() + i) << 4;
                for (int x = 0; x < 16; x++) {
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            BlockState state = s.getBlockState(x, y, z);
                            Block block = state.getBlock();

                            if (!isDeepslatePillar(block)) continue;
                            if (!state.contains(PillarBlock.AXIS)) continue;

                            Direction.Axis axis = state.get(PillarBlock.AXIS);
                            BlockPos worldPos = new BlockPos(pos.getStartX() + x, baseY + y, pos.getStartZ() + z);
                            byAxis.computeIfAbsent(axis, k -> new ArrayList<>()).add(worldPos);
                        }
                    }
                }
            }

            // 横向き(X軸、Z軸)に、まとまって並んでいるものを、怪しいと判定
            // (天然の、深層岩の、柱状ブロックは、通常、縦(Y軸)が、多い傾向があるため)
            List<BlockPos> suspicious = new ArrayList<>();
            for (var entry : byAxis.entrySet()) {
                if (entry.getKey() == Direction.Axis.Y) continue; // 縦向きは、天然でも、普通にある
                if (entry.getValue().size() >= threshold) {
                    suspicious.addAll(entry.getValue());
                }
            }

            if (suspicious.isEmpty()) {
                found.remove(pos);
                return;
            }

            found.put(pos, suspicious);

            if (notify.get()) {
                ChatUtils.info("DeepslateOrientationESP: 不自然な向きの、深層岩を検知(%d個) -> chunk(%d, %d)",
                    suspicious.size(), pos.x, pos.z);
            }
        } catch (Exception ignored) {
        }
    }

    // 深層岩系の、「向き(axis)」を持つ、ブロックかどうか
    private boolean isDeepslatePillar(Block block) {
        return block == Blocks.DEEPSLATE
            || block == Blocks.POLISHED_DEEPSLATE
            || block == Blocks.DEEPSLATE_BRICKS
            || block == Blocks.DEEPSLATE_TILES
            || block == Blocks.CHISELED_DEEPSLATE
            || block == Blocks.COBBLED_DEEPSLATE;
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
