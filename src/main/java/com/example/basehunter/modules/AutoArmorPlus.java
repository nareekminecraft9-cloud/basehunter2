package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ArmorItem;

public class AutoArmorPlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Integer> durabilityThreshold = sg.add(new IntSetting.Builder()
        .name("durability-threshold")
        .description("この耐久値(残りの、使用回数)を、下回ったら、交換する。")
        .defaultValue(20).min(1).sliderMax(100).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    public AutoArmorPlus() {
        super(BaseHunterAddon.CATEGORY, "auto-armor-plus",
            "防具の耐久値が、少なくなったら、インベントリの予備と、自動で交換する。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;

        var inv = mc.player.getInventory();

        // 装備スロット(頭、胴、足、靴)を、1つずつ、確認
        for (int armorSlot = 0; armorSlot < 4; armorSlot++) {
            ItemStack equipped = inv.getArmorStack(armorSlot);
            if (equipped.isEmpty()) continue;

            int maxDamage = equipped.getMaxDamage();
            int currentDamage = equipped.getDamage();
            int remaining = maxDamage - currentDamage;

            if (remaining > durabilityThreshold.get()) continue;

            // 同じ種類で、もっと、状態の良い、予備を、インベントリから、探す
            int betterSlot = findBetterReplacement(equipped, armorSlot);
            if (betterSlot == -1) {
                if (notify.get()) {
                    ChatUtils.warning("AutoArmorPlus: 装備(スロット%d)の耐久が少ないが、予備がない！", armorSlot);
                }
                continue;
            }

            swapArmor(armorSlot, betterSlot);

            if (notify.get()) {
                ChatUtils.info("AutoArmorPlus: 装備(スロット%d)を、予備と、交換しました", armorSlot);
            }
        }
    }

    private int findBetterReplacement(ItemStack current, int armorSlot) {
        var inv = mc.player.getInventory();

        for (int i = 0; i < inv.size(); i++) {
            ItemStack stack = inv.getStack(i);
            if (stack.isEmpty()) continue;
            if (!(stack.getItem() instanceof ArmorItem armorItem)) continue;

            // 同じ部位(頭、胴、足、靴)の、アイテムか確認
            if (armorItem.getType().getEquipmentSlot().getEntitySlotId() != armorSlot) continue;
            if (stack.getItem() != current.getItem()) continue; // 同じ種類のみ

            int remaining = stack.getMaxDamage() - stack.getDamage();
            int currentRemaining = current.getMaxDamage() - current.getDamage();

            if (remaining > currentRemaining) return i;
        }
        return -1;
    }

    private void swapArmor(int armorSlot, int inventorySlot) {
        mc.interactionManager.clickSlot(
            mc.player.currentScreenHandler.syncId,
            inventorySlot, 0,
            net.minecraft.screen.slot.SlotActionType.PICKUP, mc.player);
        mc.interactionManager.clickSlot(
            mc.player.currentScreenHandler.syncId,
            8 - armorSlot + 5, 0, // 防具スロットの位置(簡易対応)
            net.minecraft.screen.slot.SlotActionType.PICKUP, mc.player);
        mc.interactionManager.clickSlot(
            mc.player.currentScreenHandler.syncId,
            inventorySlot, 0,
            net.minecraft.screen.slot.SlotActionType.PICKUP, mc.player);
    }
}
