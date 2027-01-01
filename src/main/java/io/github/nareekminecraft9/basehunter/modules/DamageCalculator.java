package io.github.nareekminecraft9.basehunter.utils;

import java.util.HashMap;
import java.util.Map;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Difficulty;
import net.minecraft.world.World;

/**
 * 爆発・アンカーダメージの推定および tick 内キャッシュ。
 * 防具値、防具強度(toughness)、軽減系エンチャント、耐性、難易度、吸収、トーテム有無を反映する。
 */
public final class DamageCalculator {
    private static final Map<Long, Double> CRYSTAL_CACHE = new HashMap<>();
    private static final Map<Long, Double> ANCHOR_CACHE = new HashMap<>();
    private static long cacheTick = Long.MIN_VALUE;
    private static int cacheDimensionHash = 0;

    private DamageCalculator() {
    }

    public static void beginTick(World world) {
        if (world == null) {
            CRYSTAL_CACHE.clear();
            ANCHOR_CACHE.clear();
            cacheTick = Long.MIN_VALUE;
            return;
        }
        long tick = world.getTime();
        int dimHash = world.getRegistryKey().hashCode();
        if (tick != cacheTick || dimHash != cacheDimensionHash) {
            CRYSTAL_CACHE.clear();
            ANCHOR_CACHE.clear();
            cacheTick = tick;
            cacheDimensionHash = dimHash;
        }
    }

    public static double crystalDamage(MinecraftClient mc, LivingEntity target, Vec3d explosionPos) {
        if (mc == null || mc.world == null || target == null || explosionPos == null) return 0.0;
        beginTick(mc.world);
        long key = cacheKey(target, explosionPos, 6.0);
        Double cached = CRYSTAL_CACHE.get(key);
        if (cached != null) return cached;

        double dmg = computeExplosionDamage(mc.world, target, explosionPos, 12.0, true);
        CRYSTAL_CACHE.put(key, dmg);
        return dmg;
    }

    public static double anchorDamage(MinecraftClient mc, LivingEntity target, BlockPos anchorPos) {
        if (mc == null || mc.world == null || target == null || anchorPos == null) return 0.0;
        beginTick(mc.world);
        Vec3d center = new Vec3d(anchorPos.getX() + 0.5, anchorPos.getY() + 0.5, anchorPos.getZ() + 0.5);
        long key = cacheKey(target, center, 5.0);
        Double cached = ANCHOR_CACHE.get(key);
        if (cached != null) return cached;

        double dmg = computeExplosionDamage(mc.world, target, center, 10.0, false);
        ANCHOR_CACHE.put(key, dmg);
        return dmg;
    }

    public static boolean hasTotemAvailable(PlayerEntity player) {
        if (player == null) return false;
        if (player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) return true;
        if (player.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING)) return true;
        return InvUtils.find(Items.TOTEM_OF_UNDYING).found();
    }

    public static boolean isLethalToSelf(PlayerEntity self, double damage) {
        if (self == null) return true;
        double effectiveHp = self.getHealth() + self.getAbsorptionAmount();
        boolean hasTotem = hasTotemAvailable(self);
        if (hasTotem) {
            return damage >= effectiveHp + 18.0;
        }
        return damage >= effectiveHp - 0.5;
    }

    public static double exposure(World world, Vec3d source, Entity entity) {
        Box box = entity.getBoundingBox();
        double dx = box.maxX - box.minX;
        double dy = box.maxY - box.minY;
        double dz = box.maxZ - box.minZ;
        if (dx <= 0.0 || dy <= 0.0 || dz <= 0.0) return 0.0;

        double stepX = 1.0 / (dx * 2.0 + 1.0);
        double stepY = 1.0 / (dy * 2.0 + 1.0);
        double stepZ = 1.0 / (dz * 2.0 + 1.0);
        double offX = (1.0 - stepX * Math.floor(1.0 / stepX)) * 0.5;
        double offZ = (1.0 - stepZ * Math.floor(1.0 / stepZ)) * 0.5;

        int rays = 0;
        int hits = 0;
        for (double fx = 0.0; fx <= 1.0; fx += stepX) {
            for (double fy = 0.0; fy <= 1.0; fy += stepY) {
                for (double fz = 0.0; fz <= 1.0; fz += stepZ) {
                    double x = box.minX + dx * fx + offX;
                    double y = box.minY + dy * fy;
                    double z = box.minZ + dz * fz + offZ;
                    Vec3d sample = new Vec3d(x, y, z);
                    if (!isOccluded(world, source, sample)) {
                        hits++;
                    }
                    rays++;
                }
            }
        }
        return rays == 0 ? 0.0 : (double) hits / (double) rays;
    }

    private static boolean isOccluded(World world, Vec3d start, Vec3d end) {
        Vec3d delta = end.subtract(start);
        double len = delta.length();
        if (len < 1.0e-4) return false;
        int steps = Math.min(32, Math.max(2, (int) Math.ceil(len * 3.0)));
        for (int i = 1; i < steps; i++) {
            double t = (double) i / (double) steps;
            double x = start.x + delta.x * t;
            double y = start.y + delta.y * t;
            double z = start.z + delta.z * t;
            BlockPos pos = BlockPos.ofFloored(x, y, z);
            BlockState state = world.getBlockState(pos);
            if (!state.isAir() && !state.isOf(Blocks.OBSIDIAN) && !state.isOf(Blocks.BEDROCK)
                && state.isFullCube(world, pos)) {
                return true;
            }
        }
        return false;
    }

    private static double computeExplosionDamage(
        World world,
        LivingEntity target,
        Vec3d explosionPos,
        double power,
        boolean isCrystal
    ) {
        if (target.isInvulnerable()) return 0.0;
        double maxDist = power;
        double dist = Math.sqrt(target.squaredDistanceTo(explosionPos.x, explosionPos.y, explosionPos.z));
        if (dist > maxDist) return 0.0;

        double expFactor = (1.0 - dist / maxDist) * exposure(world, explosionPos, target);
        if (expFactor <= 0.0) return 0.0;

        double raw = (expFactor * expFactor + expFactor) / 2.0 * 7.0 * power + 1.0;
        raw = applyDifficultyScaling(world, raw, isCrystal);

        double armor = target.getArmor();
        double toughness = getAttributeValue(target, EntityAttributes.ARMOR_TOUGHNESS, 0.0);
        double afterArmor = applyArmorReduction(raw, armor, toughness);

        double epf = computeBlastProtectionEpf(world, target);
        double afterEnch = afterArmor * (1.0 - Math.min(20.0, epf) / 25.0);

        var resistance = target.getStatusEffect(StatusEffects.RESISTANCE);
        if (resistance != null) {
            int amp = resistance.getAmplifier() + 1;
            afterEnch = Math.max(0.0, afterEnch * (1.0 - 0.2 * amp));
        }

        return Math.max(0.0, afterEnch);
    }

    private static double applyDifficultyScaling(World world, double damage, boolean isCrystal) {
        Difficulty diff = world.getDifficulty();
        if (!isCrystal) {
            return switch (diff) {
                case PEACEFUL -> 0.0;
                case EASY -> Math.min(damage / 2.0 + 1.0, damage);
                case NORMAL -> damage;
                case HARD -> damage * 1.5;
            };
        }
        return switch (diff) {
            case PEACEFUL -> 0.0;
            case EASY -> Math.min(damage * 0.5 + 1.0, damage);
            case NORMAL -> damage;
            case HARD -> damage * 1.5;
        };
    }

    private static double applyArmorReduction(double damage, double armor, double toughness) {
        double v = 2.0 + toughness / 4.0;
        double clampedArmor = Math.min(20.0, Math.max(armor / 5.0, armor - damage / v));
        return damage * (1.0 - clampedArmor / 25.0);
    }

    private static double computeBlastProtectionEpf(World world, LivingEntity target) {
        var registryOpt = world.getRegistryManager().getOptional(RegistryKeys.ENCHANTMENT);
        if (registryOpt.isEmpty()) return 0.0;
        var registry = registryOpt.get();
        RegistryEntry<Enchantment> blastEntry = registry.getEntry(Enchantments.BLAST_PROTECTION.getValue()).orElse(null);
        RegistryEntry<Enchantment> protEntry = registry.getEntry(Enchantments.PROTECTION.getValue()).orElse(null);

        int total = 0;
        for (ItemStack stack : target.getArmorItems()) {
            if (stack == null || stack.isEmpty()) continue;
            if (blastEntry != null) {
                total += EnchantmentHelper.getLevel(blastEntry, stack) * 2;
            }
            if (protEntry != null) {
                total += EnchantmentHelper.getLevel(protEntry, stack);
            }
        }
        return total;
    }

    private static double getAttributeValue(LivingEntity entity, RegistryEntry<net.minecraft.entity.attribute.EntityAttribute> attr, double fallback) {
        var inst = entity.getAttributeInstance(attr);
        return inst != null ? inst.getValue() : fallback;
    }

    private static long cacheKey(LivingEntity target, Vec3d pos, double radius) {
        long h = 17L;
        h = h * 31L + target.getId();
        h = h * 31L + BlockPos.ofFloored(pos.x, pos.y, pos.z).asLong();
        h = h * 31L + Double.doubleToLongBits(radius);
        return h;
    }
}
