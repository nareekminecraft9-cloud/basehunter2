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
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public class WindMace extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgNatural = settings.createGroup("Natural");

    private final Setting<Double> targetRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("target-range")
        .description("この距離以内に、相手が真下にいたら、自動で攻撃準備に入る。")
        .defaultValue(12.0).min(2).sliderMax(40).build());

    private final Setting<Double> minFallDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-fall-distance")
        .description("この落下距離に達したら、メイスに切り替えて、攻撃を試みる(重撃を活かす)。")
        .defaultValue(2.0).min(0.5).sliderMax(15).build());

    private final Setting<Double> angleTolerance = sgGeneral.add(new DoubleSetting.Builder()
        .name("angle-tolerance")
        .description("狙いを定めるときだけ使う角度。一度、狙いを定めたら、この角度は、もう見ない。")
        .defaultValue(18.0).min(1).sliderMax(60).build());

    private final Setting<Double> hitRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("hit-range")
        .description("この距離まで近づいたら殴る(実際の攻撃可能距離を、超えない)。")
        .defaultValue(4.0).min(1).sliderMax(10).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    // ---- Natural ----
    private final Setting<Double> hitChance = sgNatural.add(new DoubleSetting.Builder()
        .name("hit-chance")
        .description("条件が揃ったとき、実際に攻撃を試みる確率。")
        .defaultValue(1.0).min(0.1).sliderMax(1.0).build());

    private final Setting<Integer> reactionDelayMin = sgNatural.add(new IntSetting.Builder()
        .name("reaction-delay-min-ms")
        .defaultValue(0).min(0).sliderMax(500).build());

    private final Setting<Integer> reactionDelayMax = sgNatural.add(new IntSetting.Builder()
        .name("reaction-delay-max-ms")
        .defaultValue(0).min(0).sliderMax(800).build());

    private enum State { WATCHING, PENDING, ARMED }
    private State state = State.WATCHING;
    private long pendingSince = 0;
    private long pendingDelay = 0;
    private PlayerEntity lockedTarget = null;

    /** メイスに持ち替える前の、ホットバーのスロット。 */
    private int previousSlot = -1;

    /** 攻撃を依頼して、まだ実行されていない間は true。二重の依頼と、早すぎるスロット復元を防ぐ。 */
    private boolean attackQueued = false;
    private int queuedTicks = 0;

    /** 依頼の世代。古い依頼のコールバックが、新しい状態を書き換えないための印。 */
    private int requestId = 0;

    public WindMace() {
        super(BaseHunterAddon.CATEGORY, "wind-mace",
            "ウィンドチャージやブロックで自力で登ったあと、落下中に、自動でメイス攻撃する。");
    }

    @Override
    public void onActivate() {
        requestId++;
        state = State.WATCHING;
        lockedTarget = null;
        previousSlot = -1;
        attackQueued = false;
    }

    @Override
    public void onDeactivate() {
        restoreSlot();
        lockedTarget = null;
        state = State.WATCHING;
    }

    /** 死亡・リスポーン・ディメンション移動・再接続で、プレイヤーが入れ替わったことを検出する。 */
    private Object lastPlayer = null;

    /** 古いプレイヤーの状態を捨てる。古いスロット番号を、新しいプレイヤーに適用しないため、持ち替えはしない。 */
    private void resetForNewPlayer() {
        requestId++;
        state = State.WATCHING;
        lockedTarget = null;
        previousSlot = -1;
        attackQueued = false;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player != lastPlayer) {
            lastPlayer = mc.player;
            resetForNewPlayer();
        }
        if (mc.player == null || mc.world == null) return;

        if (mc.player.isOnGround()) {
            reset();
            return;
        }

        switch (state) {
            case WATCHING -> tickWatching();
            case PENDING -> tickPending();
            case ARMED -> tickArmed();
        }
    }

    private void reset() {
        requestId++;
        restoreSlot();
        state = State.WATCHING;
        lockedTarget = null;
        attackQueued = false;
    }

    // 落下中で、真下に敵がいるか、常に監視(ここだけ、角度を見る)
    private void tickWatching() {
        if (mc.player.fallDistance < minFallDistance.get()) return;

        PlayerEntity target = findTargetBelow();
        if (target == null) return;

        if (Math.random() > hitChance.get()) return;

        // ここで、狙いを固定する。以降、角度はもう見ない
        lockedTarget = target;

        int min = reactionDelayMin.get();
        int max = Math.max(min, reactionDelayMax.get());
        pendingDelay = min + (long) (Math.random() * (max - min));
        pendingSince = System.currentTimeMillis();
        state = State.PENDING;
    }

    // 固定した相手が、生きていて、範囲内にいるかだけ確認する(角度は見ない)
    private void tickPending() {
        if (!isTargetValid()) {
            reset();
            return;
        }

        if (System.currentTimeMillis() - pendingSince < pendingDelay) return;

        // メイスが無ければ、何もしない。あれば、ここで1回だけ持ち替える
        if (!InvUtils.findInHotbar(Items.MACE).found()) {
            reset();
            return;
        }
        previousSlot = mc.player.getInventory().getSelectedSlot();
        switchToMace();
        state = State.ARMED;
    }

    // メイスを持って、殴れる距離に入るのを待つ(角度は見ない、距離だけ見る)
    private void tickArmed() {
        if (!isTargetValid()) {
            reset();
            return;
        }

        // 攻撃を依頼した直後は、実行されるのを待つ(実行前にスロットを戻すと、別の武器で殴ってしまう)
        if (attackQueued) {
            if (++queuedTicks > 5) {
                attackQueued = false;
                requestId++; // 実行されなかった依頼は、後から実行されても、無効にする
            }
            return;
        }

        // 他モジュールに持ち替えられていたら、メイスを持ち直す(このtickは殴らない)
        if (!mc.player.getMainHandStack().isOf(Items.MACE)) {
            switchToMace();
            return;
        }

        // バニラの攻撃判定は「目 → 当たり判定箱」の距離。設定値が実リーチを超えないようにする
        double reach = Math.min(hitRange.get(), mc.player.getEntityInteractionRange());
        if (eyeToBoxDistanceSq(lockedTarget) > reach * reach) return;

        // 持ち替え直後は、攻撃クールダウンがリセットされているので、たまるのを待つ
        if (mc.player.getAttackCooldownProgress(0.5f) < 0.9f) return;

        final PlayerEntity victim = lockedTarget;
        final Object requester = mc.player;

        Vec3d aim = victim.getBoundingBox().getCenter();
        Vec3d eyes = mc.player.getEyePos();
        double dx = aim.x - eyes.x, dy = aim.y - eyes.y, dz = aim.z - eyes.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float currentYaw = mc.player.getYaw();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        yaw = currentYaw + MathHelper.wrapDegrees(yaw - currentYaw);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));

        attackQueued = true;
        queuedTicks = 0;
        final int id = ++requestId;

        // 回転が反映されてから、この中が実行される。攻撃が終わってから、元のスロットに戻す
        Rotations.rotate(yaw, pitch, ROTATION_PRIORITY, () -> {
            // 古い依頼は、何も変えずに終わる(新しい依頼の状態を、壊さない)
            if (id != requestId) return;
            if (!isActive() || mc.player != requester) {
                attackQueued = false;
                return;
            }
            if (mc.player != null && mc.interactionManager != null && victim.isAlive()) {
                mc.interactionManager.attackEntity(mc.player, victim);
                mc.player.swingHand(Hand.MAIN_HAND);

                if (notify.get()) {
                    ChatUtils.info("WindMace: ヒット -> %s", victim.getName().getString());
                }
            }
            reset();
        });
    }

    // 狙いが、まだ有効か(生きていて、範囲内にいるか)。角度は、ここでは見ない
    private boolean isTargetValid() {
        return lockedTarget != null
            && lockedTarget.isAlive()
            && !lockedTarget.isSpectator()
            && !Friends.get().isFriend(lockedTarget)
            && mc.player.distanceTo(lockedTarget) <= targetRange.get() * 1.5;
    }

    // 新しく狙いを探すときだけ、角度を使う
    private PlayerEntity findTargetBelow() {
        double rangeSq = targetRange.get() * targetRange.get();
        PlayerEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;
            if (p.getY() >= mc.player.getY()) continue;

            double distSq = mc.player.squaredDistanceTo(p);
            if (distSq > rangeSq || distSq >= bestDistSq) continue;
            if (!isRoughlyBelow(p)) continue;

            best = p;
            bestDistSq = distSq;
        }
        return best;
    }

    private boolean isRoughlyBelow(Entity e) {
        double dx = e.getX() - mc.player.getX();
        double dz = e.getZ() - mc.player.getZ();
        double horizontalDist = Math.sqrt(dx * dx + dz * dz);
        double verticalDist = mc.player.getY() - e.getY();

        if (verticalDist <= 0) return false;

        double angleFromVertical = Math.toDegrees(Math.atan2(horizontalDist, verticalDist));
        return angleFromVertical <= angleTolerance.get();
    }

    private double eyeToBoxDistanceSq(Entity e) {
        Vec3d eyes = mc.player.getEyePos();
        Box box = e.getBoundingBox();
        double x = MathHelper.clamp(eyes.x, box.minX, box.maxX);
        double y = MathHelper.clamp(eyes.y, box.minY, box.maxY);
        double z = MathHelper.clamp(eyes.z, box.minZ, box.maxZ);
        return eyes.squaredDistanceTo(x, y, z);
    }

    private void switchToMace() {
        FindItemResult result = InvUtils.findInHotbar(Items.MACE);
        if (result.found()) {
            InvUtils.swap(result.slot(), false);
        }
    }

    private void restoreSlot() {
        if (previousSlot >= 0 && mc.player != null) {
            InvUtils.swap(previousSlot, false);
        }
        previousSlot = -1;
    }
}
