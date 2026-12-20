package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.input.Input;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

public class AutoDodge extends Module {
    /** エンドクリスタルの爆発威力。 */
    private static final double CRYSTAL_POWER = 6.0;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> dangerRange = sg.add(new DoubleSetting.Builder()
        .name("danger-range")
        .description("この距離以内に、クリスタルが、現れたら、回避する。")
        .defaultValue(6.0).min(1).sliderMax(15).build());

    private final Setting<Double> minDamage = sg.add(new DoubleSetting.Builder()
        .name("min-damage")
        .description("爆発で受ける、推定ダメージが、この値以上のクリスタルだけを、危険とみなす。")
        .defaultValue(4.0).min(0.5).sliderMax(20).build());

    private final Setting<Boolean> jump = sg.add(new BoolSetting.Builder()
        .name("jump")
        .description("危険なとき、自動でジャンプする。")
        .defaultValue(true).build());

    private final Setting<Boolean> strafe = sg.add(new BoolSetting.Builder()
        .name("strafe")
        .description("危険なとき、横に動いて、位置をずらす。")
        .defaultValue(true).build());

    /** 現在の回避方向。1 = 右、-1 = 左。危険が続く間は変えない。 */
    private int strafeDir = 1;

    /** 前のtickで、危険だったか。 */
    private boolean dangerActive = false;

    public AutoDodge() {
        super(BaseHunterAddon.CATEGORY, "auto-dodge",
            "近くに、クリスタルが、現れたら、自動で、ジャンプ・横移動して、回避する。");
    }

    @Override
    public void onActivate() {
        dangerActive = false;
    }

    @Override
    public void onDeactivate() {
        dangerActive = false;
        restoreKeys();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) {
            // プレイヤーやワールドが無くなっても、押しっぱなしのキーを残さない
            if (dangerActive) {
                dangerActive = false;
                restoreKeys();
            }
            return;
        }

        EndCrystalEntity threat = findThreat();

        if (threat == null) {
            if (dangerActive) {
                dangerActive = false;
                restoreKeys();
            }
            return;
        }

        // 危険になった最初のtickで、回避方向を1回だけ決める(毎tick反転しない)
        if (!dangerActive) {
            dangerActive = true;
            strafeDir = awayDirection(threat);
        }

        if (jump.get() && mc.player.isOnGround()) {
            Input.setKeyState(mc.options.jumpKey, true);
        } else {
            restoreKey(mc.options.jumpKey);
        }

        if (strafe.get()) {
            if (strafeDir > 0) {
                Input.setKeyState(mc.options.rightKey, true);
                restoreKey(mc.options.leftKey);
            } else {
                Input.setKeyState(mc.options.leftKey, true);
                restoreKey(mc.options.rightKey);
            }
        } else {
            // 危険の最中に strafe を無効にされたときも、押したままのキーを戻す
            restoreKey(mc.options.leftKey);
            restoreKey(mc.options.rightKey);
        }
    }

    /** 危険範囲内で、推定ダメージが min-damage 以上のクリスタルのうち、最も危険なもの。 */
    private EndCrystalEntity findThreat() {
        double rangeSq = dangerRange.get() * dangerRange.get();
        EndCrystalEntity worst = null;
        double worstDamage = 0;

        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof EndCrystalEntity crystal)) continue;
            if (!crystal.isAlive()) continue;
            if (mc.player.squaredDistanceTo(crystal) > rangeSq) continue;

            Vec3d explosionPos = new Vec3d(crystal.getX(), crystal.getY(), crystal.getZ());
            double damage = calculateDamage(explosionPos, mc.player);
            if (damage < minDamage.get() || damage <= worstDamage) continue;

            worst = crystal;
            worstDamage = damage;
        }
        return worst;
    }

    /** クリスタルから遠ざかるには、右(1)と左(-1)のどちらへ動くべきか。 */
    private int awayDirection(EndCrystalEntity crystal) {
        double awayX = mc.player.getX() - crystal.getX();
        double awayZ = mc.player.getZ() - crystal.getZ();

        // プレイヤーの右向きのベクトル(yaw=0 で +Z を向くとき、右は -X)
        double yawRad = Math.toRadians(mc.player.getYaw());
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);

        return (awayX * rightX + awayZ * rightZ) >= 0 ? 1 : -1;
    }

    /** ジャンプと左右のキーを、キーボードの実際の押下状態に戻す。 */
    private void restoreKeys() {
        if (mc.options == null) return;
        restoreKey(mc.options.jumpKey);
        restoreKey(mc.options.leftKey);
        restoreKey(mc.options.rightKey);
    }

    private void restoreKey(net.minecraft.client.option.KeyBinding key) {
        Input.setKeyState(key, Input.isPressed(key));
    }

    // ---- 爆発ダメージの推定(CrystalAuraPlus と同じ式) ----
    private double calculateDamage(Vec3d explosionPos, Entity entity) {
        Box box = entity.getBoundingBox();
        Vec3d center = box.getCenter();

        Vec3d[] points = {
            center,
            new Vec3d(box.minX, box.minY, box.minZ),
            new Vec3d(box.minX, box.minY, box.maxZ),
            new Vec3d(box.minX, box.maxY, box.minZ),
            new Vec3d(box.minX, box.maxY, box.maxZ),
            new Vec3d(box.maxX, box.minY, box.minZ),
            new Vec3d(box.maxX, box.maxY, box.maxZ)
        };

        // 爆発が届かない距離なら、遮蔽の判定(レイキャスト)をする前に、打ち切る
        double distanceRatio = explosionPos.distanceTo(center) / (CRYSTAL_POWER * 2.0);
        if (distanceRatio > 1.0) return 0;

        int visible = 0;
        for (Vec3d p : points) {
            if (hasLineOfSight(explosionPos, p)) visible++;
        }
        double exposure = (double) visible / points.length;

        double impact = (1.0 - distanceRatio) * exposure;
        double damage = (impact * impact + impact) / 2.0 * 7.0 * CRYSTAL_POWER + 1.0;

        if (entity instanceof LivingEntity living) {
            double armor = living.getArmor();
            double reduction = Math.min(20.0, Math.max(armor / 5.0, armor - damage / 2.0));
            damage *= 1.0 - reduction / 25.0;
        }
        return Math.max(0, damage);
    }

    private boolean hasLineOfSight(Vec3d from, Vec3d to) {
        var hit = mc.world.raycast(new RaycastContext(
            from, to,
            RaycastContext.ShapeType.COLLIDER,
            RaycastContext.FluidHandling.NONE,
            mc.player));
        return hit.getType() == HitResult.Type.MISS
            || hit.getPos().distanceTo(from) >= from.distanceTo(to) - 0.1;
    }
}
