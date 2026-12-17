package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;

public class AutoPearl extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> healthTrigger = sg.add(new DoubleSetting.Builder()
        .name("health-trigger")
        .description("この体力を、下回ったら、エンダーパールで、離脱する。")
        .defaultValue(5.0).min(1).sliderMax(20).build());

    private final Setting<Integer> cooldownTicks = sg.add(new IntSetting.Builder()
        .name("cooldown-ticks")
        .description("連発を、防ぐための、クールダウン(tick)。")
        .defaultValue(40).min(1).sliderMax(200).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private int cooldown = 0;

    public AutoPearl() {
        super(BaseHunterAddon.CATEGORY, "auto-pearl",
            "体力が、危険になったら、自動で、エンダーパールを、使って、離脱する。");
    }

    @Override
    public void onActivate() {
        cooldown = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;

        if (cooldown > 0) {
            cooldown--;
            return;
        }

        if (mc.player.getHealth() > healthTrigger.get()) return;

        FindItemResult result = InvUtils.findInHotbar(Items.ENDER_PEARL);
        if (!result.found()) return;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);
        mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        InvUtils.swap(prevSlot, false);

        cooldown = cooldownTicks.get();

        if (notify.get()) {
            ChatUtils.warning("AutoPearl: 緊急離脱！ (体力: %.1f)", mc.player.getHealth());
        }
    }
}
