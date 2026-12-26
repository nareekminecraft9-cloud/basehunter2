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
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;

public class AutoPearl extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    /** 投擲を依頼してから、実行されるまでの間、次の依頼を止める tick 数。 */
    private static final int QUEUE_GUARD_TICKS = 5;

    /** エンダーパールのアイテムクールダウン(20tick)より、確実に長い、最低の間隔。 */
    private static final int MIN_COOLDOWN_TICKS = 25;

    /** 逃げる方向を決めるために、敵を探す距離。 */
    private static final double ENEMY_SEARCH_RANGE = 16.0;

    /** パールを投げる、上向きの角度(度)。 */
    private static final float THROW_PITCH = -35f;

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

    /** 依頼の世代。古い依頼のコールバックが、後から実行されないための印。 */
    private int requestId = 0;

    /** 今回の、体力が低い状態で、すでに投げたか。体力が回復するまで、再び、投げない。 */
    private boolean thrown = false;

    public AutoPearl() {
        super(BaseHunterAddon.CATEGORY, "auto-pearl",
            "体力が、危険になったら、自動で、エンダーパールを、使って、離脱する。");
    }

    @Override
    public void onActivate() {
        requestId++;
        cooldown = 0;
        thrown = false;
    }

    /** 死亡・リスポーン・ディメンション移動・再接続で、プレイヤーが入れ替わったことを検出する。 */
    private Object lastPlayer = null;

    /** 古いプレイヤーの状態を捨てる。古いスロット番号を、新しいプレイヤーに適用しないため、持ち替えはしない。 */
    private void resetForNewPlayer() {
        requestId++;
        thrown = false;
        cooldown = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player != lastPlayer) {
            lastPlayer = mc.player;
            resetForNewPlayer();
        }
        if (mc.player == null || mc.world == null) return;

        if (cooldown > 0) cooldown--;

        // 体力が回復したら、次の危機に、備える
        if (mc.player.getHealth() > healthTrigger.get()) {
            thrown = false;
            return;
        }

        if (thrown || cooldown > 0) return;

        FindItemResult result = InvUtils.findInHotbar(Items.ENDER_PEARL);
        if (!result.found()) return;

        // 敵から遠ざかる向きへ、やや上向きに投げる
        float yaw = escapeYaw();
        int slot = result.slot();
        final Object requester = mc.player;
        final int id = ++requestId;

        // 依頼したのに、まだ実行されていない間の、二重の依頼を防ぐ
        cooldown = QUEUE_GUARD_TICKS;

        // 実際に投げたときにだけ、「投げた」状態にする
        Rotations.rotate(yaw, THROW_PITCH, ROTATION_PRIORITY, () -> {
            if (id != requestId || !isActive() || mc.player != requester || mc.interactionManager == null) return;
            InvUtils.swap(slot, true);
            mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
            InvUtils.swapBack();

            thrown = true;
            cooldown = Math.max(cooldownTicks.get(), MIN_COOLDOWN_TICKS);

            if (notify.get()) {
                ChatUtils.warning("AutoPearl: 緊急離脱！ (体力: %.1f)", mc.player.getHealth());
            }
        });
    }

    /** 最も近い敵の、反対方向。敵がいなければ、今向いている方向。 */
    private float escapeYaw() {
        PlayerEntity enemy = findNearestEnemy();
        float currentYaw = mc.player.getYaw();
        if (enemy == null) return currentYaw;

        double dx = enemy.getX() - mc.player.getX();
        double dz = enemy.getZ() - mc.player.getZ();
        float towardEnemy = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        float away = towardEnemy + 180f;
        return currentYaw + MathHelper.wrapDegrees(away - currentYaw);
    }

    private PlayerEntity findNearestEnemy() {
        double rangeSq = ENEMY_SEARCH_RANGE * ENEMY_SEARCH_RANGE;
        PlayerEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;

            double distSq = mc.player.squaredDistanceTo(p);
            if (distSq > rangeSq || distSq >= bestDistSq) continue;

            best = p;
            bestDistSq = distSq;
        }
        return best;
    }
}
