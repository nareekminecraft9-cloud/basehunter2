package io.github.nareekminecraft9.basehunter.utils;

import meteordevelopment.meteorclient.utils.network.MeteorExecutor;
import net.minecraft.util.math.ChunkPos;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * チャンクのスキャン依頼を、溜めすぎずに、ワーカースレッドへ渡すための待ち行列。
 *
 * - 同じチャンクの依頼は、最新のもので置き換える(古い依頼は、捨てる)。
 * - 待っている依頼の数に上限を設け、超えたら、古いものから捨てる。
 * - ワーカーで同時に動かす数にも上限を設ける。
 *
 * submit / pump / clear は、呼び出し元のスレッドが違っても、壊れないよう、鍵をかけている。
 */
public final class ChunkScanQueue {
    private final int maxPending;
    private final int maxInFlight;

    private final LinkedHashMap<ChunkPos, Runnable> pending = new LinkedHashMap<>();
    private final AtomicInteger inFlight = new AtomicInteger();

    public ChunkScanQueue(int maxPending, int maxInFlight) {
        this.maxPending = maxPending;
        this.maxInFlight = maxInFlight;
    }

    /** 依頼を積む。同じチャンクの古い依頼は、置き換える。 */
    public synchronized void submit(ChunkPos pos, Runnable task) {
        // 置き換えた依頼は、順番を、最後尾に回す
        pending.remove(pos);
        pending.put(pos, task);

        while (pending.size() > maxPending) {
            Iterator<Map.Entry<ChunkPos, Runnable>> it = pending.entrySet().iterator();
            it.next();
            it.remove();
        }
    }

    /** 空きがあれば、待っている依頼を、ワーカーへ渡す。毎tick呼ぶ。 */
    public synchronized void pump() {
        while (!pending.isEmpty() && inFlight.get() < maxInFlight) {
            Iterator<Map.Entry<ChunkPos, Runnable>> it = pending.entrySet().iterator();
            Runnable task = it.next().getValue();
            it.remove();

            inFlight.incrementAndGet();
            try {
                MeteorExecutor.execute(() -> {
                    try {
                        task.run();
                    } finally {
                        inFlight.decrementAndGet();
                    }
                });
            } catch (RuntimeException e) {
                // 受け付けられなかったときは、数えた分を戻して、今回は、あきらめる
                inFlight.decrementAndGet();
                return;
            }
        }
    }

    /** 待っている依頼を、すべて捨てる(ワーカーで実行中のものは、そのまま)。 */
    public synchronized void clear() {
        pending.clear();
    }
}
