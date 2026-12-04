package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;

import java.util.HashMap;
import java.util.Map;

public class CombatLogger extends Module {
    private final Map<String, int[]> record = new HashMap<>(); // name -> {wins, losses}
    private boolean wasInCombat = false;
    private float lastHealth = 20f;

    public CombatLogger() {
        super(BaseHunterAddon.CATEGORY, "combat-logger", "自分の体力の増減から、戦闘の、勝敗を、ざっくり記録する。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;
        // 簡易版の、実装はここに追加できます(本格的には、ダメージイベントの、監視が必要)
    }

    @Override
    public String getInfoString() {
        return "記録: " + record.size() + "件";
    }
}
