package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.LightType;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * 地下で、「光源が見当たらないのに明るい」場所を探す。
 * ブロックを隠すサーバーでも、明るさの情報が本物なら、隠れた松明などが分かる可能性がある。
 */
public class HiddenLightFinder extends Module {
    /** 1tickに使う時間の上限(ナノ秒)。 */
    private static final long BUDGET_NANOS = 3_000_000L;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Integer> maxY = sg.add(new IntSetting.Builder()
        .name("max-y").description("この高さより下を調べる。")
        .defaultValue(40).min(-59).sliderMin(-59).sliderMax(100).build());

    private final Setting<Integer> minLight = sg.add(new IntSetting.Builder()
        .name("min-light").description("この明るさ以上を、光があるとみなす。")
        .defaultValue(8).min(1).max(15).sliderMax(15).build());

    private final Setting<Integer> radius = sg.add(new IntSetting.Builder()
        .name("radius").description("調べる範囲(チャンク)。")
        .defaultValue(4).min(1).sliderMax(10).build());

    private final Setting<Integer> interval = sg.add(new IntSetting.Builder()
        .name("interval-seconds").defaultValue(5).min(1).sliderMax(60).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Boolean> tracer = sg.add(new BoolSetting.Builder()
        .name("tracer").defaultValue(true).build());

    private final Setting<SettingColor> side = sg.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(255, 255, 0, 40)).build());

    private final Setting<SettingColor> line = sg.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(255, 255, 0, 255)).build());

    private final Map<ChunkPos, BlockPos> found = new HashMap<>();
    private final ArrayDeque<ChunkPos> queue = new ArrayDeque<>();
    private ClientWorld lastWorld = null;
    private int timer = 0;

    public HiddenLightFinder() {
        super(BaseHunterAddon.CATEGORY, "hidden-light-finder", "光源が見えないのに明るい地下を探す。");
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
        lastWorld = null;
    }

    private void clearAll() {
        found.clear();
        queue.clear();
        timer = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world != lastWorld) {
            clearAll();
            lastWorld = mc.world;
        }
        if (mc.world == null || mc.player == null) return;

        if (timer++ % (interval.get() * 20) == 0 && queue.isEmpty()) {
            ChunkPos center = mc.player.getChunkPos();
            int r = radius.get();
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    queue.add(new ChunkPos(center.x + dx, center.z + dz));
                }
            }
        }

        long deadline = System.nanoTime() + BUDGET_NANOS;
        while (!queue.isEmpty() && System.nanoTime() < deadline) {
            scan(queue.poll());
        }
    }

    private boolean loaded(int x, int z) {
        return mc.world.getChunkManager().isChunkLoaded(x, z);
    }

    private void scan(ChunkPos cp) {
        if (found.containsKey(cp) || !loaded(cp.x, cp.z)) return;

        // 隣のチャンクの光源も確認するので、周りが読み込まれている必要がある
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!loaded(cp.x + dx, cp.z + dz)) return;
            }
        }

        WorldChunk chunk = mc.world.getChunk(cp.x, cp.z);
        ChunkSection[] sections = chunk.getSectionArray();
        BlockPos.Mutable cursor = new BlockPos.Mutable();

        for (int i = 0; i < sections.length; i++) {
            int baseY = (chunk.getBottomSectionCoord() + i) << 4;
            if (baseY > maxY.get()) break;
            if (hasLightSourceNearby(cp, i)) continue;

            int count = 0;
            BlockPos first = null;
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        cursor.set(cp.getStartX() + x, baseY + y, cp.getStartZ() + z);
                        if (cursor.getY() > maxY.get()) continue;
                        if (mc.world.getLightLevel(LightType.BLOCK, cursor) >= minLight.get()) {
                            count++;
                            if (first == null) first = cursor.toImmutable();
                        }
                    }
                }
            }

            if (count >= 4) {
                found.put(cp, first);
                if (notify.get()) {
                    ChatUtils.info("HiddenLightFinder: 光源の見えない明かり -> (%d, %d, %d)",
                        first.getX(), first.getY(), first.getZ());
                }
                return;
            }
        }
    }

    /** このセクションの周り(3x3チャンク、上下1つ)に、光を出すブロックが見えているか。 */
    private boolean hasLightSourceNearby(ChunkPos cp, int sectionIndex) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                ChunkSection[] sections = mc.world.getChunk(cp.x + dx, cp.z + dz).getSectionArray();
                for (int j = sectionIndex - 1; j <= sectionIndex + 1; j++) {
                    if (j < 0 || j >= sections.length) continue;
                    if (sections[j].hasAny(state -> state.getLuminance() > 0)) return true;
                }
            }
        }
        return false;
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        for (BlockPos p : found.values()) {
            event.renderer.box(p.getX() - 2, p.getY() - 2, p.getZ() - 2, p.getX() + 3, p.getY() + 3, p.getZ() + 3,
                side.get(), line.get(), ShapeMode.Both, 0);
            if (tracer.get()) {
                event.renderer.line(RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, line.get());
            }
        }
    }

    @Override
    public String getInfoString() {
        return String.valueOf(found.size());
    }
}
