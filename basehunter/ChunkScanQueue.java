package io.github.nareekminecraft9.basehunter.utils;

import meteordevelopment.meteorclient.utils.network.MeteorExecutor;
import net.minecraft.util.math.ChunkPos;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * チャンクのスキャン依頼を、溜めすぎずに、ワーカースレッドへ渡すための待ち行列。
 *
 * - 待っているのは、チャンクの座標だけ。チャンクのデータそのものは、持たない
 *   (メモリを、抱え込まない。依頼が、どれだけ溜まっても、座標の分しか、増えない)。
 * - 実際にワーカーへ渡す直前に、その時点の、最新のチャンクから、処理を作る
 *   (すでに、アンロードされたチャンクは、飛ばす。依頼が、捨てられて、取りこぼすことは、ない)。
 * - 同じチャンクの依頼は、1つにまとめる。
 * - ワーカーで同時に動かす数に、上限を設ける。
 *
 * 呼び出し元のスレッドが違っても、壊れないよう、鍵をかけている。
 */
public final class ChunkScanQueue {
    private final int maxInFlight;

    private final LinkedHashSet<ChunkPos> pending = new LinkedHashSet<>();
    private final AtomicInteger inFlight = new AtomicInteger();

    public ChunkScanQueue(int maxInFlight) {
        this.maxInFlight = maxInFlight;
    }

    /** チャンクの、スキャンを依頼する。同じチャンクの、待っている依頼は、1つにまとめる。 */
    public synchronized void request(ChunkPos pos) {
        // 後から来た依頼を、最後尾に回す
        pending.remove(pos);
        pending.add(pos);
    }

    /**
     * 空きがあれば、待っている依頼を、ワーカーへ渡す。毎tick、メインスレッドから呼ぶ。
     *
     * @param taskFactory チャンクの座標から、ワーカーで実行する処理を作る。
     *                    チャンクが、すでに無い場合などは、null を返して、その依頼を、飛ばす。
     */
    public synchronized void pump(Function<ChunkPos, Runnable> taskFactory) {
        while (!pending.isEmpty() && inFlight.get() < maxInFlight) {
            Iterator<ChunkPos> it = pending.iterator();
            ChunkPos pos = it.next();
            it.remove();

            Runnable task = taskFactory.apply(pos);
            if (task == null) continue;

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
