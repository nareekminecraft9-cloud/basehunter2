package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.item.ShieldItem;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

public class ShieldBreaker extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    /** 斧として扱うアイテム(強い順)。 */
    private static final Item[] AXES = {
        Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE,
        Items.STONE_AXE, Items.GOLDEN_AXE, Items.WOODEN_AXE
    };

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder()
        .name("range")
        .description("この距離以内で、盾を構えている相手を、探す。")
        .defaultValue(4.0).min(1).sliderMax(10).build());

    private final Setting<Double> hitRange = sg.add(new DoubleSetting.Builder()
        .name("hit-range")
        .description("この距離まで近づいたら、盾を、攻撃する(実際の攻撃可能距離を、超えない)。")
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

    /** 盾割りを始める前の、ホットバーのスロット。 */
    private int previousSlot = -1;

    public ShieldBreaker() {
        super(BaseHunterAddon.CATEGORY, "shield-breaker",
            "近くの相手が、盾を構えたら、自動で斧に持ち替えて、盾を壊す。");
    }

    @Override
    public void onActivate() {
        breaking = false;
        previousSlot = -1;
    }

    @Override
    public void onDeactivate() {
        if (breaking) finishBreaking(false);
    }

    /** 盾割りの最中か。MaceCombo が、スロットの奪い合いを避けるために参照する。 */
    public boolean isBreaking() {
        return breaking;
    }

    /** 死亡・リスポーン・ディメンション移動・再接続で、プレイヤーが入れ替わったことを検出する。 */
    private Object lastPlayer = null;

    /** 古いプレイヤーの状態を捨てる。古いスロット番号を、新しいプレイヤーに適用しないため、持ち替えはしない。 */
    private void resetForNewPlayer() {
        breaking = false;
        previousSlot = -1;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player != lastPlayer) {
            lastPlayer = mc.player;
            resetForNewPlayer();
        }
        if (mc.player == null || mc.world == null) return;

        PlayerEntity shieldUser = findShieldingPlayer();

        if (shieldUser == null) {
            if (breaking) finishBreaking(true);
            return;
        }

        // 斧が無ければ、何もしない
        if (!hasAxeInHotbar()) return;

        if (!breaking) {
            breaking = true;
            previousSlot = mc.player.getInventory().getSelectedSlot();
            if (notify.get()) {
                ChatUtils.info("ShieldBreaker: 盾を検知 -> %s", shieldUser.getName().getString());
            }
        }

        // 斧を持っていなければ持ち替える(このtickは殴らない)
        if (!isHoldingAxe()) {
            switchToAxe();
            return;
        }

        double reach = Math.min(hitRange.get(), mc.player.getEntityInteractionRange());
        if (eyeToBoxDistanceSq(shieldUser) > reach * reach) return;

        if (mc.player.getAttackCooldownProgress(0.5f) < 0.9f) return;

        rotateTo(shieldUser.getBoundingBox().getCenter(), () -> {
            if (mc.player == null || mc.interactionManager == null || !shieldUser.isAlive()) return;
            mc.interactionManager.attackEntity(mc.player, shieldUser);
            mc.player.swingHand(Hand.MAIN_HAND);
        });
    }

    /** 盾割りを終える。メイスか、元のスロットに戻す。 */
    private void finishBreaking(boolean announce) {
        breaking = false;

        if (mc.player != null) {
            FindItemResult mace = InvUtils.findInHotbar(Items.MACE);
            if (switchBack.get() && mace.found()) {
                InvUtils.swap(mace.slot(), false);
            } else if (previousSlot >= 0) {
                InvUtils.swap(previousSlot, false);
            }
        }
        previousSlot = -1;

        if (announce && notify.get()) {
            ChatUtils.info("ShieldBreaker: 盾割りを終了");
        }
    }

    private PlayerEntity findShieldingPlayer() {
        double rangeSq = range.get() * range.get();
        PlayerEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;

            double distSq = mc.player.squaredDistanceTo(p);
            if (distSq > rangeSq || distSq >= bestDistSq) continue;
            if (!isUsingShield(p)) continue;
            if (requireLineOfSight.get() && !hasLineOfSight(p)) continue;

            best = p;
            bestDistSq = distSq;
        }
        return best;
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
        return hit.getType() == HitResult.Type.MISS;
    }

    private boolean isHoldingAxe() {
        Item held = mc.player.getMainHandStack().getItem();
        for (Item axe : AXES) {
            if (held == axe) return true;
        }
        return false;
    }

    private boolean hasAxeInHotbar() {
        for (Item axe : AXES) {
            if (InvUtils.findInHotbar(axe).found()) return true;
        }
        return false;
    }

    private void switchToAxe() {
        for (Item axe : AXES) {
            FindItemResult result = InvUtils.findInHotbar(axe);
            if (result.found()) {
                InvUtils.swap(result.slot(), false);
                return;
            }
        }
    }

    private void rotateTo(Vec3d point, Runnable action) {
        Vec3d eyes = mc.player.getEyePos();
        double dx = point.x - eyes.x, dy = point.y - eyes.y, dz = point.z - eyes.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float currentYaw = mc.player.getYaw();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        yaw = currentYaw + MathHelper.wrapDegrees(yaw - currentYaw);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));

        Rotations.rotate(yaw, pitch, ROTATION_PRIORITY, action);
    }

    private double eyeToBoxDistanceSq(Entity e) {
        Vec3d eyes = mc.player.getEyePos();
        Box box = e.getBoundingBox();
        double x = MathHelper.clamp(eyes.x, box.minX, box.maxX);
        double y = MathHelper.clamp(eyes.y, box.minY, box.maxY);
        double z = MathHelper.clamp(eyes.z, box.minZ, box.maxZ);
        return eyes.squaredDistanceTo(x, y, z);
    }
}
