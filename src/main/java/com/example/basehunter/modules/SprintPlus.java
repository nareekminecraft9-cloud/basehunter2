package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;

public class SprintPlus extends Module {
    public SprintPlus() {
        super(BaseHunterAddon.CATEGORY, "sprint-plus", "常に、ダッシュし続ける。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;
        if (mc.player.input.movementForward > 0 && !mc.player.isSprinting()) {
            mc.player.setSprinting(true);
        }
    }
}
