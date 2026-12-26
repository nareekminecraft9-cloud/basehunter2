package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.player.PlayerEntity;

import java.util.HashSet;
import java.util.Set;

public class CombatCoordinator extends Module {
    /**
     * 戦闘中に、自動でONにするモジュール。
     * anchor-aura-plus は、crystal-aura-plus と、ホットバーや設置場所を、奪い合うため、
     * 自動ではONにしない(ユーザーが、自分でONにしている場合は、そのまま使われる)。
     */
    private static final String[] COMBAT_MODULES = {
        "crystal-aura-plus", "shield-breaker",
        "auto-dodge", "auto-totem-plus", "auto-pearl", "kill-aura-plus"
    };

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

    /** このモジュールが、自動でONにしたモジュールの名前。OFFにするのは、これだけ。 */
    private final Set<String> enabledByMe = new HashSet<>();

    public CombatCoordinator() {
        super(BaseHunterAddon.CATEGORY, "combat-coordinator",
            "戦闘中を、自動で、判定し、他のモジュールを、まとめて、ON/OFFする。");
    }

    @Override
    public void onActivate() {
        inCombat = false;
        enabledByMe.clear();
    }

    @Override
    public void onDeactivate() {
        // 自分が、ONにしたものも、ユーザーが、使っているかもしれないので、勝手には、OFFにしない
        inCombat = false;
        enabledByMe.clear();
    }

    /** プレイヤーが入れ替わったことを検出する(死亡・ディメンション移動・再接続)。 */
    private Object lastPlayer = null;

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player != lastPlayer) {
            lastPlayer = mc.player;
            // 新しいプレイヤーでは、戦闘は終わったものとして、自分が有効にしたモジュールを整理する
            if (mc.player != null && inCombat) {
                inCombat = false;
                if (autoDisableWhenSafe.get()) disableModulesEnabledByMe();
                enabledByMe.clear();
            }
        }
        if (mc.player == null || mc.world == null) return;

        // ユーザーが手動で OFF にしたモジュールは、自分が有効にしたものではなくなる
        // (あとでユーザーが ON に戻しても、自動では OFF にしない)
        enabledByMe.removeIf(name -> !isModuleActive(name));

        boolean nearbyEnemy = hasNearbyEnemy();

        if (nearbyEnemy && !inCombat) {
            inCombat = true;
            if (autoEnableCombat.get()) enableCombatModules();
        } else if (!nearbyEnemy && inCombat) {
            inCombat = false;
            if (autoDisableWhenSafe.get()) disableModulesEnabledByMe();
            enabledByMe.clear();
        }
    }

    private boolean hasNearbyEnemy() {
        double rangeSq = combatRange.get() * combatRange.get();

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;
            if (mc.player.squaredDistanceTo(p) <= rangeSq) return true;
        }
        return false;
    }

    private void enableCombatModules() {
        // ユーザーが、すでに anchor-aura-plus を使っているなら、crystal-aura-plus は、ONにしない
        boolean anchorActive = isModuleActive("anchor-aura-plus");

        for (String name : COMBAT_MODULES) {
            if (anchorActive && name.equals("crystal-aura-plus")) continue;

            Module m = Modules.get().get(name);
            if (m != null && !m.isActive()) {
                m.toggle();
                enabledByMe.add(name);
            }
        }
    }

    /** 戦闘前から、ONだったモジュールは、そのまま、残す。 */
    private void disableModulesEnabledByMe() {
        for (String name : enabledByMe) {
            Module m = Modules.get().get(name);
            if (m != null && m.isActive()) {
                m.toggle();
            }
        }
    }

    private boolean isModuleActive(String name) {
        Module m = Modules.get().get(name);
        return m != null && m.isActive();
    }

    @Override
    public String getInfoString() {
        return inCombat ? "戦闘中" : "待機中";
    }
}
