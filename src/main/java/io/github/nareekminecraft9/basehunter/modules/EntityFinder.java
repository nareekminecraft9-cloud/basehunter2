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
import net.minecraft.entity.Entity;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 額縁・防具立てなど、人が置くエンティティを表示する(ESP)。 */
public class EntityFinder extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> itemFrames = sg.add(new BoolSetting.Builder()
        .name("item-frames").description("額縁(輝く額縁を含む)。").defaultValue(true).build());

    private final Setting<Boolean> armorStands = sg.add(new BoolSetting.Builder()
        .name("armor-stands").description("防具立て。").defaultValue(true).build());

    private final Setting<Boolean> paintings = sg.add(new BoolSetting.Builder()
        .name("paintings").description("絵画。").defaultValue(false).build());

    private final Setting<Boolean> remember = sg.add(new BoolSetting.Builder()
        .name("remember").description("離れて読み込まれなくなっても、表示を残す。").defaultValue(true).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Boolean> tracer = sg.add(new BoolSetting.Builder()
        .name("tracer").defaultValue(true).build());

    private final Setting<SettingColor> side = sg.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(0, 220, 255, 40)).build());

    private final Setting<SettingColor> line = sg.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(0, 220, 255, 255)).build());

    private final Map<UUID, Box> found = new HashMap<>();
    private final Set<ChunkPos> notified = new HashSet<>();
    private ClientWorld lastWorld = null;
    private int timer = 0;

    public EntityFinder() {
        super(BaseHunterAddon.CATEGORY, "entity-finder", "額縁や防具立てを表示する。");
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
        notified.clear();
        timer = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world != lastWorld) {
            clearAll();
            lastWorld = mc.world;
        }
        if (mc.world == null || mc.player == null) return;
        if (timer++ % 10 != 0) return;

        if (!remember.get()) found.clear();

        for (Entity e : mc.world.getEntities()) {
            String id = Registries.ENTITY_TYPE.getId(e.getType()).getPath();
            boolean wanted = (itemFrames.get() && id.endsWith("item_frame"))
                || (armorStands.get() && id.equals("armor_stand"))
                || (paintings.get() && id.equals("painting"));
            if (!wanted || found.size() >= 4096) continue;

            found.put(e.getUuid(), e.getBoundingBox());

            // 通知は、チャンクごとに1回だけ
            if (notify.get() && notified.add(e.getChunkPos())) {
                ChatUtils.info("EntityFinder: %s -> (%d, %d, %d)", e.getType().getName().getString(),
                    e.getBlockX(), e.getBlockY(), e.getBlockZ());
            }
        }
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        for (Box b : found.values()) {
            event.renderer.box(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ,
                side.get(), line.get(), ShapeMode.Both, 0);
            if (tracer.get()) {
                event.renderer.line(RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    (b.minX + b.maxX) / 2, (b.minY + b.maxY) / 2, (b.minZ + b.maxZ) / 2, line.get());
            }
        }
    }

    @Override
    public String getInfoString() {
        return String.valueOf(found.size());
    }
}
