package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.BlockUpdateEvent;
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
import net.minecraft.block.ButtonBlock;
import net.minecraft.block.DispenserBlock;
import net.minecraft.block.LeverBlock;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.packet.s2c.play.WorldEventS2CPacket;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 誰かがレバーを引いて、ディスペンサー(ドロッパー)を動かしたことを検知する。
 * レバーは回路では切り替わらないので、状態が変われば、誰かが操作した目安になる。
 */
public class LeverDispenserAlert extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> requireDispenser = sg.add(new BoolSetting.Builder()
        .name("require-dispenser")
        .description("ON: レバーとディスペンサーが続けて動いたときだけ知らせる。OFF: レバーだけでも知らせる。")
        .defaultValue(true).build());

    private final Setting<Boolean> includeButtons = sg.add(new BoolSetting.Builder()
        .name("include-buttons")
        .description("ボタンにも反応する(木のボタンは、矢でも押される)。")
        .defaultValue(true).build());

    private final Setting<Integer> linkDistance = sg.add(new IntSetting.Builder()
        .name("link-distance")
        .description("レバーとディスペンサーが、この距離(ブロック)以内なら、関係があるとみなす。")
        .defaultValue(16).min(1).sliderMax(48).build());

    private final Setting<Integer> linkWindow = sg.add(new IntSetting.Builder()
        .name("link-window-ticks")
        .description("レバーとディスペンサーの動きが、この時間(tick)以内なら、関係があるとみなす。")
        .defaultValue(40).min(2).sliderMax(200).build());

    private final Setting<Integer> ignoreSelf = sg.add(new IntSetting.Builder()
        .name("ignore-self-distance")
        .description("自分からこの距離以内の操作は、無視する(自分で引いた場合の対策)。0で無効。")
        .defaultValue(6).min(0).sliderMax(16).build());

    private final Setting<Integer> keepSeconds = sg.add(new IntSetting.Builder()
        .name("keep-seconds")
        .description("表示を残す秒数。")
        .defaultValue(120).min(5).sliderMax(600).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Boolean> tracer = sg.add(new BoolSetting.Builder()
        .name("tracer").defaultValue(true).build());

    private final Setting<SettingColor> side = sg.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(255, 0, 80, 40)).build());

    private final Setting<SettingColor> line = sg.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(255, 0, 80, 255)).build());

    private record Action(BlockPos pos, long tick) {}
    private record Hit(BlockPos lever, BlockPos dispenser, long time) {}

    private final List<Action> levers = new ArrayList<>();
    private final List<Action> dispensers = new ArrayList<>();
    private final Map<BlockPos, Hit> hits = new ConcurrentHashMap<>();
    /** 受信スレッドから届いたディスペンサーの位置。処理はメインスレッドで行う。 */
    private final ConcurrentLinkedQueue<BlockPos> received = new ConcurrentLinkedQueue<>();

    private ClientWorld lastWorld = null;
    private long ticks = 0;

    public LeverDispenserAlert() {
        super(BaseHunterAddon.CATEGORY, "lever-dispenser-alert",
            "誰かがレバーを引いてディスペンサーを動かしたら、知らせる。");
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
        levers.clear();
        dispensers.clear();
        hits.clear();
        received.clear();
    }

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        // 受信スレッドでは、位置を積むだけ
        if (event.packet instanceof WorldEventS2CPacket p) {
            int id = p.getEventId();
            if (id >= 1000 && id <= 1002 && received.size() < 256) {
                received.add(p.getPos().toImmutable());
            }
        }
    }

    @EventHandler
    private void onBlockUpdate(BlockUpdateEvent event) {
        if (mc.world == null || mc.player == null) return;

        BlockState before = event.oldState;
        BlockState after = event.newState;

        if (after.isOf(Blocks.LEVER) && before.isOf(Blocks.LEVER)
            && !after.get(LeverBlock.POWERED).equals(before.get(LeverBlock.POWERED))) {
            addLever(event.pos.toImmutable());
        } else if (includeButtons.get() && after.isIn(BlockTags.BUTTONS) && before.isOf(after.getBlock())
            && after.get(ButtonBlock.POWERED) && !before.get(ButtonBlock.POWERED)) {
            addLever(event.pos.toImmutable());
        } else if ((after.isOf(Blocks.DISPENSER) || after.isOf(Blocks.DROPPER))
            && before.isOf(after.getBlock())
            && after.get(DispenserBlock.TRIGGERED) && !before.get(DispenserBlock.TRIGGERED)) {
            addDispenser(event.pos.toImmutable());
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world != lastWorld) {
            clearAll();
            lastWorld = mc.world;
        }
        if (mc.world == null || mc.player == null) return;
        ticks++;

        BlockPos pos;
        while ((pos = received.poll()) != null) {
            addDispenser(pos);
        }

        int window = linkWindow.get();
        levers.removeIf(a -> ticks - a.tick() > window);
        dispensers.removeIf(a -> ticks - a.tick() > window);

        long expire = keepSeconds.get() * 1000L;
        long now = System.currentTimeMillis();
        hits.values().removeIf(h -> now - h.time() > expire);
    }

    private void addLever(BlockPos pos) {
        if (isSelf(pos)) return;
        levers.add(new Action(pos, ticks));

        if (!requireDispenser.get()) {
            record(pos, null);
            return;
        }
        for (Action d : dispensers) {
            if (isNear(pos, d.pos())) {
                record(pos, d.pos());
                return;
            }
        }
    }

    private void addDispenser(BlockPos pos) {
        // ブロック更新とワールドイベントの両方で届くので、同じものは1回にする
        for (Action d : dispensers) {
            if (d.pos().equals(pos) && ticks - d.tick() <= 2) return;
        }
        dispensers.add(new Action(pos, ticks));

        for (Action l : levers) {
            if (isNear(l.pos(), pos)) {
                record(l.pos(), pos);
                return;
            }
        }
    }

    private boolean isNear(BlockPos a, BlockPos b) {
        double limit = linkDistance.get();
        return a.getSquaredDistance(b) <= limit * limit;
    }

    private boolean isSelf(BlockPos pos) {
        double limit = ignoreSelf.get();
        if (limit <= 0) return false;
        return mc.player.getBlockPos().getSquaredDistance(pos) <= limit * limit;
    }

    private void record(BlockPos lever, BlockPos dispenser) {
        Hit old = hits.put(lever, new Hit(lever, dispenser, System.currentTimeMillis()));

        // 同じレバーは、10秒以内に何度も知らせない
        if (old != null && System.currentTimeMillis() - old.time() < 10_000L) return;
        if (!notify.get()) return;

        if (dispenser != null) {
            ChatUtils.info("LeverDispenserAlert: レバー/ボタン (%d, %d, %d) -> ディスペンサー (%d, %d, %d)",
                lever.getX(), lever.getY(), lever.getZ(),
                dispenser.getX(), dispenser.getY(), dispenser.getZ());
        } else {
            ChatUtils.info("LeverDispenserAlert: レバー/ボタンが操作された (%d, %d, %d)",
                lever.getX(), lever.getY(), lever.getZ());
        }
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        for (Hit h : hits.values()) {
            drawBox(event, h.lever());
            if (h.dispenser() != null) drawBox(event, h.dispenser());

            if (tracer.get()) {
                event.renderer.line(
                    RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    h.lever().getX() + 0.5, h.lever().getY() + 0.5, h.lever().getZ() + 0.5,
                    line.get());
            }
        }
    }

    private void drawBox(Render3DEvent event, BlockPos p) {
        event.renderer.box(p.getX(), p.getY(), p.getZ(), p.getX() + 1, p.getY() + 1, p.getZ() + 1,
            side.get(), line.get(), ShapeMode.Both, 0);
    }

    @Override
    public String getInfoString() {
        return String.valueOf(hits.size());
    }
}
