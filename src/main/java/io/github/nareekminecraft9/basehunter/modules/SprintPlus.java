package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.effect.StatusEffects;

public class SprintPlus extends Module {

    public SprintPlus() {
        super(BaseHunterAddon.CATEGORY, "sprint-plus",
            "常にダッシュし続ける");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;
        if (mc.player.isSprinting()) return;

        // WTap が、Wキーを離している間は、ダッシュを、再開しない(タップの効果が、消えるため)
        WTap wTap = Modules.get().get(WTap.class);
        if (wTap != null && wTap.isActive() && wTap.isReleasing()) return;

        if (canSprint()) {
            mc.player.setSprinting(true);
        }
    }

    /** バニラで、ダッシュを始められる条件を、すべて満たしているか。 */
    private boolean canSprint() {
        if (!mc.player.input.hasForwardMovement()) return false;
        if (mc.player.isSneaking()) return false;
        if (mc.player.isUsingItem()) return false;
        if (mc.player.isTouchingWater()) return false;
        if (mc.player.hasStatusEffect(StatusEffects.BLINDNESS)) return false;

        // 満腹度が6以下だと、ダッシュできない(クリエイティブなどの飛行許可があるときを除く)
        boolean hungry = mc.player.getHungerManager().getFoodLevel() <= 6;
        return !hungry || mc.player.getAbilities().allowFlying;
    }
}
