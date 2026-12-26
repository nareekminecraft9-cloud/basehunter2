package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.hit.EntityHitResult;

public class MaceCombo extends Module {
    /** 斧として扱うアイテム(強い順)。 */
    private static final Item[] AXES = {
        Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE,
        Items.STONE_AXE, Items.GOLDEN_AXE, Items.WOODEN_AXE
    };

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> minFallDistance = sg.add(new DoubleSetting.Builder()
        .name("min-fall-distance")
        .description("この落下距離以上なら、メイスに切り替える(重撃・防御貫通を活かす)。")
        .defaultValue(1.5).min(0.5).sliderMax(10).build());

    private final Setting<Boolean> useAxeWhenGrounded = sg.add(new BoolSetting.Builder()
        .name("use-axe-when-grounded")
        .description("落下していないときは、盾割り用の斧に切り替える。")
        .defaultValue(true).build());

    /** 持ち替える前の、ホットバーのスロット。持ち替えていないときは -1。 */
    private int previousSlot = -1;

    public MaceCombo() {
        super(BaseHunterAddon.CATEGORY, "mace-combo", "状況に応じて、メイスと斧を自動で切り替える。");
    }

    @Override
    public void onActivate() {
        previousSlot = -1;
    }

    @Override
    public void onDeactivate() {
        restoreSlot();
    }

    /** 死亡・リスポーン・ディメンション移動・再接続で、プレイヤーが入れ替わったことを検出する。 */
    private Object lastPlayer = null;

    /** 古いプレイヤーの状態を捨てる。古いスロット番号を、新しいプレイヤーに適用しないため、持ち替えはしない。 */
    private void resetForNewPlayer() {
        previousSlot = -1;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player != lastPlayer) {
            lastPlayer = mc.player;
            resetForNewPlayer();
        }
        if (mc.player == null) return;

        // ShieldBreaker が盾割りをしている間は、スロットに触らない
        ShieldBreaker shieldBreaker = Modules.get().get(ShieldBreaker.class);
        if (shieldBreaker != null && shieldBreaker.isActive() && shieldBreaker.isBreaking()) return;

        // 自分が、生き物に向かって、攻撃しているときだけ動く
        if (!isAttackingLivingEntity()) {
            restoreSlot();
            return;
        }

        boolean falling = mc.player.fallDistance >= minFallDistance.get();

        if (falling) {
            if (!mc.player.getMainHandStack().isOf(Items.MACE)) {
                switchTo(Items.MACE);
            }
        } else if (useAxeWhenGrounded.get()) {
            if (!isHoldingAxe()) {
                switchToAxe();
            }
        }
    }

    private boolean isAttackingLivingEntity() {
        if (!mc.options.attackKey.isPressed()) return false;
        return mc.crosshairTarget instanceof EntityHitResult hit && hit.getEntity() instanceof LivingEntity;
    }

    private boolean isHoldingAxe() {
        Item held = mc.player.getMainHandStack().getItem();
        for (Item axe : AXES) {
            if (held == axe) return true;
        }
        return false;
    }

    /** 持ち替える前に、元のスロットを(最初の1回だけ)覚える。 */
    private void rememberSlot() {
        if (previousSlot < 0) {
            previousSlot = mc.player.getInventory().getSelectedSlot();
        }
    }

    private void restoreSlot() {
        if (previousSlot >= 0 && mc.player != null) {
            InvUtils.swap(previousSlot, false);
        }
        previousSlot = -1;
    }

    private void switchTo(Item item) {
        FindItemResult result = InvUtils.findInHotbar(item);
        if (result.found()) {
            rememberSlot();
            InvUtils.swap(result.slot(), false);
        }
    }

    private void switchToAxe() {
        for (Item axe : AXES) {
            FindItemResult result = InvUtils.findInHotbar(axe);
            if (result.found()) {
                rememberSlot();
                InvUtils.swap(result.slot(), false);
                return;
            }
        }
    }
}
