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
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

import java.util.HashMap;
import java.util.Map;

/** 読み込まれた範囲の、スポナー(試練のスポナーを含む)を探して表示する。 */
public class SpawnerFinder extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> trial = sg.add(new BoolSetting.Builder()
        .name("include-trial-spawners").description("試練の間のスポナーも表示する。")
        .defaultValue(false).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Boolean> tracer = sg.add(new BoolSetting.Builder()
        .name("tracer").defaultValue(true).build());

    private final Setting<SettingColor> side = sg.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(255, 0, 255, 50)).build());

    private final Setting<SettingColor> line = sg.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(255, 0, 255, 255)).build());

    /** 見つけた場所。ワールドが変わるまで覚えておく。 */
    private final Map<BlockPos, Boolean> found = new HashMap<>();
    private ClientWorld lastWorld = null;
    private int timer = 0;

    public SpawnerFinder() {
        super(BaseHunterAddon.CATEGORY, "spawner-finder", "読み込まれた範囲のスポナーを探す。");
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
        timer = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world != lastWorld) {
            clearAll();
            lastWorld = mc.world;
        }
        if (mc.world == null || mc.player == null) return;

        // 1秒に1回。後から送られてきたブロックにも対応する
        if (timer++ % 20 != 0) return;

        ChunkPos center = mc.player.getChunkPos();
        int r = mc.options.getViewDistance().getValue() + 1;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int x = center.x + dx;
                int z = center.z + dz;
                if (!mc.world.getChunkManager().isChunkLoaded(x, z)) continue;

                for (var entry : mc.world.getChunk(x, z).getBlockEntities().entrySet()) {
                    BlockState state = entry.getValue().getCachedState();
                    boolean normal = state.isOf(Blocks.SPAWNER);
                    boolean trialOne = trial.get() && state.isOf(Blocks.TRIAL_SPAWNER);
                    if (!normal && !trialOne) continue;

                    BlockPos pos = entry.getKey().toImmutable();
                    if (found.put(pos, trialOne) == null && notify.get()) {
                        ChatUtils.info("SpawnerFinder: %s -> (%d, %d, %d)",
                            trialOne ? "試練のスポナー" : "スポナー", pos.getX(), pos.getY(), pos.getZ());
                    }
                }
            }
        }
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        for (BlockPos p : found.keySet()) {
            event.renderer.box(p.getX(), p.getY(), p.getZ(), p.getX() + 1, p.getY() + 1, p.getZ() + 1,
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
