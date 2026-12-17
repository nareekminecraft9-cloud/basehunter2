package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;

import java.util.stream.StreamSupport;

public class CombatCoordinator extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> combatRange = sg.add(new DoubleSetting.Builder()
        .name("combat-range")
        .description("この距離以内に、敵がいたら、戦闘中と、判定する。")
        .defaultValue(8.0).min(1).sliderMax(20).build());

    private final Setting<Boolean> autoEnableCombat = sg.add(new BoolSetting.Builder()
        .name("auto-enable-combat-modules")
        .description("戦闘中、CrystalAuraPlus等を、自動でONにする。")
        .defaultValue(true).build());

    private final Setting<Boolean> autoDisableWhenSafe = sg.add(new BoolSetting.Builder()
        .name("auto-disable-when-safe")
        .description("安全なとき、戦闘用モジュールを、自動でOFFにして、負荷を、減らす。")
        .defaultValue(true).build());

    private boolean inCombat = false;

    public CombatCoordinator() {
        super(BaseHunterAddon.CATEGORY, "combat-coordinator",
            "戦闘中を、自動で、判定し、他のモジュールを、まとめて、ON/OFFする。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        boolean nearbyEnemy = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .anyMatch(e -> e instanceof PlayerEntity && e != mc.player
                && mc.player.distanceTo(e) <= combatRange.get());

        if (nearbyEnemy && !inCombat) {
            inCombat = true;
            if (autoEnableCombat.get()) setCombatModules(true);
        } else if (!nearbyEnemy && inCombat) {
            inCombat = false;
            if (autoDisableWhenSafe.get()) setCombatModules(false);
        }
    }

    private void setCombatModules(boolean enabled) {
        String[] names = {
            "crystal-aura-plus", "anchor-aura-plus", "shield-breaker",
            "auto-dodge", "auto-totem-plus", "auto-pearl", "kill-aura-plus"
        };

        for (String name : names) {
            Module m = Modules.get().get(name);
            if (m != null && m.isActive() != enabled) {
                m.toggle();
            }
        }
    }

    @Override
    public String getInfoString() {
        return inCombat ? "戦闘中" : "待機中";
    }
}
