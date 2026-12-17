package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.item.ShieldItem;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class ShieldBreaker extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder()
        .name("range")
        .description("この距離以内で、盾を構えている相手を、探す。")
        .defaultValue(4.0).min(1).sliderMax(10).build());

    private final Setting<Double> hitRange = sg.add(new DoubleSetting.Builder()
        .name("hit-range")
        .description("この距離まで近づいたら、盾を、攻撃する。")
        .defaultValue(3.0).min(1).sliderMax(6).build());

    private final Setting<Boolean> requireLineOfSight = sg.add(new BoolSetting.Builder()
        .name("require-line-of-sight")
        .description("壁に遮られている相手は、攻撃しない。")
        .defaultValue(true).build());

    private final Setting<Boolean> switchBack = sg.add(new BoolSetting.Builder()
        .name("switch-back-to-mace")
        .description("相手が盾を下げたら、自動で、メイスに戻す。")
        .defaultValue(true).build());

    private final Setting<Boolean> notify = sg.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private boolean breaking = false;

    public ShieldBreaker() {
        super(BaseHunterAddon.CATEGORY, "shield-breaker",
            "近くの相手が、盾を構えたら、自動で斧に持ち替えて、盾を壊す。");
    }

    @Override
    public void onActivate() {
        breaking = false;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        PlayerEntity shieldUser = findShieldingPlayer();

        if (shieldUser == null) {
            if (breaking && switchBack.get()) {
                switchToMace();
            }
            breaking = false;
            return;
        }

        if (!breaking) {
            breaking = true;
            switchToAxe();
            if (notify.get()) {
                ChatUtils.info("ShieldBreaker: 盾を検知 -> %s", shieldUser.getName().getString());
            }
        }

        double dist = mc.player.distanceTo(shieldUser);
        if (dist <= hitRange.get()) {
            mc.interactionManager.attackEntity(mc.player, shieldUser);
            mc.player.swingHand(Hand.MAIN_HAND);

            if (notify.get()) {
                ChatUtils.info("ShieldBreaker: 盾を攻撃 -> %s", shieldUser.getName().getString());
            }
        }
    }

    private PlayerEntity findShieldingPlayer() {
        List<PlayerEntity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .map(e -> (PlayerEntity) e)
            .filter(p -> mc.player.distanceTo(p) <= range.get())
            .filter(this::isUsingShield)
            .filter(p -> !requireLineOfSight.get() || hasLineOfSight(p))
            .sorted(Comparator.comparingDouble(p -> mc.player.distanceTo((Entity) p)))
            .collect(Collectors.toList());

        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private boolean isUsingShield(PlayerEntity p) {
        if (!p.isUsingItem()) return false;
        Item item = p.getActiveItem().getItem();
        return item instanceof ShieldItem;
    }

    // レイキャストで、本当に、見えているか確認する(壁越しに攻撃しない)
    private boolean hasLineOfSight(PlayerEntity p) {
        Vec3d from = mc.player.getEyePos();
        Vec3d to = p.getBoundingBox().getCenter();
        var hit = mc.world.raycast(new RaycastContext(
            from, to, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        return hit == null || hit.getType() == HitResult.Type.MISS;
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

    private void switchToMace() {
        FindItemResult result = InvUtils.findInHotbar(Items.MACE);
        if (result.found()) {
            InvUtils.swap(result.slot(), false);
        }
    }
}
