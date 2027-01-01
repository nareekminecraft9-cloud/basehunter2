package io.github.nareekminecraft9.basehunter.utils;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import net.minecraft.client.MinecraftClient;

/**
 * ホットバー持ち替えの排他制御と回転要求の調停を行う共通ユーティリティ。
 * 優先度が高いほど先に権利を取得し、世代番号(requestId)で古いコールバックの反映を防ぐ。
 */
public final class CombatArbitrator {
    public static final int PRIORITY_DEFENSE_HEAL = 400;
    public static final int PRIORITY_BREAK = 300;
    public static final int PRIORITY_PLACE = 200;
    public static final int PRIORITY_MELEE = 100;

    private static final AtomicLong REQUEST_SEQ = new AtomicLong(1L);

    private static long lastTick = Long.MIN_VALUE;
    private static int activeSwapPriority = Integer.MIN_VALUE;
    private static String activeSwapOwner = "";
    private static long activeSwapToken = 0L;
    private static boolean swappedByArbitrator = false;

    private static int activeRotatePriority = Integer.MIN_VALUE;
    private static String activeRotateOwner = "";
    private static long activeRotateToken = 0L;

    private CombatArbitrator() {
    }

    public static long nextRequestId() {
        return REQUEST_SEQ.getAndIncrement();
    }

    public static void beginTick(MinecraftClient mc) {
        if (mc == null || mc.world == null) {
            reset();
            return;
        }
        long tick = mc.world.getTime();
        if (tick != lastTick) {
            lastTick = tick;
            activeSwapPriority = Integer.MIN_VALUE;
            activeSwapOwner = "";
            activeRotatePriority = Integer.MIN_VALUE;
            activeRotateOwner = "";
        }
    }

    public static void reset() {
        lastTick = Long.MIN_VALUE;
        activeSwapPriority = Integer.MIN_VALUE;
        activeSwapOwner = "";
        activeSwapToken = 0L;
        swappedByArbitrator = false;
        activeRotatePriority = Integer.MIN_VALUE;
        activeRotateOwner = "";
        activeRotateToken = 0L;
    }

    public static synchronized boolean trySwap(
        MinecraftClient mc,
        String owner,
        int priority,
        int slot,
        boolean swapBack,
        long requestId
    ) {
        Objects.requireNonNull(owner, "owner");
        beginTick(mc);
        if (slot < 0 || slot > 8) return false;
        if (priority < activeSwapPriority) return false;

        InvUtils.swap(slot, swapBack);
        activeSwapPriority = priority;
        activeSwapOwner = owner;
        activeSwapToken = requestId;
        swappedByArbitrator = swapBack;
        return true;
    }

    public static synchronized void releaseSwap(String owner, long requestId) {
        if (!Objects.equals(activeSwapOwner, owner)) return;
        if (requestId != activeSwapToken) return;
        if (swappedByArbitrator) {
            InvUtils.swapBack();
            swappedByArbitrator = false;
        }
        activeSwapPriority = Integer.MIN_VALUE;
        activeSwapOwner = "";
        activeSwapToken = 0L;
    }

    public static synchronized boolean isCurrentSwapToken(String owner, long requestId) {
        return Objects.equals(activeSwapOwner, owner) && requestId == activeSwapToken;
    }

    /**
     * 回転を要求し、世代番号が有効な場合のみアクションを実行する。
     */
    public static synchronized boolean requestRotate(
        MinecraftClient mc,
        String owner,
        int priority,
        float yaw,
        float pitch,
        long requestId,
        Runnable onExecute
    ) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(onExecute, "onExecute");
        beginTick(mc);
        if (priority < activeRotatePriority) return false;

        activeRotatePriority = priority;
        activeRotateOwner = owner;
        activeRotateToken = requestId;

        Rotations.rotate(yaw, pitch, priority, () -> {
            if (!isCurrentRotateToken(owner, requestId)) return;
            if (mc == null || mc.player == null || mc.world == null) return;
            onExecute.run();
        });
        return true;
    }

    public static synchronized boolean isCurrentRotateToken(String owner, long requestId) {
        return Objects.equals(activeRotateOwner, owner) && requestId == activeRotateToken;
    }

    public static boolean isModuleEnabled(Class<? extends meteordevelopment.meteorclient.systems.modules.Module> clazz) {
        var mod = Modules.get().get(clazz);
        return mod != null && mod.isActive();
    }
}
