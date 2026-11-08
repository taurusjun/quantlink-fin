package com.quantlink.fin.telemetry;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Non-blocking telemetry queue. The trading thread only offers; a background
 * thread batches inserts into ClickHouse. A full queue drops events rather
 * than blocking the hot path.
 */
public final class AsyncTelemetrySink implements TelemetrySink {
    private final TelemetrySink delegate;
    private final BlockingQueue<TelemetryEvent> queue;
    private final int batchSize;
    private final Thread worker;
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong written = new AtomicLong();
    private volatile boolean running = true;

    public AsyncTelemetrySink(TelemetrySink delegate, int capacity, int batchSize) {
        this.delegate = delegate;
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.batchSize = batchSize;
        this.worker = new Thread(this::run, "qf-telemetry");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    @Override
    public void write(TelemetryEvent event) {
        if (!running || !queue.offer(event)) {
            dropped.incrementAndGet();
        }
    }

    private void run() {
        List<TelemetryEvent> batch = new ArrayList<>(batchSize);
        while (running || !queue.isEmpty()) {
            try {
                TelemetryEvent first = queue.poll(100, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, batchSize - 1);
                delegate.writeAll(batch);
                written.addAndGet(batch.size());
                batch.clear();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException ex) {
                // telemetry must not kill the worker; drop this batch
                batch.clear();
            }
        }
    }

    public long dropped() {
        return dropped.get();
    }

    public long written() {
        return written.get();
    }

    public int queueDepth() {
        return queue.size();
    }

    @Override
    public void close() {
        running = false;
        worker.interrupt();
        try {
            worker.join(2000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        List<TelemetryEvent> remaining = new ArrayList<>();
        queue.drainTo(remaining);
        if (!remaining.isEmpty()) {
            delegate.writeAll(remaining);
        }
    }
}
