
package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;

public class SprintPlus extends Module {

    public SprintPlus() {
        super(BaseHunterAddon.CATEGORY, "sprint-plus",
            "常にダッシュし続ける");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;

        if (mc.player.input.hasForwardMovement()
            && !mc.player.isSprinting()) {
            mc.player.setSprinting(true);
        }
    }
}
