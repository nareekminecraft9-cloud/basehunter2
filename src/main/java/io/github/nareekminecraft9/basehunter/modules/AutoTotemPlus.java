package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;

public class AutoTotemPlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> healthTrigger = sg.add(new DoubleSetting.Builder()
        .name("health-trigger")
        .description("この体力を、下回ったら、オフハンドに、トーテムを、入れる。")
        .defaultValue(8.0).min(1).sliderMax(20).build());

    public AutoTotemPlus() {
        super(BaseHunterAddon.CATEGORY, "auto-totem-plus", "体力が、危険になったら、自動で、トーテムを持つ。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;

        boolean offhandIsTotem = mc.player.getOffHandStack().getItem() == Items.TOTEM_OF_UNDYING;
        if (offhandIsTotem) return;

        if (mc.player.getHealth() <= healthTrigger.get()) {
            FindItemResult result = InvUtils.findInHotbar(Items.TOTEM_OF_UNDYING);
            if (result.found()) {
                InvUtils.swap(result.slot(), true); // true = オフハンドに、送る
            }
        }
    }
}
