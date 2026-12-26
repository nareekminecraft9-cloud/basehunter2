package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.Items;

public class AutoTotemPlus extends Module {
    /** トーテム移動後に、次の移動を許可するまでの待機tick数。 */
    private static final int MOVE_COOLDOWN_TICKS = 5;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> healthTrigger = sg.add(new DoubleSetting.Builder()
        .name("health-trigger")
        .description("この体力を、下回ったら、オフハンドに、トーテムを、入れる。")
        .defaultValue(8.0).min(1).sliderMax(20).build());

    private int cooldown = 0;

    public AutoTotemPlus() {
        super(BaseHunterAddon.CATEGORY, "auto-totem-plus", "体力が、危険になったら、自動で、トーテムを持つ。");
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

        boolean offhandIsTotem = mc.player.getOffHandStack().getItem() == Items.TOTEM_OF_UNDYING;
        if (offhandIsTotem) return;

        // 吸収ハートも含めた実効体力で判定する
        double effectiveHealth = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        if (effectiveHealth > healthTrigger.get()) return;

        // ホットバーだけでなく、メインインベントリからも探す
        FindItemResult result = InvUtils.find(Items.TOTEM_OF_UNDYING);
        if (!result.found()) return;

        InvUtils.move().from(result.slot()).toOffhand();
        cooldown = MOVE_COOLDOWN_TICKS;
    }
}
