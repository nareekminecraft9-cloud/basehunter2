package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;

public class WTap extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Integer> releaseTicks = sg.add(new IntSetting.Builder()
        .name("release-ticks")
        .description("Wキーを、離す長さ(tick)。人間が、できる速さは、2〜4程度。")
        .defaultValue(2).min(1).sliderMax(10).build());

    private final Setting<Integer> intervalTicks = sg.add(new IntSetting.Builder()
        .name("interval-ticks")
        .description("何tickごとに、離すか。")
        .defaultValue(8).min(2).sliderMax(30).build());

    private int tickCounter = 0;
    private boolean releasing = false;

    public WTap() {
        super(BaseHunterAddon.CATEGORY, "w-tap",
            "歩きながら、Wキーを、一瞬、離すのを、繰り返す(ノックバック増加のため)。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;
        if (!mc.options.forwardKey.isPressed()) return; // 自分で、Wを、押しているときだけ、動作

        tickCounter++;

        if (!releasing && tickCounter >= intervalTicks.get()) {
            releasing = true;
            tickCounter = 0;
            mc.options.forwardKey.setPressed(false);
        } else if (releasing && tickCounter >= releaseTicks.get()) {
            releasing = false;
            tickCounter = 0;
            mc.options.forwardKey.setPressed(true);
        }
    }

    @Override
    public void onDeactivate() {
        if (mc.options != null) {
            mc.options.forwardKey.setPressed(mc.player != null && mc.player.input.movementForward > 0);
        }
    }
}
