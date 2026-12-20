package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class PlayerTraffic extends Module {
    /** 記録する間隔(tick)。0.5秒ごと。 */
    private static final int RECORD_INTERVAL_TICKS = 10;

    /** 古い記録を掃除する間隔(tick)。 */
    private static final int CLEANUP_INTERVAL_TICKS = 200;

    /** 最後に通過されてから、この時間(ミリ秒)が過ぎた記録は、捨てる。30分。 */
    private static final long EXPIRY_MILLIS = 30L * 60L * 1000L;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Integer> gridSize = sg.add(new IntSetting.Builder()
        .name("grid-size")
        .description("この、マス目の、大きさ(ブロック)で、人の、通過を、記録する。")
        .defaultValue(8).min(2).sliderMax(32).build());

    private final Setting<Integer> minVisitsToShow = sg.add(new IntSetting.Builder()
        .name("min-visits-to-show")
        .description("この、回数以上、通過が、記録されたら、表示する。")
        .defaultValue(5).min(1).sliderMax(50).build());

    private final Setting<Integer> renderDistance = sg.add(new IntSetting.Builder()
        .name("render-distance").defaultValue(64).min(8).sliderMax(256).build());

    private final Setting<SettingColor> color = sg.add(new ColorSetting.Builder()
        .name("heat-color").defaultValue(new SettingColor(255, 100, 0, 40)).build());

    /** 1つのマス目の記録。通過回数と、最後に通過された時刻。 */
    private static final class Cell {
        int visits;
        long lastVisit;
    }

    // key: マス目の座標(gridX と gridZ を1つの long にまとめたもの) -> 記録
    private final Map<Long, Cell> traffic = new HashMap<>();

    /** プレイヤーごとの、直前にいたマス目。同じマスに居続けても、重複して数えないために使う。 */
    private final Map<UUID, Long> lastCell = new HashMap<>();

    private ClientWorld lastWorld = null;
    private int lastGridSize = -1;
    private int recordCounter = 0;
    private int cleanupCounter = 0;

    public PlayerTraffic() {
        super(BaseHunterAddon.CATEGORY, "player-traffic",
            "他のプレイヤーが、よく通る、場所を、記録・表示する。");
    }

    @Override
    public void onActivate() {
        clearAll();
        lastWorld = mc.world;
        lastGridSize = gridSize.get();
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
        traffic.clear();
        lastCell.clear();
    }

    private static long cellKey(int gridX, int gridZ) {
        return ((long) gridX << 32) | (gridZ & 0xFFFFFFFFL);
    }

    private static int cellX(long key) {
        return (int) (key >> 32);
    }

    private static int cellZ(long key) {
        return (int) key;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        // ワールドやサーバーが変わったら、別の世界の座標が混ざらないよう、記録を捨てる
        if (mc.world != lastWorld) {
            clearAll();
            lastWorld = mc.world;
        }
        if (mc.player == null || mc.world == null) return;

        // マス目の大きさを変えたら、古い記録は、意味を失うので、捨てる
        int grid = gridSize.get();
        if (grid != lastGridSize) {
            clearAll();
            lastGridSize = grid;
        }

        recordCounter++;
        if (recordCounter >= RECORD_INTERVAL_TICKS) {
            recordCounter = 0;
            record(grid);
        }

        cleanupCounter++;
        if (cleanupCounter >= CLEANUP_INTERVAL_TICKS) {
            cleanupCounter = 0;
            long now = System.currentTimeMillis();
            traffic.values().removeIf(c -> now - c.lastVisit > EXPIRY_MILLIS);
            // 記録が消えたマスに居続けるプレイヤーも、再び記録できるようにする
            lastCell.values().removeIf(k -> !traffic.containsKey(k));
        }
    }

    /** 他のプレイヤーが、別のマス目に入ったときだけ、通過として数える。 */
    private void record(int grid) {
        long now = System.currentTimeMillis();
        Set<UUID> present = new HashSet<>();

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;

            UUID id = p.getUuid();
            present.add(id);

            int gx = (int) Math.floor(p.getX() / grid);
            int gz = (int) Math.floor(p.getZ() / grid);
            long key = cellKey(gx, gz);

            Long previous = lastCell.put(id, key);
            if (previous != null && previous == key) continue;

            Cell cell = traffic.computeIfAbsent(key, k -> new Cell());
            cell.visits++;
            cell.lastVisit = now;
        }

        // いなくなったプレイヤーの、直前の位置は、忘れる
        lastCell.keySet().retainAll(present);
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.player == null) return;

        int grid = gridSize.get();
        int pcx = (int) Math.floor(mc.player.getX() / grid);
        int pcz = (int) Math.floor(mc.player.getZ() / grid);
        int maxGridDist = renderDistance.get() / grid;
        int minVisits = minVisitsToShow.get();

        SettingColor base = color.get();
        SettingColor c = new SettingColor(base.r, base.g, base.b, base.a);
        double y = mc.player.getY() - 2;

        for (Map.Entry<Long, Cell> e : traffic.entrySet()) {
            Cell cell = e.getValue();
            if (cell.visits < minVisits) continue;

            int gx = cellX(e.getKey());
            int gz = cellZ(e.getKey());
            if (Math.abs(gx - pcx) > maxGridDist || Math.abs(gz - pcz) > maxGridDist) continue;

            double x = (double) gx * grid;
            double z = (double) gz * grid;

            // 回数が、多いほど、濃く、表示
            c.a = Math.min(150, 20 + cell.visits * 5);

            event.renderer.box(x, y, z, x + grid, y + 0.3, z + grid,
                c, c, ShapeMode.Sides, 0);
        }
    }

    public int getTrafficAt(double x, double z) {
        int grid = gridSize.get();
        int gx = (int) Math.floor(x / grid);
        int gz = (int) Math.floor(z / grid);
        Cell cell = traffic.get(cellKey(gx, gz));
        return cell == null ? 0 : cell.visits;
    }

    @Override
    public String getInfoString() {
        return String.valueOf(traffic.size());
    }
}
