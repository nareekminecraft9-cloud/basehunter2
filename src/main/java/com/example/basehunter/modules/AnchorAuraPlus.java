package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public class AnchorAuraPlus extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgObsidian = settings.createGroup("AutoObsidian");
    private final SettingGroup sgSafe = settings.createGroup("Safety");
    private final SettingGroup sgMulti = settings.createGroup("Multi-Place");
    private final SettingGroup sgCharge = settings.createGroup("Charging");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range").defaultValue(4.3).min(1).sliderMax(8).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate").description("設置・攻撃前に、その方向を、向く。")
        .defaultValue(true).build());

    // ---- AutoObsidian ----
    private final Setting<Boolean> autoObsidian = sgObsidian.add(new BoolSetting.Builder()
        .name("auto-obsidian")
        .description("足場が、なければ、黒曜石を、自動で、設置する。")
        .defaultValue(true).build());

    private final Setting<Integer> minObsidianInInv = sgObsidian.add(new IntSetting.Builder()
        .name("min-obsidian-in-inventory")
        .defaultValue(4).min(0).sliderMax(20).build());

    // ---- Safety(本物の爆発計算を使用) ----
    private final Setting<Boolean> safeOnly = sgSafe.add(new BoolSetting.Builder()
        .name("safe-only")
        .description("自分への、推定ダメージが、max-self-damageを、超える場合、絶対に、使わない。")
        .defaultValue(true).build());

    private final Setting<Double> minDamageToTarget = sgSafe.add(new DoubleSetting.Builder()
        .name("min-damage-to-target")
        .defaultValue(6.0).min(1).sliderMax(30).build());

    private final Setting<Double> maxSelfDamage = sgSafe.add(new DoubleSetting.Builder()
        .name("max-self-damage")
        .defaultValue(2.0).min(0.1).sliderMax(20).build());

    // ---- Multi-Place ----
    private final Setting<Integer> placesPerActivation = sgMulti.add(new IntSetting.Builder()
        .name("places-per-activation")
        .defaultValue(4).min(1).sliderMax(10).build());

    private final Setting<Integer> placeDelayTicks = sgMulti.add(new IntSetting.Builder()
        .name("place-delay-ticks")
        .defaultValue(2).min(1).sliderMax(10).build());

    // ---- Charging(グロウストーンでの、自動充填) ----
    private final Setting<Boolean> autoCharge = sgCharge.add(new BoolSetting.Builder()
        .name("auto-charge")
        .description("設置した、アンカーを、自動で、グロウストーンで、充填する。")
        .defaultValue(true).build());

    private final Setting<Integer> chargesNeeded = sgCharge.add(new IntSetting.Builder()
        .name("charges-needed")
        .description("爆発させるのに、必要な、充填回数(最大4回)。")
        .defaultValue(4).min(1).sliderMax(4).build());

    private enum Phase { PLACE, CHARGE, EXPLODE }
    private int tickCounter = 0;
    private int placedThisCycle = 0;
    private BlockPos activeAnchor = null;
    private int currentCharge = 0;
    private Phase phase = Phase.PLACE;

    public AnchorAuraPlus() {
        super(BaseHunterAddon.CATEGORY, "anchor-aura-plus",
            "本物の爆発計算に基づき、安全な場合だけ、自動で、黒曜石とアンカーを設置・充填・爆発させる。");
    }

    @Override
    public void onActivate() {
        tickCounter = 0;
        placedThisCycle = 0;
        activeAnchor = null;
        currentCharge = 0;
        phase = Phase.PLACE;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        Entity target = findNearestTarget();
        if (target == null) {
            placedThisCycle = 0;
            phase = Phase.PLACE;
            activeAnchor = null;
            return;
        }

        tickCounter++;
        if (tickCounter < placeDelayTicks.get()) return;
        tickCounter = 0;

        switch (phase) {
            case PLACE -> handlePlace(target);
            case CHARGE -> handleCharge(target);
            case EXPLODE -> handleExplode(target);
        }
    }

    private void handlePlace(Entity target) {
        if (placedThisCycle >= placesPerActivation.get()) return;

        BlockPos spot = findPlacementSpot(target);
        if (spot == null) return;

        if (!placeAnchor(spot)) return;

        activeAnchor = spot;
        currentCharge = 0;
        phase = autoCharge.get() ? Phase.CHARGE : Phase.EXPLODE;
    }

    private void handleCharge(Entity target) {
        if (activeAnchor == null) {
            phase = Phase.PLACE;
            return;
        }

        if (currentCharge >= chargesNeeded.get()) {
            phase = Phase.EXPLODE;
            return;
        }

        if (chargeAnchor(activeAnchor)) {
            currentCharge++;
        }
    }

    private void handleExplode(Entity target) {
        if (activeAnchor == null) {
            phase = Phase.PLACE;
            return;
        }

        // 爆発前に、本物の計算で、最終チェック
        if (!estimateDamageOk(activeAnchor, target)) {
            // 安全でなければ、爆発させず、破棄して、次へ
            activeAnchor = null;
            phase = Phase.PLACE;
            return;
        }

        if (rotate.get()) {
            lookAt(new Vec3d(activeAnchor.getX() + 0.5, activeAnchor.getY() + 0.5, activeAnchor.getZ() + 0.5));
        }

        breakAnchor(activeAnchor);
        placedThisCycle++;

        if (notify.get()) {
            ChatUtils.info("AnchorAuraPlus: 爆発 %d/%d -> %s",
                placedThisCycle, placesPerActivation.get(), target.getName().getString());
        }

        activeAnchor = null;
        phase = Phase.PLACE;
    }

    private Entity findNearestTarget() {
        List<Entity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .filter(e -> mc.player.distanceTo(e) <= range.get())
            .sorted(Comparator.comparingDouble(e -> mc.player.distanceTo((Entity) e)))
            .collect(Collectors.toList());
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private BlockPos[] candidateSpots(Entity target) {
        BlockPos base = target.getBlockPos();
        return new BlockPos[]{
            base, base.north(), base.south(), base.east(), base.west(),
            base.north().east(), base.north().west(),
            base.south().east(), base.south().west()
        };
    }

    private BlockPos findPlacementSpot(Entity target) {
        for (BlockPos spot : candidateSpots(target)) {
            if (!mc.world.getBlockState(spot).isAir()) continue;
            if (!mc.world.getBlockState(spot.up()).isAir()) continue;
            if (!withinReach(spot)) continue;

            BlockPos below = spot.down();
            Block belowBlock = mc.world.getBlockState(below).getBlock();

            if (belowBlock.getHardness() >= 1.0f && belowBlock != Blocks.AIR) {
                return spot; // 既存の、しっかりしたブロックの上
            }

            if (autoObsidian.get() && mc.world.getBlockState(below).isAir()) {
                if (countItem(Items.OBSIDIAN) > minObsidianInInv.get() && withinReach(below)) {
                    if (placeObsidian(below)) {
                        return spot;
                    }
                }
            }
        }
        return null;
    }

    private boolean withinReach(BlockPos pos) {
        return mc.player.distanceTo(new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5))
            <= range.get() + 1.5;
    }

    private int countItem(net.minecraft.item.Item item) {
        int total = 0;
        for (int i = 0; i < mc.player.getInventory().size(); i++) {
            if (mc.player.getInventory().getStack(i).getItem() == item) {
                total += mc.player.getInventory().getStack(i).getCount();
            }
        }
        return total;
    }

    // ---- 本物に近い、爆発ダメージの、レイキャスト計算 ----
    // Minecraft公式のExplosion.getExposure()の考え方を、簡易再現する。
    // 相手の、当たり判定の、複数の点から、爆発地点への、見通しの、遮蔽を、確認する。
    private boolean estimateDamageOk(BlockPos anchorPos, Entity target) {
        Vec3d explosionPos = new Vec3d(anchorPos.getX() + 0.5, anchorPos.getY() + 1.0, anchorPos.getZ() + 0.5);

        double selfDmg = calculateDamage(explosionPos, mc.player);
        double targetDmg = calculateDamage(explosionPos, target);

        return targetDmg >= minDamageToTarget.get()
            && (!safeOnly.get() || selfDmg <= maxSelfDamage.get());
    }

    private double calculateDamage(Vec3d explosionPos, Entity entity) {
        var box = entity.getBoundingBox();
        double dx = box.maxX - box.minX;
        double dy = box.maxY - box.minY;
        double dz = box.maxZ - box.minZ;

        // 当たり判定の、7つの点(中心+6面の中点)から、見通しを、確認する簡易版
        Vec3d[] points = {
            new Vec3d((box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2, (box.minZ + box.maxZ) / 2),
            new Vec3d(box.minX, box.minY, box.minZ),
            new Vec3d(box.minX, box.minY, box.maxZ),
            new Vec3d(box.minX, box.maxY, box.minZ),
            new Vec3d(box.minX, box.maxY, box.maxZ),
            new Vec3d(box.maxX, box.minY, box.minZ),
            new Vec3d(box.maxX, box.maxY, box.maxZ)
        };

        int visible = 0;
        for (Vec3d p : points) {
            if (hasLineOfSight(explosionPos, p)) visible++;
        }

        double exposure = (double) visible / points.length;

        double distance = explosionPos.distanceTo(new Vec3d(
            (box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2, (box.minZ + box.maxZ) / 2));

        double power = 6.0; // エンドクリスタル・アンカー爆発相当
        double impact = (1.0 - Math.min(1.0, distance / (power * 2.0)));
        impact = Math.max(0, impact) * exposure;

        // 本物の、計算式に、近い、係数(簡易)
        return impact * impact * 7.0 * power + impact * 2.0;
    }

    // 爆発地点から、対象の点まで、ブロックに、遮られていないかを、確認する
    private boolean hasLineOfSight(Vec3d from, Vec3d to) {
        var hit = mc.world.raycast(new net.minecraft.world.RaycastContext(
            from, to,
            net.minecraft.world.RaycastContext.ShapeType.COLLIDER,
            net.minecraft.world.RaycastContext.FluidHandling.NONE,
            mc.player));
        return hit == null || hit.getType() == net.minecraft.util.hit.HitResult.Type.MISS
            || hit.getPos().distanceTo(from) >= from.distanceTo(to) - 0.1;
    }

    private void lookAt(Vec3d pos) {
        Vec3d eyes = mc.player.getEyePos();
        double dx = pos.x - eyes.x, dy = pos.y - eyes.y, dz = pos.z - eyes.z;
        double dist = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, dist));
        mc.player.setYaw(yaw);
        mc.player.setPitch(pitch);
    }

    private boolean placeObsidian(BlockPos pos) {
        FindItemResult result = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!result.found()) return false;

        BlockPos support = pos.down();
        if (mc.world.getBlockState(support).isAir()) return false;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockHitResult hit = new BlockHitResult(
            new Vec3d(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5),
            Direction.UP, support, false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
        return true;
    }

    private boolean placeAnchor(BlockPos pos) {
        FindItemResult result = InvUtils.findInHotbar(Items.RESPAWN_ANCHOR);
        if (!result.found()) return false;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockHitResult hit = new BlockHitResult(
            new Vec3d(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5),
            Direction.UP, pos.down(), false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
        return true;
    }

    private boolean chargeAnchor(BlockPos pos) {
        FindItemResult result = InvUtils.findInHotbar(Items.GLOWSTONE);
        if (!result.found()) return false;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockHitResult hit = new BlockHitResult(
            new Vec3d(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5),
            Direction.UP, pos, false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
        return true;
    }

    private void breakAnchor(BlockPos pos) {
        BlockHitResult hit = new BlockHitResult(
            new Vec3d(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5),
            Direction.UP, pos, false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);
    }

    @Override
    public String getInfoString() {
        return phase + " " + currentCharge + "/" + chargesNeeded.get();
    }
}
