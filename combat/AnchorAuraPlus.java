package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.DamageUtils;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.RespawnAnchorBlock;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

public class AnchorAuraPlus extends Module {
    /** 回転の優先度。 */
    private static final int ROTATION_PRIORITY = 100;

    /** 設置・爆発の結果を待つ最大tick数。これを過ぎたら失敗として扱う。 */
    private static final int CONFIRM_TIMEOUT_TICKS = 20;

    /** 充填したのに、充填数が変わらないとき、次の充填を待つtick数(過充填・誤爆の防止)。 */
    private static final int CHARGE_CONFIRM_TICKS = 6;

    /** 上限回数まで爆発させた後、次のサイクルを始めるまでの待機tick数。 */
    private static final int CYCLE_COOLDOWN_TICKS = 40;

    /** ダメージ条件を満たさない状態が、これ以上続いたら、そのアンカーを諦める。 */
    private static final int DAMAGE_BLOCK_ABANDON_TICKS = 60;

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

    private final Setting<Boolean> autoObsidian = sgObsidian.add(new BoolSetting.Builder()
        .name("auto-obsidian")
        .description("足場が、なければ、黒曜石を、自動で、設置する。")
        .defaultValue(true).build());

    private final Setting<Integer> minObsidianInInv = sgObsidian.add(new IntSetting.Builder()
        .name("min-obsidian-in-inventory")
        .defaultValue(4).min(0).sliderMax(20).build());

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

    private final Setting<Integer> placesPerActivation = sgMulti.add(new IntSetting.Builder()
        .name("places-per-activation")
        .defaultValue(4).min(1).sliderMax(10).build());

    private final Setting<Integer> placeDelayTicks = sgMulti.add(new IntSetting.Builder()
        .name("place-delay-ticks")
        .defaultValue(2).min(1).sliderMax(10).build());

    private final Setting<Boolean> autoCharge = sgCharge.add(new BoolSetting.Builder()
        .name("auto-charge")
        .description("設置した、アンカーを、自動で、グロウストーンで、充填する。")
        .defaultValue(true).build());

    private final Setting<Integer> chargesNeeded = sgCharge.add(new IntSetting.Builder()
        .name("charges-needed")
        .description("爆発させるのに、必要な、充填回数(最大4回)。")
        .defaultValue(4).min(1).sliderMax(4).build());

    private enum Phase { PLACE, CHARGE, EXPLODE }

    private long ticks = 0;
    private int tickCounter = 0;
    private int placedThisCycle = 0;
    private long cycleResetAt = 0;

    private BlockPos activeAnchor = null;
    private long placeIssuedAt = 0;
    private boolean explodeIssued = false;
    private long explodeIssuedAt = 0;
    private long damageBlockedSince = -1;
    private int chargeIssuedFrom = -1;
    private long chargeIssuedAt = 0;

    private int currentCharge = 0;
    private Phase phase = Phase.PLACE;
    private boolean inNether = false;

    public AnchorAuraPlus() {
        super(BaseHunterAddon.CATEGORY, "anchor-aura-plus",
            "本物の爆発計算に基づき、安全な場合だけ、自動で、黒曜石とアンカーを設置・充填・爆発させる。");
    }

    @Override
    public void onActivate() {
        ticks = 0;
        tickCounter = 0;
        placedThisCycle = 0;
        cycleResetAt = 0;
        clearActive();
        inNether = false;
    }

    private ClientWorld lastWorld = null;

    private void resetWorldState() {
        placedThisCycle = 0;
        tickCounter = 0;
        cycleResetAt = 0;
        clearActive();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        // ワールド(ディメンション)が変わったら、旧ワールドの座標や処理待ちの状態を捨てる
        if (mc.world != lastWorld) {
            lastWorld = mc.world;
            resetWorldState();
        }
        if (mc.player == null || mc.world == null) return;
        ticks++;

        // ネザーではリスポーンアンカーは爆発しない(スポーン地点になるだけ)
        inNether = mc.world.getRegistryKey() == World.NETHER;
        if (inNether) {
            clearActive();
            return;
        }

        // 上限まで爆発させた後は、一定時間たったらサイクルをやり直す
        if (placedThisCycle >= placesPerActivation.get() && ticks >= cycleResetAt) {
            placedThisCycle = 0;
        }

        PlayerEntity target = findNearestTarget();
        if (target == null) {
            placedThisCycle = 0;
            tickCounter = 0;
            clearActive();
            return;
        }

        tickCounter++;
        if (tickCounter < placeDelayTicks.get()) return;
        tickCounter = 0;

        if (activeAnchor == null) {
            handlePlace(target);
        } else {
            handleActive(target);
        }
    }

    private void clearActive() {
        activeAnchor = null;
        explodeIssued = false;
        damageBlockedSince = -1;
        chargeIssuedFrom = -1;
        currentCharge = 0;
        phase = Phase.PLACE;
    }

    // ---------------------------------------------------------------- 設置

    private void handlePlace(PlayerEntity target) {
        phase = Phase.PLACE;
        if (placedThisCycle >= placesPerActivation.get()) return;

        FindItemResult anchorItem = InvUtils.findInHotbar(Items.RESPAWN_ANCHOR);
        if (!anchorItem.found()) return;

        for (BlockPos spot : candidateSpots(target)) {
            if (!isUsableSpot(spot)) continue;
            if (!damageOk(spot, target)) continue;

            // 隣に設置の支えになるブロックがあれば、そのまま置く
            if (BlockUtils.getPlaceSide(spot) != null) {
                if (BlockUtils.place(spot, anchorItem, rotate.get(), ROTATION_PRIORITY, true, true)) {
                    activeAnchor = spot;
                    placeIssuedAt = ticks;
                    explodeIssued = false;
                    damageBlockedSince = -1;
                    chargeIssuedFrom = -1;
                    currentCharge = 0;
                    phase = autoCharge.get() ? Phase.CHARGE : Phase.EXPLODE;
                }
                return;
            }

            // 支えが無ければ、足元に黒曜石を置く(アンカーは、次の判断で置く)
            if (tryPlaceSupport(spot.down())) return;
        }
    }

    private boolean isUsableSpot(BlockPos spot) {
        if (!mc.world.getBlockState(spot).isAir()) return false;
        if (!mc.world.getBlockState(spot.up()).isAir()) return false;
        if (!withinReach(spot)) return false;
        // 置換可能か、エンティティと重なっていないか
        return BlockUtils.canPlaceBlock(spot, true, Blocks.RESPAWN_ANCHOR);
    }

    private boolean tryPlaceSupport(BlockPos below) {
        if (!autoObsidian.get()) return false;
        if (countItem(Items.OBSIDIAN) <= minObsidianInInv.get()) return false;
        if (!withinReach(below)) return false;
        if (!BlockUtils.canPlace(below, true)) return false;
        if (BlockUtils.getPlaceSide(below) == null) return false;

        FindItemResult obsidian = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!obsidian.found()) return false;

        return BlockUtils.place(below, obsidian, rotate.get(), ROTATION_PRIORITY, true, true);
    }

    // ---------------------------------------------------------------- 充填・爆発

    /** 設置済みのアンカーを、ワールドの実際の状態を見て、充填または爆発させる。 */
    private void handleActive(PlayerEntity target) {
        BlockState state = mc.world.getBlockState(activeAnchor);

        if (!state.isOf(Blocks.RESPAWN_ANCHOR)) {
            if (explodeIssued) {
                // 爆発させた後、アンカーが消えた = 爆発成功
                placedThisCycle++;
                if (notify.get()) {
                    ChatUtils.info("AnchorAuraPlus: 爆発 %d/%d -> %s",
                        placedThisCycle, placesPerActivation.get(), target.getName().getString());
                }
                if (placedThisCycle >= placesPerActivation.get()) {
                    cycleResetAt = ticks + CYCLE_COOLDOWN_TICKS;
                }
                clearActive();
            } else if (ticks - placeIssuedAt > CONFIRM_TIMEOUT_TICKS) {
                // 設置が反映されなかった(失敗)
                clearActive();
            }
            // それ以外は、設置の反映待ち
            return;
        }

        int charges = state.get(RespawnAnchorBlock.CHARGES);
        currentCharge = charges;

        if (explodeIssued) {
            // 爆発要求後も、アンカーが残っている。時間切れなら、やり直す
            if (ticks - explodeIssuedAt > CONFIRM_TIMEOUT_TICKS) explodeIssued = false;
            return;
        }

        int needed = Math.min(chargesNeeded.get(), RespawnAnchorBlock.MAX_CHARGES);

        // 充填
        if (autoCharge.get() && charges < needed) {
            // 直前に充填したのに、まだ充填数が変わっていないなら、反映を待つ
            if (chargeIssuedFrom == charges && ticks - chargeIssuedAt < CHARGE_CONFIRM_TICKS) return;

            FindItemResult glowstone = InvUtils.findInHotbar(Items.GLOWSTONE);
            if (glowstone.found()) {
                phase = Phase.CHARGE;
                chargeIssuedFrom = charges;
                chargeIssuedAt = ticks;
                interactAnchor(activeAnchor, glowstone.slot());
                return;
            }
            // グロウストーンが無い。すでに1回以上充填されていれば、そのまま爆発に進む
        }

        // 爆発(充填が1回以上必要)
        if (charges < 1) {
            if (ticks - placeIssuedAt > CONFIRM_TIMEOUT_TICKS) clearActive();
            return;
        }

        phase = Phase.EXPLODE;

        if (!damageOk(activeAnchor, target)) {
            if (damageBlockedSince < 0) {
                damageBlockedSince = ticks;
            } else if (ticks - damageBlockedSince > DAMAGE_BLOCK_ABANDON_TICKS) {
                // 条件を満たさない状態が続くので、このアンカーは諦める
                clearActive();
            }
            return;
        }
        damageBlockedSince = -1;

        // グロウストーンを持ったまま右クリックすると、爆発ではなく充填になってしまう
        int slot = findExplodeSlot();
        if (slot < 0) return;

        explodeIssued = true;
        explodeIssuedAt = ticks;
        interactAnchor(activeAnchor, slot);
    }

    /** 爆発に使うホットバーのスロット。グロウストーン以外のスロットを選ぶ。 */
    private int findExplodeSlot() {
        int selected = mc.player.getInventory().getSelectedSlot();
        if (mc.player.getInventory().getStack(selected).getItem() != Items.GLOWSTONE) return selected;

        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).getItem() != Items.GLOWSTONE) return i;
        }
        return -1;
    }

    /** アンカーの上面を右クリックする。rotate が有効なら、回転パケット送信後に実行される。 */
    private void interactAnchor(BlockPos pos, int slot) {
        Vec3d hitPos = new Vec3d(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
        BlockHitResult hit = new BlockHitResult(hitPos, Direction.UP, pos, false);

        Runnable action = () -> {
            if (mc.player == null || mc.world == null) return;
            if (!mc.world.getBlockState(pos).isOf(Blocks.RESPAWN_ANCHOR)) return;

            InvUtils.swap(slot, true);
            BlockUtils.interact(hit, Hand.MAIN_HAND, true);
            InvUtils.swapBack();
        };

        if (rotate.get()) {
            Rotations.rotate(Rotations.getYaw(hitPos), Rotations.getPitch(hitPos), ROTATION_PRIORITY, action);
        } else {
            action.run();
        }
    }

    // ---------------------------------------------------------------- 判定

    private PlayerEntity findNearestTarget() {
        double rangeSq = range.get() * range.get();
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

    private BlockPos[] candidateSpots(PlayerEntity target) {
        BlockPos base = target.getBlockPos();
        return new BlockPos[]{
            base, base.north(), base.south(), base.east(), base.west(),
            base.north().east(), base.north().west(),
            base.south().east(), base.south().west()
        };
    }

    private boolean withinReach(BlockPos pos) {
        double limit = Math.min(range.get() + 1.5, mc.player.getBlockInteractionRange());
        return mc.player.getEyePos().distanceTo(Vec3d.ofCenter(pos)) <= limit;
    }

    private int countItem(Item item) {
        int total = 0;
        for (int i = 0; i < mc.player.getInventory().size(); i++) {
            if (mc.player.getInventory().getStack(i).getItem() == item) {
                total += mc.player.getInventory().getStack(i).getCount();
            }
        }
        return total;
    }

    /** Meteor のダメージ計算(防具・エンチャント・難易度・効果を考慮)で、設置・爆発の条件を判定する。 */
    private boolean damageOk(BlockPos anchorPos, PlayerEntity target) {
        Vec3d center = Vec3d.ofCenter(anchorPos);

        if (DamageUtils.anchorDamage(target, center) < minDamageToTarget.get()) return false;
        if (!safeOnly.get()) return true;

        return DamageUtils.anchorDamage(mc.player, center) <= maxSelfDamage.get();
    }

    @Override
    public String getInfoString() {
        if (inNether) return "ネザー不可";
        return phase + " " + currentCharge + "/" + chargesNeeded.get();
    }
}
