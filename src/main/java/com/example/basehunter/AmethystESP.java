package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.ChunkDataEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.network.MeteorExecutor;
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
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<List<Block>> blocks = sg.add(new BlockListSetting.Builder()
        .name("blocks")
        .description("検知するブロック。初期値は、芽生えのアメジストと、紫水晶の房。")
        .defaultValue(Blocks.BUDDING_AMETHYST, Blocks.AMETHYST_CLUSTER)
        .build());

    private final Setting<Integer> renderDistance = sg.add(new IntSetting.Builder()
        .name("render-distance")
        .defaultValue(32).min(1).sliderMax(256).build());

    private final Setting<SettingColor> side = sg.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(150, 50, 255, 50)).build());

    private final Setting<SettingColor> line = sg.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(150, 50, 255, 255)).build());

    private final Map<ChunkPos, List<BlockPos>> found = new ConcurrentHashMap<>();

    public AmethystESP() {
        super(BaseHunterAddon.CATEGORY, "amethyst-esp", "芽生えのアメジストなどを検知する。");
    }

    @Override
    public void onDeactivate() {
        found.clear();
    }

    @EventHandler
    private void onChunkData(ChunkDataEvent event) {
        WorldChunk chunk = event.chunk();
        Set<Block> set = new HashSet<>(blocks.get());
        MeteorExecutor.execute(() -> scan(chunk, set));
    }

    private void scan(WorldChunk chunk, Set<Block> set) {
        try {
            ChunkPos pos = chunk.getPos();
            List<BlockPos> list = new ArrayList<>();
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
                                list.add(new BlockPos(pos.getStartX() + x, baseY + y, pos.getStartZ() + z));
            }

            if (list.isEmpty()) found.remove(pos);
            else found.put(pos, list);
        } catch (Exception ignored) {
        }
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.player == null) return;
        int pcx = mc.player.getChunkPos().x, pcz = mc.player.getChunkPos().z;

        for (Map.Entry<ChunkPos, List<BlockPos>> e : found.entrySet()) {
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
