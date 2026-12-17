package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.Item;
import net.minecraft.item.Items;

public class MaceCombo extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> minFallDistance = sg.add(new DoubleSetting.Builder()
        .name("min-fall-distance")
        .description("この落下距離以上なら、メイスに切り替える(重撃・防御貫通を活かす)。")
        .defaultValue(1.5).min(0.5).sliderMax(10).build());

    private final Setting<Boolean> useAxeWhenGrounded = sg.add(new BoolSetting.Builder()
        .name("use-axe-when-grounded")
        .description("落下していないときは、盾割り用の斧に切り替える。")
        .defaultValue(true).build());

    public MaceCombo() {
        super(BaseHunterAddon.CATEGORY, "mace-combo", "状況に応じて、メイスと斧を自動で切り替える。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;

        double fallDistance = mc.player.fallDistance;

        if (fallDistance >= minFallDistance.get()) {
            switchTo(Items.MACE);
        } else if (useAxeWhenGrounded.get()) {
            switchToAxe();
        }
    }

    private void switchTo(Item item) {
        FindItemResult result = InvUtils.findInHotbar(item);
        if (result.found()) {
            InvUtils.swap(result.slot(), false);
        }
    }

    private void switchToAxe() {
        Item[] axes = {
            Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE,
            Items.STONE_AXE, Items.GOLDEN_AXE, Items.WOODEN_AXE
        };
        for (Item axe : axes) {
            FindItemResult result = InvUtils.findInHotbar(axe);
            if (result.found()) {
                InvUtils.swap(result.slot(), false);
                return;
            }
        }
    }
}
