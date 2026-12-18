package com.zhiyu.garden;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.junit.jupiter.api.Assertions.*;

class ChatTimingTest {
    private final AtomicLong ms = new AtomicLong();
    private final ChatTiming timing = new ChatTiming(() -> MILLISECONDS.toNanos(ms.get()));

    @Test void recordsOrderedEventsWithoutCountingNestedSearchAsToolOverhead() {
        ms.addAndGet(2);
        timing.queued();
        ms.addAndGet(3);
        timing.started();
        timing.retrieve(() -> ms.addAndGet(8));
        timing.model(() -> ms.addAndGet(250));
        timing.tool(() -> {
            ms.addAndGet(5);
            return timing.retrieve(() -> ms.addAndGet(9));
        });
        timing.model(() -> ms.addAndGet(300));
        timing.startValidation();
        ms.addAndGet(11);
        timing.replyReady();
        ms.addAndGet(4);
        timing.firstDelta();
        ms.incrementAndGet();
        assertEquals(new ChatTiming.Stats(3, 2, List.of(250L, 300L), 550, 2, 17, 1, 5, 11, 592, 593),
            timing.stats());
    }

    @Test void failedCallsAreTimedWithoutRetainingSensitiveContent() {
        assertThrows(IllegalStateException.class, () -> timing.model(() -> {
            ms.addAndGet(80);
            throw new IllegalStateException("PRIVATE_RESPONSE");
        }));
        timing.replyReady();
        assertEquals(List.of(80L), timing.stats().modelTurnsMs());
        assertEquals(-1, timing.stats().firstDeltaMs());
        assertFalse(timing.stats().toString().contains("PRIVATE_RESPONSE"));
    }
}
