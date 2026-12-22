package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class KillAuraPlus extends Module {
    /** 回転の優先度。他モジュールと競合しないよう、定数にまとめている。 */
    private static final int ROTATION_PRIORITY = 100;

    /** 攻撃クールダウンが、この割合以上たまるまで攻撃しない。 */
    private static final float MIN_COOLDOWN_PROGRESS = 0.9f;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder()
        .name("range").defaultValue(3.0).min(1).sliderMax(6).build());

    private final Setting<Integer> cps = sg.add(new IntSetting.Builder()
        .name("cps").defaultValue(11).min(1).sliderMax(20).build());

    private final Setting<Boolean> rotate = sg.add(new BoolSetting.Builder()
        .name("rotate").defaultValue(true).build());

    private final Setting<Boolean> requireLineOfSight = sg.add(new BoolSetting.Builder()
        .name("require-line-of-sight")
        .description("壁越しの、相手は、攻撃しない(自然さ重視)。")
        .defaultValue(true).build());

    private final Setting<Boolean> multiTarget = sg.add(new BoolSetting.Builder()
        .name("multi-target")
        .description("範囲内に、複数いたら、まとめて、攻撃する(1tickに、1体ずつ、順番に)。")
        .defaultValue(true).build());

    /** 前回の攻撃からの経過tick数。 */
    private int ticksSinceAttack = 0;

    /** multi-target 用。次に狙う対象の位置。 */
    private int targetCursor = 0;

    /** 攻撃を依頼して、まだ実行されていない間は true。二重の依頼を防ぐ。 */
    private boolean attackQueued = false;
    private int queuedTicks = 0;

    /** 依頼の世代。古い依頼のコールバックが、新しい状態を書き換えないための印。 */
    private int requestId = 0;

    public KillAuraPlus() {
        super(BaseHunterAddon.CATEGORY, "kill-aura-plus", "正確な、見通し判定つきの、近接自動攻撃。");
    }

    @Override
    public void onActivate() {
        requestId++;
        ticksSinceAttack = 0;
        targetCursor = 0;
        attackQueued = false;
    }

    /** 死亡・リスポーン・ディメンション移動・再接続で、プレイヤーが入れ替わったことを検出する。 */
    private Object lastPlayer = null;

    /** 古いプレイヤーの状態を捨てる。古いスロット番号を、新しいプレイヤーに適用しないため、持ち替えはしない。 */
    private void resetForNewPlayer() {
        requestId++;
        attackQueued = false;
        ticksSinceAttack = 0;
        targetCursor = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player != lastPlayer) {
            lastPlayer = mc.player;
            resetForNewPlayer();
        }
        if (mc.player == null || mc.world == null) return;

        if (ticksSinceAttack < 100) ticksSinceAttack++;

        // 攻撃を依頼した直後は、実行されるのを待つ(実行されなければ、数tick後にやり直す)
        if (attackQueued) {
            if (++queuedTicks > 5) {
                attackQueued = false;
                requestId++; // 実行されなかった依頼は、後から実行されても、無効にする
            }
            return;
        }

        // cps は小数割り算で間隔を決める(整数除算だと 11〜20 が全て毎tickになる)
        int interval = Math.max(1, Math.round(20f / cps.get()));
        if (ticksSinceAttack < interval) return;

        // 攻撃クールダウンがたまっていなければ、対象検索もしない
        if (mc.player.getAttackCooldownProgress(0.5f) < MIN_COOLDOWN_PROGRESS) return;

        List<PlayerEntity> targets = findTargets();
        if (targets.isEmpty()) return;

        PlayerEntity target;
        int nextCursor;
        if (multiTarget.get()) {
            int index = targetCursor % targets.size();
            target = targets.get(index);
            nextCursor = index + 1;
        } else {
            target = targets.get(0);
            nextCursor = targetCursor;
        }

        attackQueued = true;
        queuedTicks = 0;
        final int id = ++requestId;

        if (rotate.get()) {
            // 回転パケットを送信した後に、コールバック内で攻撃する
            Vec3d aim = target.getBoundingBox().getCenter();
            Vec3d eyes = mc.player.getEyePos();
            double dx = aim.x - eyes.x, dy = aim.y - eyes.y, dz = aim.z - eyes.z;
            double horizontal = Math.sqrt(dx * dx + dz * dz);

            float currentYaw = mc.player.getYaw();
            float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
            yaw = currentYaw + MathHelper.wrapDegrees(yaw - currentYaw);
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));

            final Object requester = mc.player;
            Rotations.rotate(yaw, pitch, ROTATION_PRIORITY, () -> {
                if (mc.player == requester && id == requestId) attack(target, nextCursor);
            });
        } else {
            attack(target, nextCursor);
        }
    }

    /** 実際に攻撃できたときにだけ、攻撃間隔と、次の対象の位置を進める。 */
    private void attack(Entity target, int nextCursor) {
        attackQueued = false;
        if (!isActive() || mc.player == null || mc.interactionManager == null || !target.isAlive()) return;

        mc.interactionManager.attackEntity(mc.player, target);
        mc.player.swingHand(Hand.MAIN_HAND);
        ticksSinceAttack = 0;
        targetCursor = nextCursor;
    }

    /** 攻撃可能な対象を、近い順に返す。 */
    private List<PlayerEntity> findTargets() {
        // バニラの判定は「目 → 当たり判定箱」の距離。設定値が実リーチを超えないようにする
        double reach = Math.min(range.get(), mc.player.getEntityInteractionRange());
        double reachSq = reach * reach;

        List<PlayerEntity> result = new ArrayList<>();
        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;
            if (eyeToBoxDistanceSq(p) > reachSq) continue;
            if (requireLineOfSight.get() && !hasLineOfSight(p)) continue;
            result.add(p);
        }

        result.sort(Comparator.comparingDouble((PlayerEntity p) -> eyeToBoxDistanceSq(p)));
        return result;
    }

    /** 自分の目から、対象の当たり判定箱の最近点までの二乗距離。 */
    private double eyeToBoxDistanceSq(Entity e) {
        Vec3d eyes = mc.player.getEyePos();
        Box box = e.getBoundingBox();
        double x = MathHelper.clamp(eyes.x, box.minX, box.maxX);
        double y = MathHelper.clamp(eyes.y, box.minY, box.maxY);
        double z = MathHelper.clamp(eyes.z, box.minZ, box.maxZ);
        return eyes.squaredDistanceTo(x, y, z);
    }

    private boolean hasLineOfSight(Entity e) {
        Vec3d from = mc.player.getEyePos();
        Vec3d to = e.getBoundingBox().getCenter();
        var hit = mc.world.raycast(new RaycastContext(
            from, to, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        return hit.getType() == net.minecraft.util.hit.HitResult.Type.MISS;
    }
}
