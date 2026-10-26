package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.ChunkDataEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.network.MeteorExecutor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.*;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class BaseChunkFinder extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgBlocks = settings.createGroup("Blocks");
    private final SettingGroup sgRender = settings.createGroup("Render");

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
        .description("候補を見つけたらチャットに座標を表示する。")
        .defaultValue(true).build());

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

    private final Map<ChunkPos, Integer> found = new ConcurrentHashMap<>();
    private ClientWorld lastWorld;

    public BaseChunkFinder() {
        super(BaseHunterAddon.CATEGORY, "base-chunk-finder",
            "拠点がありそうなチャンクを検出してハイライトする。");
    }

    @Override
    public void onActivate() {
        found.clear();
        lastWorld = mc.world;
    }

    @Override
    public void onDeactivate() {
        found.clear();
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        found.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world != lastWorld) {
            found.clear();
            lastWorld = mc.world;
        }
    }

    @EventHandler
    private void onChunkData(ChunkDataEvent event) {
               final WorldChunk chunk = event.chunk();
        final Set<Block> blockSet = new HashSet<>(artificialBlocks.get());
        MeteorExecutor.execute(() -> scan(chunk, blockSet));
    }

    private void scan(WorldChunk chunk, Set<Block> blockSet) {
        try {
            ChunkPos pos = chunk.getPos();

            if (Math.max(Math.abs(pos.x), Math.abs(pos.z)) < ignoreRadius.get()) {
                found.remove(pos);
                return;
            }

            int score = 0;

            for (BlockEntity be : new ArrayList<>(chunk.getBlockEntities().values())) {
                score += weight(be);
            }

            if (!blockSet.isEmpty()) {
                for (ChunkSection section : chunk.getSectionArray()) {
                    if (section == null || section.isEmpty()) continue;
                    if (!section.hasAny(state -> blockSet.contains(state.getBlock()))) continue;

                    for (int x = 0; x < 16; x++) {
                        for (int y = 0; y < 16; y++) {
                            for (int z = 0; z < 16; z++) {
                                if (blockSet.contains(section.getBlockState(x, y, z).getBlock())) score++;
                            }
                        }
                    }
                }
            }

            if (score >= threshold.get()) {
                boolean isNew = found.put(pos, score) == null;
                if (isNew && notify.get()) {
                    final int s = score;
                    mc.execute(() -> ChatUtils.info("BaseHunter: 候補 chunk (%d, %d) / block (%d, %d) / score %d",
                        pos.x, pos.z, pos.getStartX(), pos.getStartZ(), s));
                }
            } else {
                found.remove(pos);
            }
        } catch (Exception ignored) {
        }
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

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.world == null) return;

        double minY = mc.world.getBottomY();
        double maxY = mc.world.getBottomY() + mc.world.getHeight();
        int pcx = mc.player.getChunkPos().x;
        int pcz = mc.player.getChunkPos().z;
        int maxDist = renderDistance.get();

        for (Map.Entry<ChunkPos, Integer> e : found.entrySet()) {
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
    }

    @Override
    public String getInfoString() {
        return String.valueOf(found.size());
    }
}
