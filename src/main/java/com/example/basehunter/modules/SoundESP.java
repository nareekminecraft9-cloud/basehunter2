package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.s2c.play.PlaySoundFromEntityS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.util.math.Vec3d;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class SoundESP extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgBase = settings.createGroup("BaseSounds");
    private final SettingGroup sgVillager = settings.createGroup("VillagerSounds");
    private final SettingGroup sgMemory = settings.createGroup("Memory");

    private final Setting<Integer> minDistance = sgGeneral.add(new IntSetting.Builder()
        .name("min-distance")
        .defaultValue(4).min(0).sliderMax(50).build());

    private final Setting<Integer> timeoutSeconds = sgGeneral.add(new IntSetting.Builder()
        .name("timeout-seconds")
        .description("記憶モードがOFFのとき、この秒数で、表示が、消える。")
        .defaultValue(20).min(1).sliderMax(300).build());

    private final Setting<Boolean> chat = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<List<String>> customKeywords = sgGeneral.add(new StringListSetting.Builder()
        .name("custom-keywords").defaultValue(new ArrayList<>()).build());

    private final Setting<Boolean> baseEnabled = sgBase.add(new BoolSetting.Builder()
        .name("base-sounds-enabled").defaultValue(true).build());

    private final Setting<List<String>> baseKeywords = sgBase.add(new StringListSetting.Builder()
        .name("base-keywords")
        .defaultValue(List.of(
            "block.chest", "block.ender_chest", "block.shulker_box", "block.barrel",
            "block.wooden_door", "block.iron_door", "block.wooden_trapdoor", "block.iron_trapdoor",
            "block.lever", "block.wooden_button", "block.stone_button", "block.anvil",
            "block.brewing_stand", "block.smithing_table", "block.glass.place",
            "block.grindstone", "block.bell", "block.note_block",
            "item.bottle.fill", "item.book.page_turn", "entity.item.pickup",
            "entity.experience_orb.pickup", "block.piston.extend", "block.piston.contract",
            "block.beacon.activate", "block.beacon.deactivate", "block.respawn_anchor.charge"
        )).build());

    private final Setting<SettingColor> baseSide = sgBase.add(new ColorSetting.Builder()
        .name("base-side-color").defaultValue(new SettingColor(255, 215, 0, 50)).build());
    private final Setting<SettingColor> baseLine = sgBase.add(new ColorSetting.Builder()
        .name("base-line-color").defaultValue(new SettingColor(255, 215, 0, 255)).build());

    private final Setting<Boolean> villagerEnabled = sgVillager.add(new BoolSetting.Builder()
        .name("villager-sounds-enabled").defaultValue(true).build());

    private final Setting<List<String>> villagerKeywords = sgVillager.add(new StringListSetting.Builder()
        .name("villager-keywords")
        .defaultValue(List.of(
            "entity.villager.ambient", "entity.villager.trade", "entity.villager.yes",
            "entity.villager.no", "entity.villager.hurt", "entity.villager.death",
            "entity.villager.celebrate", "entity.villager.work_",
            "entity.zombie_villager.ambient", "entity.zombie_villager.converted",
            "entity.wandering_trader.ambient", "entity.wandering_trader.trade"
        )).build());

    private final Setting<SettingColor> villagerSide = sgVillager.add(new ColorSetting.Builder()
        .name("villager-side-color").defaultValue(new SettingColor(0, 255, 100, 50)).build());
    private final Setting<SettingColor> villagerLine = sgVillager.add(new ColorSetting.Builder()
        .name("villager-line-color").defaultValue(new SettingColor(0, 255, 100, 255)).build());

    // ---- Memory(記憶モード) ----
    private final Setting<Boolean> memoryMode = sgMemory.add(new BoolSetting.Builder()
        .name("memory-mode")
        .description("一度、聞いた、音の、場所を、消さずに、ずっと、覚えておく。")
        .defaultValue(true).build());

    private final Setting<Integer> mergeDistance = sgMemory.add(new IntSetting.Builder()
        .name("merge-distance")
        .description("この距離以内の、記録は、1つに、まとめる(件数が、増えすぎないように)。")
        .defaultValue(3).min(1).sliderMax(16).build());

    private enum Kind { BASE, VILLAGER, CUSTOM }

    // 一時的な、表示用(記憶モード、OFFのとき)
    private record Mark(double x, double y, double z, long time, String id, Kind kind) {}
    private final List<Mark> marks = new CopyOnWriteArrayList<>();

    // 記憶用(記憶モード、ON時):場所ごとに、聞いた回数を、記録
    private record MemoryPoint(double x, double y, double z, Kind kind, int count) {}
    private final Map<String, MemoryPoint> memory = new ConcurrentHashMap<>();

    public SoundESP() {
        super(BaseHunterAddon.CATEGORY, "sound-esp",
            "チェストや村人などの音を検知し、記憶モードで、場所を、蓄積する。");
    }

    @Override
    public void onDeactivate() {
        marks.clear();
        // memoryは、OFFにしても、消さない(次に、ONにしたとき、続きから)
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        long now = System.currentTimeMillis();
        long timeout = timeoutSeconds.get() * 1000L;
        marks.removeIf(m -> now - m.time() > timeout);
    }

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        if (mc.player == null || mc.world == null) return;

        String id;
        double x, y, z;

        if (event.packet instanceof PlaySoundS2CPacket p) {
            id = p.getSound().getIdAsString();
            x = p.getX(); y = p.getY(); z = p.getZ();
        } else if (event.packet instanceof PlaySoundFromEntityS2CPacket p) {
            Entity e = mc.world.getEntityById(p.getEntityId());
            if (e == null) return;
            id = p.getSound().getIdAsString();
            x = e.getX(); y = e.getY(); z = e.getZ();
        } else {
            return;
        }

        String lower = id.toLowerCase();
        Kind kind = null;

        if (baseEnabled.get()) {
            for (String k : baseKeywords.get()) {
                if (!k.isBlank() && lower.contains(k.toLowerCase())) { kind = Kind.BASE; break; }
            }
        }
        if (kind == null && villagerEnabled.get()) {
            for (String k : villagerKeywords.get()) {
                if (!k.isBlank() && lower.contains(k.toLowerCase())) { kind = Kind.VILLAGER; break; }
            }
        }
        if (kind == null) {
            for (String k : customKeywords.get()) {
                if (!k.isBlank() && lower.contains(k.toLowerCase())) { kind = Kind.CUSTOM; break; }
            }
        }
        if (kind == null) return;

        double dist = mc.player.getPos().distanceTo(new Vec3d(x, y, z));
        if (dist < minDistance.get()) return;

        if (memoryMode.get()) {
            recordMemory(x, y, z, kind);
        } else {
            marks.add(new Mark(x, y, z, System.currentTimeMillis(), id, kind));
        }

        if (chat.get()) {
            ChatUtils.info("SoundESP: [%s] 音を検知 (%.0f, %.0f, %.0f)", kind, x, y, z);
        }
    }

    // 近くの、既存の記録に、まとめるか、新しく、記録する
    private void recordMemory(double x, double y, double z, Kind kind) {
        int gridX = (int) (x / mergeDistance.get());
        int gridZ = (int) (z / mergeDistance.get());
        String key = gridX + "_" + gridZ + "_" + kind;

        memory.compute(key, (k, old) -> {
            if (old == null) return new MemoryPoint(x, y, z, kind, 1);
            return new MemoryPoint(old.x(), old.y(), old.z(), kind, old.count() + 1);
        });
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        for (Mark m : marks) {
            SettingColor side = m.kind() == Kind.VILLAGER ? villagerSide.get() : baseSide.get();
            SettingColor line = m.kind() == Kind.VILLAGER ? villagerLine.get() : baseLine.get();
            event.renderer.box(m.x() - 0.3, m.y() - 0.3, m.z() - 0.3,
                m.x() + 0.3, m.y() + 1.3, m.z() + 0.3, side, line, ShapeMode.Both, 0);
        }

        if (memoryMode.get()) {
            for (MemoryPoint p : memory.values()) {
                SettingColor side = p.kind() == Kind.VILLAGER ? villagerSide.get() : baseSide.get();
                SettingColor line = p.kind() == Kind.VILLAGER ? villagerLine.get() : baseLine.get();
                // 回数が多いほど、大きく、表示する
                double size = Math.min(1.5, 0.3 + p.count() * 0.1);
                event.renderer.box(p.x() - size, p.y() - size, p.z() - size,
                    p.x() + size, p.y() + size, p.z() + size, side, line, ShapeMode.Both, 0);
            }
        }
    }

    // 外部(PlayerTraffic)から、記憶データを、読み取れるようにする
    public Map<String, MemoryPoint> getMemory() {
        return memory;
    }

    public record PublicPoint(double x, double y, double z, int count) {}

    public List<PublicPoint> getPointsNear(double x, double z, double radius) {
        List<PublicPoint> result = new ArrayList<>();
        for (MemoryPoint p : memory.values()) {
            double dx = p.x() - x, dz = p.z() - z;
            if (Math.sqrt(dx * dx + dz * dz) <= radius) {
                result.add(new PublicPoint(p.x(), p.y(), p.z(), p.count()));
            }
        }
        return result;
    }

    @Override
    public String getInfoString() {
        return memoryMode.get() ? ("記憶:" + memory.size()) : ("一時:" + marks.size());
    }
}
