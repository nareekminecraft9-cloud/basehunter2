package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

public class AimAssist extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder()
        .name("range")
        .description("この距離以内の相手にだけ反応する。")
        .defaultValue(3.5).min(1).sliderMax(10).build());

    private final Setting<Double> fov = sg.add(new DoubleSetting.Builder()
        .name("fov")
        .description("この視野角(度)以内の相手だけ狙う。狭いほど、画面の端の相手を無視する。")
        .defaultValue(45.0).min(1).sliderMax(180).build());

    private final Setting<Double> strength = sg.add(new DoubleSetting.Builder()
        .name("strength")
        .description("視点を、相手に寄せる強さ(0〜1)。低いほど、ゆっくり、自然に動く。")
        .defaultValue(0.1).min(0.01).sliderMax(1).build());

    private final Setting<Double> randomness = sg.add(new DoubleSetting.Builder()
        .name("randomness")
        .description("動きの強さを、毎回、少しランダムにブレさせる(0で完全固定)。")
        .defaultValue(0.1).min(0).sliderMax(0.5).build());

    private final Setting<Boolean> onlyWhileAttacking = sg.add(new BoolSetting.Builder()
        .name("only-while-attacking")
        .description("自分がクリックしているときだけ働く。")
        .defaultValue(true).build());

    /** 前のフレームの時刻(ナノ秒)。0 は、まだ、1フレームも、処理していない状態。 */
    private long lastFrameNanos = 0;

    public AimAssist() {
        super(BaseHunterAddon.CATEGORY, "aim-assist", "近くの相手に、視点を軽く寄せる。");
    }

    @Override
    public void onActivate() {
        lastFrameNanos = 0;
    }

    // 20Hzのtickではなく、描画フレームごとに動かして、視点をなめらかにする
    @EventHandler
    private void onRender(Render3DEvent event) {
        long now = System.nanoTime();
        double dt = lastFrameNanos == 0 ? 0.0 : (now - lastFrameNanos) / 1_000_000_000.0;
        lastFrameNanos = now;

        // 最初のフレームと、長い停止(ポーズ・ロード中)の直後は、動かさない
        if (dt <= 0 || dt > 0.25) return;

        if (mc.player == null || mc.world == null) return;
        if (onlyWhileAttacking.get() && !mc.options.attackKey.isPressed()) return;

        PlayerEntity target = findTarget();
        if (target == null) return;

        Vec3d eyes = mc.player.getEyePos();
        Vec3d targetPos = target.getBoundingBox().getCenter();

        double dx = targetPos.x - eyes.x;
        double dy = targetPos.y - eyes.y;
        double dz = targetPos.z - eyes.z;
        double dist = Math.sqrt(dx * dx + dz * dz);

        float desiredYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        float desiredPitch = (float) -Math.toDegrees(Math.atan2(dy, dist));

        float s = strength.get().floatValue();
        if (randomness.get() > 0) {
            s += (float) ((Math.random() - 0.5) * randomness.get());
            s = Math.max(0.01f, Math.min(1f, s));
        }

        // strength は「1tick(0.05秒)あたり」の強さ。フレーム間隔に合わせて換算する
        float frameS = (float) (1.0 - Math.pow(1.0 - s, dt * 20.0));

        mc.player.setYaw(lerpAngle(mc.player.getYaw(), desiredYaw, frameS));
        float newPitch = mc.player.getPitch() + (desiredPitch - mc.player.getPitch()) * frameS;
        mc.player.setPitch(MathHelper.clamp(newPitch, -90f, 90f));
    }

    /** 視野角(fov)の内側にいて、壁に遮られていない、最も近い相手。 */
    private PlayerEntity findTarget() {
        double rangeSq = range.get() * range.get();
        double halfFov = fov.get() / 2.0;
        Vec3d eyes = mc.player.getEyePos();
        Vec3d look = mc.player.getRotationVector();

        PlayerEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            if (!p.isAlive() || p.isSpectator()) continue;
            if (Friends.get().isFriend(p)) continue;

            double distSq = mc.player.squaredDistanceTo(p);
            if (distSq > rangeSq || distSq >= bestDistSq) continue;

            Vec3d center = p.getBoundingBox().getCenter();
            Vec3d direction = center.subtract(eyes).normalize();
            double angle = Math.toDegrees(Math.acos(MathHelper.clamp(look.dotProduct(direction), -1.0, 1.0)));
            if (angle > halfFov) continue;

            if (!hasLineOfSight(eyes, center)) continue;

            best = p;
            bestDistSq = distSq;
        }
        return best;
    }

    private boolean hasLineOfSight(Vec3d from, Vec3d to) {
        var hit = mc.world.raycast(new RaycastContext(
            from, to, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        return hit.getType() == HitResult.Type.MISS;
    }

    private float lerpAngle(float current, float target, float t) {
        float diff = MathHelper.wrapDegrees(target - current);
        return current + diff * t;
    }
}
