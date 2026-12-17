package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.player.PlayerEntity;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.StreamSupport;

public class PlayerTraffic extends Module {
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

    // key: "gridX_gridZ" -> 通過回数
    private final Map<String, Integer> traffic = new ConcurrentHashMap<>();
    private int tickCounter = 0;

    public PlayerTraffic() {
        super(BaseHunterAddon.CATEGORY, "player-traffic",
            "他のプレイヤーが、よく通る、場所を、記録・表示する。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        tickCounter++;
        if (tickCounter < 10) return; // 0.5秒ごとに、記録(負荷軽減)
        tickCounter = 0;

        StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .forEach(e -> {
                int gx = (int) Math.floor(e.getX() / gridSize.get());
                int gz = (int) Math.floor(e.getZ() / gridSize.get());
                String key = gx + "_" + gz;
                traffic.merge(key, 1, Integer::sum);
            });
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.player == null) return;
        int pcx = (int) (mc.player.getX() / gridSize.get());
        int pcz = (int) (mc.player.getZ() / gridSize.get());
        int maxGridDist = renderDistance.get() / gridSize.get();

        for (Map.Entry<String, Integer> e : traffic.entrySet()) {
            if (e.getValue() < minVisitsToShow.get()) continue;

            String[] parts = e.getKey().split("_");
            int gx = Integer.parseInt(parts[0]);
            int gz = Integer.parseInt(parts[1]);

            if (Math.abs(gx - pcx) > maxGridDist || Math.abs(gz - pcz) > maxGridDist) continue;

            double x = gx * gridSize.get();
            double z = gz * gridSize.get();
            double y = mc.player.getY() - 2;

            // 回数が、多いほど、濃く、表示
            int alpha = Math.min(150, 20 + e.getValue() * 5);
            SettingColor c = new SettingColor(color.get().r, color.get().g, color.get().b, alpha);

            event.renderer.box(x, y, z, x + gridSize.get(), y + 0.3, z + gridSize.get(),
                c, c, ShapeMode.Sides, 0);
        }
    }

    public int getTrafficAt(double x, double z) {
        int gx = (int) Math.floor(x / gridSize.get());
        int gz = (int) Math.floor(z / gridSize.get());
        return traffic.getOrDefault(gx + "_" + gz, 0);
    }

    @Override
    public String getInfoString() {
        return String.valueOf(traffic.size());
    }
}
