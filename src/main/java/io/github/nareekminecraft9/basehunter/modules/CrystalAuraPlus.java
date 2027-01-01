package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import io.github.nareekminecraft9.basehunter.utils.CombatArbitrator;
import io.github.nareekminecraft9.basehunter.utils.DamageCalculator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

public class CrystalAuraPlus extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgPlace = settings.createGroup("設置");
    private final SettingGroup sgBreak = settings.createGroup("破壊");
    private final SettingGroup sgSafety = settings.createGroup("安全");

    // 既存設定名・デフォルト値は変更しない
    private final Setting<Double> targetRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("target-range")
        .description("ターゲット探索範囲")
        .defaultValue(6.0)
        .range(1.0, 10.0)
        .build()
    );

    private final Setting<Double> minDamage = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-damage")
        .description("最低対象ダメージ")
        .defaultValue(6.0)
        .range(0.0, 36.0)
        .build()
    );

    private final Setting<Double> maxSelfDamage = sgSafety.add(new DoubleSetting.Builder()
        .name("max-self-damage")
        .description("許容する最大自己ダメージ")
        .defaultValue(8.0)
        .range(0.0, 36.0)
        .build()
    );

    private final Setting<Boolean> autoPlace = sgPlace.add(new BoolSetting.Builder()
        .name("auto-place")
        .description("クリスタルを自動設置する")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> autoObsidian = sgPlace.add(new BoolSetting.Builder()
        .name("auto-obsidian")
        .description("設置床として黒曜石を自動設置する")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> placeDelay = sgPlace.add(new IntSetting.Builder()
        .name("place-delay")
        .description("設置間隔(tick)")
        .defaultValue(1)
        .range(0, 20)
        .build()
    );

    private final Setting<Boolean> autoBreak = sgBreak.add(new BoolSetting.Builder()
        .name("auto-break")
        .description("クリスタルを自動破壊する")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> breakDelay = sgBreak.add(new IntSetting.Builder()
        .name("break-delay")
        .description("破壊間隔(tick)")
        .defaultValue(1)
        .range(0, 20)
        .build()
    );

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate")
        .description("設置・破壊時に回転する")
        .defaultValue(true)
        .build()
    );

    // 新規設定（kebab-case、説明は日本語）
    private final Setting<Boolean> pingAdaptiveTempo = sgGeneral.add(new BoolSetting.Builder()
        .name("ping-adaptive-tempo")
        .description("ピングに応じて設置・破壊間隔を自動調整する")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> antiWeaknessSwap = sgBreak.add(new BoolSetting.Builder()
        .name("anti-weakness-swap")
        .description("弱体化エフェクト中にクリスタル破壊用の道具へ持ち替える")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> lethalPriority = sgGeneral.add(new BoolSetting.Builder()
        .name("lethal-priority")
        .description("体力が低い相手を倒せる位置を最優先する")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> strictNoTotemSafety = sgSafety.add(new BoolSetting.Builder()
        .name("strict-no-totem-safety")
        .description("トーテム未所持時の自己ダメージ制限を厳格化する")
        .defaultValue(true)
        .build()
    );

    private int placeTimer = 0;
    private int breakTimer = 0;

    private record Candidate(BlockPos basePos, Vec3d crystalPos, double targetDmg, double selfDmg, double score, boolean lethal, boolean needsObsidian) {
    }

    public CrystalAuraPlus() {
        super(BaseHunterAddon.CATEGORY, "CrystalAuraPlus", "高精度ダメージ計算と調停を備えたCPvPモジュール");
    }

    @Override
    public void onActivate() {
        placeTimer = 0;
        breakTimer = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null) return;
        CombatArbitrator.beginTick(mc);
        DamageCalculator.beginTick(mc.world);

        if (placeTimer > 0) placeTimer--;
        if (breakTimer > 0) breakTimer--;

        int ping = PlayerUtils.getPing();
        int effectiveBreakDelay = computeEffectiveDelay(breakDelay.get(), ping, true);
        int effectivePlaceDelay = computeEffectiveDelay(placeDelay.get(), ping, false);

        PlayerEntity target = findBestTarget();
        if (target == null) return;

        if (autoBreak.get() && breakTimer <= 0) {
            EndCrystalEntity bestCrystal = findBestCrystalToBreak(target);
            if (bestCrystal != null) {
                breakCrystal(bestCrystal, effectiveBreakDelay);
            }
        }

        if (autoPlace.get() && placeTimer <= 0) {
            Candidate best = findBestPlacement(target);
            if (best != null) {
                placeCrystal(best, effectivePlaceDelay);
            }
        }
    }

    private int computeEffectiveDelay(int baseDelay, int ping, boolean isBreak) {
        if (!pingAdaptiveTempo.get()) return Math.max(0, baseDelay);
        int pingTicks = Math.max(0, ping / 50);
        if (isBreak) {
            return Math.max(0, Math.min(baseDelay, pingTicks > 3 ? 1 : baseDelay));
        }
        return Math.max(0, Math.max(baseDelay, pingTicks > 4 ? 1 : 0));
    }

    private PlayerEntity findBestTarget() {
        double maxDistSq = targetRange.get() * targetRange.get();
        PlayerEntity best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PlayerEntity player : mc.world.getPlayers()) {
            if (player == mc.player) continue;
            if (!player.isAlive() || player.isSpectator()) continue;
            if (Friends.get().isFriend(player)) continue;
            double dSq = mc.player.squaredDistanceTo(player.getX(), player.getY(), player.getZ());
            if (dSq > maxDistSq) continue;
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = player;
            }
        }
        return best;
    }

    private EndCrystalEntity findBestCrystalToBreak(PlayerEntity target) {
        double reachSq = mc.player.getEntityInteractionRange() * mc.player.getEntityInteractionRange();
        EndCrystalEntity best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof EndCrystalEntity crystal)) continue;
            if (!crystal.isAlive()) continue;
            double dSq = mc.player.squaredDistanceTo(crystal.getX(), crystal.getY(), crystal.getZ());
            if (dSq > reachSq) continue;

            Vec3d pos = new Vec3d(crystal.getX(), crystal.getY(), crystal.getZ());
            double tDmg = DamageCalculator.crystalDamage(mc, target, pos);
            double sDmg = DamageCalculator.crystalDamage(mc, mc.player, pos);
            if (!isSafeSelfDamage(sDmg)) continue;
            if (tDmg < minDamage.get() && !isLethal(target, tDmg)) continue;

            double score = tDmg - sDmg * 1.25;
            if (score > bestScore) {
                bestScore = score;
                best = crystal;
            }
        }
        return best;
    }

    private Candidate findBestPlacement(PlayerEntity target) {
        int r = (int) Math.ceil(Math.min(targetRange.get(), mc.player.getBlockInteractionRange()));
        BlockPos origin = mc.player.getBlockPos();
        List<Candidate> candidates = new ArrayList<>();

        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos base = origin.add(dx, dy, dz);
                    if (!canPlaceCrystalOn(base)) continue;

                    BlockState state = mc.world.getBlockState(base);
                    boolean needsObsidian = false;
                    if (!state.isOf(Blocks.OBSIDIAN) && !state.isOf(Blocks.BEDROCK)) {
                        if (!autoObsidian.get() || !state.isReplaceable()) continue;
                        needsObsidian = true;
                    }

                    Vec3d crystalPos = new Vec3d(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
                    double tDmg = DamageCalculator.crystalDamage(mc, target, crystalPos);
                    double sDmg = DamageCalculator.crystalDamage(mc, mc.player, crystalPos);
                    if (!isSafeSelfDamage(sDmg)) continue;

                    boolean lethal = lethalPriority.get() && isLethal(target, tDmg);
                    if (!lethal && tDmg < minDamage.get()) continue;

                    double score = lethal ? (tDmg * 10.0 - sDmg) : (tDmg - sDmg * 1.25);
                    candidates.add(new Candidate(base, crystalPos, tDmg, sDmg, score, lethal, needsObsidian));
                }
            }
        }

        candidates.sort(Comparator.comparingDouble(Candidate::score).reversed());
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private boolean canPlaceCrystalOn(BlockPos base) {
        double reachSq = mc.player.getBlockInteractionRange() * mc.player.getBlockInteractionRange();
        double dSq = mc.player.squaredDistanceTo(base.getX() + 0.5, base.getY() + 0.5, base.getZ() + 0.5);
        if (dSq > reachSq) return false;

        BlockPos up1 = base.up();
        BlockPos up2 = base.up(2);
        if (!mc.world.getBlockState(up1).isAir() || !mc.world.getBlockState(up2).isAir()) return false;

        Box box = new Box(up1.getX(), up1.getY(), up1.getZ(), up1.getX() + 1.0, up1.getY() + 2.0, up1.getZ() + 1.0);
        for (Entity entity : mc.world.getEntities()) {
            if (entity instanceof EndCrystalEntity) continue;
            if (entity.isAlive() && entity.getBoundingBox().intersects(box)) return false;
        }
        return true;
    }

    private boolean isSafeSelfDamage(double selfDmg) {
        if (DamageCalculator.isLethalToSelf(mc.player, selfDmg)) return false;
        double limit = maxSelfDamage.get();
        if (strictNoTotemSafety.get() && !DamageCalculator.hasTotemAvailable(mc.player)) {
            limit = Math.min(limit, Math.max(0.0, (mc.player.getHealth() + mc.player.getAbsorptionAmount()) * 0.45));
        }
        return selfDmg <= limit;
    }

    private boolean isLethal(PlayerEntity target, double damage) {
        double hp = target.getHealth() + target.getAbsorptionAmount();
        return damage >= hp + 0.5;
    }

    private void breakCrystal(EndCrystalEntity crystal, int delay) {
        long reqId = CombatArbitrator.nextRequestId();
        int prevSlot = mc.player.getInventory().getSelectedSlot();
        boolean swappedWeakness = false;

        if (antiWeaknessSwap.get() && mc.player.hasStatusEffect(StatusEffects.WEAKNESS)) {
            FindItemResult tool = InvUtils.findInHotbar(stack ->
                stack.isOf(Items.NETHERITE_SWORD) || stack.isOf(Items.DIAMOND_SWORD)
                    || stack.isOf(Items.NETHERITE_AXE) || stack.isOf(Items.DIAMOND_AXE)
            );
            if (tool.found() && tool.slot() != prevSlot) {
                swappedWeakness = CombatArbitrator.trySwap(mc, name, CombatArbitrator.PRIORITY_BREAK, tool.slot(), true, reqId);
            }
        }

        final boolean didSwap = swappedWeakness;
        Runnable attackAction = () -> {
            if (!crystal.isAlive() || mc.player == null || mc.getNetworkHandler() == null) return;
            mc.getNetworkHandler().sendPacket(PlayerInteractEntityC2SPacket.attack(crystal, mc.player.isSneaking()));
            mc.player.swingHand(Hand.MAIN_HAND);
            breakTimer = delay;
            if (didSwap) {
                CombatArbitrator.releaseSwap(name, reqId);
            }
        };

        if (rotate.get()) {
            float[] angle = Rotations.getRotation(new Vec3d(crystal.getX(), crystal.getY() + 0.5, crystal.getZ()));
            boolean accepted = CombatArbitrator.requestRotate(mc, name, CombatArbitrator.PRIORITY_BREAK, angle[0], angle[1], reqId, attackAction);
            if (!accepted && didSwap) {
                CombatArbitrator.releaseSwap(name, reqId);
            }
        } else {
            attackAction.run();
        }
    }

    private void placeCrystal(Candidate candidate, int delay) {
        long reqId = CombatArbitrator.nextRequestId();

        if (candidate.needsObsidian()) {
            FindItemResult obby = InvUtils.findInHotbar(Items.OBSIDIAN);
            if (!obby.found()) return;
            BlockUtils.place(candidate.basePos(), obby, rotate.get(), CombatArbitrator.PRIORITY_PLACE, true, true);
        }

        FindItemResult crystal = InvUtils.findInHotbar(Items.END_CRYSTAL);
        if (!crystal.found() && !mc.player.getOffHandStack().isOf(Items.END_CRYSTAL)) return;

        Runnable placeAction = () -> {
            if (mc.player == null || mc.world == null) return;
            FindItemResult item = mc.player.getOffHandStack().isOf(Items.END_CRYSTAL)
                ? new FindItemResult(45, 1)
                : InvUtils.findInHotbar(Items.END_CRYSTAL);
            if (!item.found()) return;

            boolean placed = BlockUtils.place(candidate.basePos().up(), item, false, CombatArbitrator.PRIORITY_PLACE, true, true);
            if (placed) {
                placeTimer = delay;
            }
        };

        if (rotate.get()) {
            float[] angle = Rotations.getRotation(candidate.crystalPos());
            CombatArbitrator.requestRotate(mc, name, CombatArbitrator.PRIORITY_PLACE, angle[0], angle[1], reqId, placeAction);
        } else {
            placeAction.run();
        }
    }
}
