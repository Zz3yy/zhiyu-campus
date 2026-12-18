package com.zhiyu.garden;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

/** Request-local monotonic measurements. Never retain messages, tool arguments or credentials. */
final class ChatTiming {
    record Stats(long queueMs, int modelCalls, List<Long> modelTurnsMs, long modelMs,
                 int searches, long retrievalMs, int tools, long toolOverheadMs,
                 long validationMs, long firstDeltaMs, long totalMs) {}

    private final LongSupplier now;
    private final long start;
    private final List<Long> turns = new ArrayList<>();
    private long queuedAt, queue, model, retrieval, overhead, firstDelta = -1;
    private Long validationStart;
    private long validation;
    private int searches, tools;

    ChatTiming() { this(System::nanoTime); }

    ChatTiming(LongSupplier now) {
        this.now = now;
        start = now.getAsLong();
    }

    void queued() { queuedAt = tick(); }
    void started() { queue = tick() - queuedAt; }
    long tick() { return now.getAsLong(); }

    <T> T model(Supplier<T> call) {
        long before = tick();
        try { return call.get(); }
        finally {
            long duration = tick() - before;
            model += duration;
            turns.add(NANOSECONDS.toMillis(duration));
        }
    }

    <T> T retrieve(Supplier<T> search) {
        long before = tick();
        searches++;
        try { return search.get(); }
        finally { retrieval += tick() - before; }
    }

    <T> T tool(Supplier<T> execute) {
        long before = tick(), priorRetrieval = retrieval;
        tools++;
        try { return execute.get(); }
        finally { overhead += tick() - before - (retrieval - priorRetrieval); }
    }

    void startValidation() { validationStart = tick(); }
    void replyReady() {
        if (validationStart != null) validation = tick() - validationStart;
    }
    void firstDelta() { firstDelta = NANOSECONDS.toMillis(tick() - start); }

    Stats stats() {
        return new Stats(NANOSECONDS.toMillis(queue), turns.size(), List.copyOf(turns), NANOSECONDS.toMillis(model),
            searches, NANOSECONDS.toMillis(retrieval), tools, NANOSECONDS.toMillis(overhead),
            NANOSECONDS.toMillis(validation), firstDelta, NANOSECONDS.toMillis(tick() - start));
    }
}
