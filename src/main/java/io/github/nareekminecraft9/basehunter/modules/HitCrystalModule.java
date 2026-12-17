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
import net.minecraft.item.Item;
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

public class HitCrystalModule extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgAim = settings.createGroup("Aim-Sync");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range").defaultValue(3.0).min(1).sliderMax(6).build());

    private final Setting<Double> airborneThreshold = sgGeneral.add(new DoubleSetting.Builder()
        .name("airborne-velocity-threshold")
        .description("相手の、上向きの速度が、これを超えたら「浮いている」と判定する。")
        .defaultValue(0.15).min(0.01).sliderMax(1.0).build());

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify").defaultValue(true).build());

    // ---- Aim-Sync(AimAssist/WTapとの、連携) ----
    private final Setting<Boolean> requireAimLock = sgAim.add(new BoolSetting.Builder()
        .name("require-aim-lock")
        .description("照準が、相手に、合っているときだけ、剣で殴る(AimAssistと、連携)。")
        .defaultValue(true).build());

    private final Setting<Double> aimToleranceDegrees = sgAim.add(new DoubleSetting.Builder()
        .name("aim-tolerance-degrees")
        .defaultValue(15.0).min(1).sliderMax(90).build());

    private final Setting<Boolean> crystalIgnoresAim = sgAim.add(new BoolSetting.Builder()
        .name("crystal-ignores-aim")
        .description("クリスタル設置は、照準に、関係なく、浮いた瞬間、即座に行う(爆発判定は、視点に、依存しないため)。")
        .defaultValue(true).build());

    public HitCrystalModule() {
        super(BaseHunterAddon.CATEGORY, "hit-crystal",
            "照準が合ったら剣で殴り、浮いた瞬間にクリスタルを設置して爆発させる。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        PlayerEntity target = findNearestTarget();
        if (target == null) return;

        boolean airborne = target.getVelocity().y > airborneThreshold.get();
        BlockPos obsidianSpot = findNearbyObsidianTop(target);

        if (airborne && obsidianSpot != null) {
            // クリスタル設置は、見た目の、照準より、タイミングが、重要なため、
            // crystal-ignores-aimがONなら、エイムの、判定を、スキップする
            if (crystalIgnoresAim.get() || isAimedAt(target)) {
                placeCrystal(obsidianSpot);
                if (notify.get()) {
                    ChatUtils.info("HitCrystal: 浮いた瞬間を検知 -> クリスタル設置");
                }
            }
        } else if (mc.player.distanceTo(target) <= range.get()) {
            // 剣での、近接攻撃は、照準が、合っているときだけ
            if (!requireAimLock.get() || isAimedAt(target)) {
                switchToSword();
                mc.interactionManager.attackEntity(mc.player, target);
                mc.player.swingHand(Hand.MAIN_HAND);
            }
        }
    }

    private PlayerEntity findNearestTarget() {
        List<PlayerEntity> candidates = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .filter(e -> e instanceof PlayerEntity && e != mc.player)
            .map(e -> (PlayerEntity) e)
            .filter(p -> mc.player.distanceTo(p) <= range.get() + 3)
            .sorted(Comparator.comparingDouble(p -> mc.player.distanceTo((Entity) p)))
            .collect(Collectors.toList());
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    // 自分の、今の、視線の、向きと、相手への、方向の、角度差を、計算する(WTapと同じロジック)
    private boolean isAimedAt(PlayerEntity target) {
        Vec3d eyes = mc.player.getEyePos();
        Vec3d targetPos = target.getBoundingBox().getCenter();

        double dx = targetPos.x - eyes.x;
        double dy = targetPos.y - eyes.y;
        double dz = targetPos.z - eyes.z;
        double horizontalDist = Math.sqrt(dx * dx + dz * dz);

        float desiredYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        float desiredPitch = (float) -Math.toDegrees(Math.atan2(dy, horizontalDist));

        float yawDiff = wrapDegrees(desiredYaw - mc.player.getYaw());
        float pitchDiff = desiredPitch - mc.player.getPitch();

        double angleDiff = Math.sqrt(yawDiff * yawDiff + pitchDiff * pitchDiff);
        return angleDiff <= aimToleranceDegrees.get();
    }

    private float wrapDegrees(float deg) {
        deg = deg % 360f;
        if (deg >= 180f) deg -= 360f;
        if (deg < -180f) deg += 360f;
        return deg;
    }

    private BlockPos findNearbyObsidianTop(PlayerEntity target) {
        BlockPos base = target.getBlockPos();
        BlockPos[] candidates = {
            base, base.north(), base.south(), base.east(), base.west()
        };

        for (BlockPos spot : candidates) {
            BlockPos below = spot.down();
            Block belowBlock = mc.world.getBlockState(below).getBlock();

            boolean isObsidianLike = belowBlock == Blocks.OBSIDIAN || belowBlock == Blocks.CRYING_OBSIDIAN
                || belowBlock == Blocks.BEDROCK || belowBlock == Blocks.RESPAWN_ANCHOR;

            if (isObsidianLike && mc.world.getBlockState(spot).isAir()
                && mc.player.getEyePos().distanceTo(new Vec3d(spot.getX() + 0.5, spot.getY() + 0.5, spot.getZ() + 0.5)) <= range.get() + 2) {
                return spot;
            }
        }
        return null;
    }

    private void switchToSword() {
        Item[] swords = {
            Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
            Items.STONE_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD
        };
        for (Item sword : swords) {
            FindItemResult result = InvUtils.findInHotbar(sword);
            if (result.found()) {
                InvUtils.swap(result.slot(), false);
                return;
            }
        }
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
}
