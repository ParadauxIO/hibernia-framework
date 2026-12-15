package io.paradaux.hibernia.framework.commander;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SuggestionQueriesTest {
    @Test
    void sharesWorkOnlyUntilTheResultIsDelivered() {
        var queue = new ArrayDeque<Runnable>();
        var queries = new SuggestionQueries(Runnable::run, queue::add);
        var first = queries.query(List.of("Ada", "fine"), () -> List.of("1"));
        var second = queries.query(List.of("Ada", "fine"), List::of);
        var other = queries.query(List.of("Bob", "fine"), List::of);
        assertEquals(2, queue.size());
        queue.remove().run();
        queue.remove().run();
        assertEquals(List.of("1"), first.join());
        assertEquals(first.join(), second.join());
        assertTrue(other.join().isEmpty());
        var revoked = queries.query(List.of("Ada", "fine"), List::of);
        queue.remove().run();
        assertTrue(revoked.join().isEmpty());
    }

    @Test
    void rejectedAndFailedLookupsDoNotExposeCandidates() {
        var stopped = new SuggestionQueries(Runnable::run, task -> { throw new RejectedExecutionException(); });
        assertTrue(stopped.query("key", () -> List.of("1")).join().isEmpty());
        var queries = new SuggestionQueries(Runnable::run, Runnable::run);
        assertTrue(queries.query("key", () -> { throw new IllegalStateException(); }).join().isEmpty());
        assertEquals(List.of("2"), queries.query("key", () -> List.of("2")).join());
    }
}
