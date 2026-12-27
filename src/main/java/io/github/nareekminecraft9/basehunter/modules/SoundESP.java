package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.s2c.play.PlaySoundFromEntityS2CPacket;
import net.minecraft.network.packet.s2c.play.WorldEventS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

public class SoundESP extends Module {
    /** 受信した音を、一時的に溜めておく、キューの上限。 */
    private static final int MAX_QUEUE = 512;

    /** 1tickに処理する、音の最大件数。 */
    private static final int MAX_PROCESS_PER_TICK = 64;

    /** memory に記録する地点の上限。これを超えたら、新しい地点は、記録しない。 */
    private static final int MAX_MEMORY = 2000;

    /** この距離(ブロック)より遠い点は、描画しない。 */
    private static final double RENDER_DISTANCE = 256.0;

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

    private final Setting<Boolean> redstoneEnabled = sgBase.add(new BoolSetting.Builder()
        .name("redstone-sounds-enabled")
        .description("レバー・ディスペンサー・ピストンなどの音も、拠点の音として扱う。")
        .defaultValue(true).build());

    private final Setting<Boolean> longRangeEnabled = sgBase.add(new BoolSetting.Builder()
        .name("long-range-sounds-enabled")
        .description("音ブロック・鐘・ヤギの角笛・花火など、遠くまで届く音も検知する。")
        .defaultValue(true).build());

    private final Setting<List<String>> longRangeKeywords = sgBase.add(new StringListSetting.Builder()
        .name("long-range-keywords")
        .defaultValue(List.of(
            "block.note_block", "block.bell.use", "item.goat_horn", "block.beacon",
            "entity.firework_rocket", "item.trident.thunder"))
        .build());

    private final Setting<List<String>> redstoneKeywords = sgBase.add(new StringListSetting.Builder()
        .name("redstone-keywords")
        .defaultValue(List.of(
            "block.lever.click", "block.dispenser.dispense", "block.dispenser.launch",
            "block.dispenser.fail", "block.piston.extend", "block.piston.contract"))
        .build());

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

    private final Setting<Boolean> memoryMode = sgMemory.add(new BoolSetting.Builder()
        .name("memory-mode")
        .description("一度、聞いた、音の、場所を、消さずに、ずっと、覚えておく。")
        .defaultValue(true).build());

    private final Setting<Integer> mergeDistance = sgMemory.add(new IntSetting.Builder()
        .name("merge-distance")
        .description("この距離以内の、記録は、1つに、まとめる。")
        .defaultValue(3).min(1).sliderMax(16).build());

    private enum Kind { BASE, VILLAGER, CUSTOM }

    private record Mark(double x, double y, double z, long time, String id, Kind kind) {}
    private final List<Mark> marks = new CopyOnWriteArrayList<>();

    private record MemoryPoint(double x, double y, double z, Kind kind, int count) {}
    private final Map<String, MemoryPoint> memory = new ConcurrentHashMap<>();

    /**
     * 受信スレッドで受け取った音。座標の解決(entityId が 0 以上のとき)と判定は、メインスレッドで行う。
     * entityId が -1 なら、x/y/z が、そのまま、音の位置。
     */
    private record PendingSound(double x, double y, double z, int entityId, String id) {}
    private final ConcurrentLinkedQueue<PendingSound> pending = new ConcurrentLinkedQueue<>();
    private final AtomicInteger pendingSize = new AtomicInteger();

    private ClientWorld lastWorld = null;

    public SoundESP() {
        super(BaseHunterAddon.CATEGORY, "sound-esp",
            "チェストや村人などの音を検知し、記憶モードで、場所を、蓄積する。");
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
        marks.clear();
        memory.clear();
        pending.clear();
        pendingSize.set(0);
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        // ワールドやサーバーが変わったら、記録を捨てる(別の世界の座標が混ざらないように)
        if (mc.world != lastWorld) {
            clearAll();
            lastWorld = mc.world;
        }
        if (mc.player == null || mc.world == null) return;

        long now = System.currentTimeMillis();
        long timeout = timeoutSeconds.get() * 1000L;
        marks.removeIf(m -> now - m.time() > timeout);

        if (pending.isEmpty()) {
            // 消去と受信が重なって、件数がずれていても、ここで0に戻る
            pendingSize.set(0);
            return;
        }

        // キーワードは、小文字化を、1tickに1回だけ行う
        List<String> baseLower = baseEnabled.get() ? lowerAll(baseKeywords.get()) : List.of();
        List<String> villagerLower = villagerEnabled.get() ? lowerAll(villagerKeywords.get()) : List.of();
        List<String> customLower = lowerAll(customKeywords.get());
        if (longRangeEnabled.get()) {
            List<String> merged = new ArrayList<>(baseLower);
            merged.addAll(lowerAll(longRangeKeywords.get()));
            baseLower = merged;
        }
        if (redstoneEnabled.get()) {
            List<String> merged = new ArrayList<>(baseLower);
            merged.addAll(lowerAll(redstoneKeywords.get()));
            baseLower = merged;
        }

        for (int i = 0; i < MAX_PROCESS_PER_TICK; i++) {
            PendingSound sound = pending.poll();
            if (sound == null) break;
            pendingSize.decrementAndGet();
            process(sound, baseLower, villagerLower, customLower);
        }
    }

    /** 受信スレッドで呼ばれる。ゲームの状態には、一切、触らず、キューに積むだけ。 */
    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        PendingSound sound;

        if (event.packet instanceof PlaySoundS2CPacket p) {
            sound = new PendingSound(p.getX(), p.getY(), p.getZ(), -1, p.getSound().getIdAsString());
        } else if (event.packet instanceof PlaySoundFromEntityS2CPacket p) {
            sound = new PendingSound(0, 0, 0, p.getEntityId(), p.getSound().getIdAsString());
        } else if (event.packet instanceof WorldEventS2CPacket p && dispenserSoundId(p.getEventId()) != null) {
            // ディスペンサー・ドロッパーの音は、ワールドイベントとして届く
            BlockPos pos = p.getPos();
            sound = new PendingSound(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, -1,
                dispenserSoundId(p.getEventId()));
        } else {
            return;
        }

        if (pendingSize.get() >= MAX_QUEUE) return;
        pending.add(sound);
        pendingSize.incrementAndGet();
    }

    private void process(PendingSound sound, List<String> baseLower,
                         List<String> villagerLower, List<String> customLower) {
        double x = sound.x(), y = sound.y(), z = sound.z();

        if (sound.entityId() >= 0) {
            Entity e = mc.world.getEntityById(sound.entityId());
            if (e == null) return;
            x = e.getX(); y = e.getY(); z = e.getZ();
        }

        String lower = sound.id().toLowerCase();
        Kind kind = null;

        if (matches(lower, baseLower)) kind = Kind.BASE;
        else if (matches(lower, villagerLower)) kind = Kind.VILLAGER;
        else if (matches(lower, customLower)) kind = Kind.CUSTOM;
        if (kind == null) return;

        double dist = mc.player.getEyePos().distanceTo(new Vec3d(x, y, z));
        if (dist < minDistance.get()) return;

        // 新しい地点のときだけ、通知する(同じ場所の音で、チャットを埋めない)
        boolean isNew;
        if (memoryMode.get()) {
            isNew = recordMemory(x, y, z, kind);
        } else {
            isNew = !hasNearbyMark(x, y, z, kind);
            marks.add(new Mark(x, y, z, System.currentTimeMillis(), sound.id(), kind));
        }

        if (isNew && chat.get()) {
            ChatUtils.info("SoundESP: [%s] 音を検知 (%.0f, %.0f, %.0f)", kind, x, y, z);
        }
    }

    /** ワールドイベントの番号を、音の名前にする。対象外なら null。 */
    private static String dispenserSoundId(int eventId) {
        return switch (eventId) {
            case 1000 -> "minecraft:block.dispenser.dispense";
            case 1001 -> "minecraft:block.dispenser.fail";
            case 1002 -> "minecraft:block.dispenser.launch";
            default -> null;
        };
    }

    private static List<String> lowerAll(List<String> keywords) {
        List<String> result = new ArrayList<>(keywords.size());
        for (String k : keywords) {
            if (!k.isBlank()) result.add(k.toLowerCase());
        }
        return result;
    }

    private static boolean matches(String lowerId, List<String> lowerKeywords) {
        for (String k : lowerKeywords) {
            if (lowerId.contains(k)) return true;
        }
        return false;
    }

    /** 同じ種類の一時マークが、merge-distance 以内に、すでにあるか。 */
    private boolean hasNearbyMark(double x, double y, double z, Kind kind) {
        double limitSq = (double) mergeDistance.get() * mergeDistance.get();
        for (Mark m : marks) {
            if (m.kind() != kind) continue;
            double dx = m.x() - x, dy = m.y() - y, dz = m.z() - z;
            if (dx * dx + dy * dy + dz * dz <= limitSq) return true;
        }
        return false;
    }

    /** 新しい地点なら true。 */
    private boolean recordMemory(double x, double y, double z, Kind kind) {
        // 負の座標でも、セルの幅が、ずれないよう、floor で丸める
        int gridX = (int) Math.floor(x / mergeDistance.get());
        int gridZ = (int) Math.floor(z / mergeDistance.get());
        String key = gridX + "_" + gridZ + "_" + kind;

        boolean isNew = !memory.containsKey(key);
        if (isNew && memory.size() >= MAX_MEMORY) return false;
        memory.compute(key, (k, old) -> {
            if (old == null) return new MemoryPoint(x, y, z, kind, 1);
            return new MemoryPoint(old.x(), old.y(), old.z(), kind, old.count() + 1);
        });
        return isNew;
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.player == null) return;
        double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
        double limitSq = RENDER_DISTANCE * RENDER_DISTANCE;

        for (Mark m : marks) {
            if (distSq(m.x(), m.y(), m.z(), px, py, pz) > limitSq) continue;
            SettingColor side = m.kind() == Kind.VILLAGER ? villagerSide.get() : baseSide.get();
            SettingColor line = m.kind() == Kind.VILLAGER ? villagerLine.get() : baseLine.get();
            event.renderer.box(m.x() - 0.3, m.y() - 0.3, m.z() - 0.3,
                m.x() + 0.3, m.y() + 1.3, m.z() + 0.3, side, line, ShapeMode.Both, 0);
        }

        if (memoryMode.get()) {
            for (MemoryPoint p : memory.values()) {
                if (distSq(p.x(), p.y(), p.z(), px, py, pz) > limitSq) continue;
                SettingColor side = p.kind() == Kind.VILLAGER ? villagerSide.get() : baseSide.get();
                SettingColor line = p.kind() == Kind.VILLAGER ? villagerLine.get() : baseLine.get();
                double size = Math.min(1.5, 0.3 + p.count() * 0.1);
                event.renderer.box(p.x() - size, p.y() - size, p.z() - size,
                    p.x() + size, p.y() + size, p.z() + size, side, line, ShapeMode.Both, 0);
            }
        }
    }

    private static double distSq(double x, double y, double z, double px, double py, double pz) {
        double dx = x - px, dy = y - py, dz = z - pz;
        return dx * dx + dy * dy + dz * dz;
    }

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
