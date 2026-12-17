package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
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

public class CrystalAuraPlus extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgObsidian = settings.createGroup("AutoObsidian");
    private final SettingGroup sgMulti = settings.createGroup("Multi-Place");
    private final SettingGroup sgSafety = settings.createGroup("Safety");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range").defaultValue(4.3).min(1).sliderMax(8).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    private final Setting<Boolean> autoObsidian = sgObsidian.add(new BoolSetting.Builder()
        .name("auto-obsidian")
        .description("近くに、黒曜石が、置ける場所が、あれば、自動で、設置する。")
        .defaultValue(true).build());

    private final Setting<Integer> minObsidianInInv = sgObsidian.add(new IntSetting.Builder()
        .name("min-obsidian-in-inventory")
        .defaultValue(4).min(0).sliderMax(20).build());

    private final Setting<Integer> placesPerActivation = sgMulti.add(new IntSetting.Builder()
        .name("places-per-activation")
        .defaultValue(4).min(1).sliderMax(10).build());

    private final Setting<Integer> placeDelayTicks = sgMulti.add(new IntSetting.Builder()
        .name("place-delay-ticks")
        .description("1個、置くごとの、待ち時間(tick)。速さを、優先するなら、1。")
        .defaultValue(1).min(1).sliderMax(10).build());

    private final Setting<Double> minDamage = sgSafety.add(new DoubleSetting.Builder()
        .name("min-damage").defaultValue(6.0).min(1).sliderMax(30).build());

    private final Setting<Double> maxSelfDamage = sgSafety.add(new DoubleSetting.Builder()
        .name("max-self-damage").defaultValue(6.0).min(1).sliderMax(30).build());

    private int tickCounter = 0;
    private int placedThisCycle = 0;

    public CrystalAuraPlus() {
        super(BaseHunterAddon.CATEGORY, "crystal-aura-plus",
            "本物の爆発計算で、自動で黒曜石を設置し、クリスタルを連続で設置する。");
    }

    @Override
    public void onActivate() {
        tickCounter = 0;
        placedThisCycle = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        Entity target = findNearestTarget();
        if (target == null) {
            placedThisCycle = 0;
            return;
        }

        if (placedThisCycle >= placesPerActivation.get()) return;

        tickCounter++;
        if (tickCounter < placeDelayTicks.get()) return;
        tickCounter = 0;

        BlockPos spot = findExistingObsidianSpot(target);

        if (spot == null && autoObsidian.get()) {
            spot = tryPlaceObsidianAndGetSpot(target);
        }

        if (spot == null) return;

        if (!estimateDamageOk(spot, target)) return;

        placeCrystal(spot);
        placedThisCycle++;

        if (notify.get()) {
            ChatUtils.info("CrystalAuraPlus: 設置 %d/%d -> %s",
                placedThisCycle, placesPerActivation.get(), target.getName().getString());
        }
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
        Vec3d vel = target.getVelocity();
        BlockPos predicted = base.add((int) Math.signum(vel.x), 0, (int) Math.signum(vel.z));

        return new BlockPos[]{
            base, predicted,
            base.north(), base.south(), base.east(), base.west(),
            base.north().east(), base.north().west(),
            base.south().east(), base.south().west()
        };
    }

    private BlockPos findExistingObsidianSpot(Entity target) {
        for (BlockPos spot : candidateSpots(target)) {
            BlockPos below = spot.down();
            if (!mc.world.getBlockState(spot).isAir()) continue;
            if (!mc.world.getBlockState(spot.up()).isAir()) continue;

            Block belowBlock = mc.world.getBlockState(below).getBlock();
            if (isValidBase(belowBlock)) {
                if (withinReach(spot)) return spot;
            }
        }
        return null;
    }

    private BlockPos tryPlaceObsidianAndGetSpot(Entity target) {
        FindItemResult obsidian = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!obsidian.found()) return null;

        int totalObsidian = countItem(Items.OBSIDIAN);
        if (totalObsidian <= minObsidianInInv.get()) return null;

        for (BlockPos spot : candidateSpots(target)) {
            BlockPos below = spot.down();

            if (!mc.world.getBlockState(spot).isAir()) continue;
            if (!mc.world.getBlockState(spot.up()).isAir()) continue;
            if (!withinReach(spot)) continue;
            if (!withinReach(below)) continue;

            Block belowBlock = mc.world.getBlockState(below).getBlock();
            if (!belowBlock.equals(Blocks.AIR) && belowBlock.getHardness() >= 1.0f) {
                return spot;
            }

            if (mc.world.getBlockState(below).isAir()) {
                placeObsidian(below);
                return spot;
            }
        }
        return null;
    }

    private boolean isValidBase(Block block) {
        return block == Blocks.OBSIDIAN || block == Blocks.BEDROCK
            || block == Blocks.CRYING_OBSIDIAN || block == Blocks.RESPAWN_ANCHOR
            || block.getHardness() >= 1.0f;
    }

    private boolean withinReach(BlockPos pos) {
        return mc.player.getEyePos().distanceTo(new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5))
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

    // ---- 本物の爆発計算(レイキャストで、遮蔽を確認する) ----
    private boolean estimateDamageOk(BlockPos spot, Entity target) {
        Vec3d explosionPos = new Vec3d(spot.getX() + 0.5, spot.getY() + 1, spot.getZ() + 0.5);

        double selfDmg = calculateDamage(explosionPos, mc.player);
        double targetDmg = calculateDamage(explosionPos, target);

        return targetDmg >= minDamage.get() && selfDmg <= maxSelfDamage.get();
    }

    private double calculateDamage(Vec3d explosionPos, Entity entity) {
        var box = entity.getBoundingBox();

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

        double power = 6.0;
        double impact = (1.0 - Math.min(1.0, distance / (power * 2.0)));
        impact = Math.max(0, impact) * exposure;

        return impact * impact * 7.0 * power + impact * 2.0;
    }

    private boolean hasLineOfSight(Vec3d from, Vec3d to) {
        var hit = mc.world.raycast(new net.minecraft.world.RaycastContext(
            from, to,
            net.minecraft.world.RaycastContext.ShapeType.COLLIDER,
            net.minecraft.world.RaycastContext.FluidHandling.NONE,
            mc.player));
        return hit == null || hit.getType() == net.minecraft.util.hit.HitResult.Type.MISS
            || hit.getPos().distanceTo(from) >= from.distanceTo(to) - 0.1;
    }

    private void placeObsidian(BlockPos pos) {
        FindItemResult result = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!result.found()) return;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockPos support = findSupportFor(pos);
        if (support != null) {
            BlockHitResult hit = new BlockHitResult(
                new Vec3d(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5),
                Direction.UP, support, false);
            mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
            mc.player.swingHand(Hand.MAIN_HAND);
        }

        InvUtils.swap(prevSlot, false);
    }

    private BlockPos findSupportFor(BlockPos pos) {
        BlockPos below = pos.down();
        if (!mc.world.getBlockState(below).isAir()) return below;
        return null;
    }

    private void placeCrystal(BlockPos pos) {
        FindItemResult result = InvUtils.findInHotbar(Items.END_CRYSTAL);
        if (!result.found()) return;

        int prevSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(result.slot(), false);

        BlockHitResult hit = new BlockHitResult(
            new Vec3d(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5),
            Direction.UP, pos.down(), false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);

        InvUtils.swap(prevSlot, false);
    }

    @Override
    public String getInfoString() {
        return placedThisCycle + "/" + placesPerActivation.get();
    }
}
