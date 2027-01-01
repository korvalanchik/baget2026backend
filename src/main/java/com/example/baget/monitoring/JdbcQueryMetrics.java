package com.example.baget.monitoring;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps JDBC measurements isolated to the current synchronous servlet request.
 * The scope always restores the previous value to avoid leaking data between
 * requests on reused servlet threads.
 */
public final class JdbcQueryMetrics {

    private final ThreadLocal<RequestStats> current = new ThreadLocal<>();

    public Scope beginRequest() {
        RequestStats previous = current.get();
        RequestStats currentStats = new RequestStats();
        current.set(currentStats);
        return new Scope(previous, currentStats);
    }

    void recordQuery(long elapsedMillis) {
        recordQuery(elapsedMillis, null);
    }

    void recordQuery(long elapsedMillis, String fingerprint) {
        RequestStats stats = current.get();
        if (stats != null) {
            stats.record(Math.max(0L, elapsedMillis), fingerprint);
        }
    }

    private static final class RequestStats {
        private long executions;
        private long totalMillis;
        private long maxMillis;
        private final Map<String, QueryStats> queries = new LinkedHashMap<>();

        private void record(long elapsedMillis, String fingerprint) {
            executions++;
            totalMillis += elapsedMillis;
            maxMillis = Math.max(maxMillis, elapsedMillis);
            if (fingerprint != null) {
                queries.computeIfAbsent(fingerprint, ignored -> new QueryStats())
                        .record(elapsedMillis);
            }
        }

        private Snapshot snapshot() {
            long average = executions == 0 ? 0 : Math.round((double) totalMillis / executions);
            return new Snapshot(executions, totalMillis, average, maxMillis);
        }

        private List<QuerySnapshot> querySnapshots() {
            return queries.entrySet().stream()
                    .map(entry -> new QuerySnapshot(
                            entry.getKey(),
                            entry.getValue().executions,
                            entry.getValue().totalMillis,
                            entry.getValue().maxMillis))
                    .sorted(Comparator.comparingLong(QuerySnapshot::totalMillis).reversed())
                    .toList();
        }
    }

    private static final class QueryStats {
        private long executions;
        private long totalMillis;
        private long maxMillis;

        private void record(long elapsedMillis) {
            executions++;
            totalMillis += elapsedMillis;
            maxMillis = Math.max(maxMillis, elapsedMillis);
        }
    }

    public record Snapshot(long executions, long totalMillis, long averageMillis, long maxMillis) {
    }

    public record QuerySnapshot(String fingerprint, long executions, long totalMillis, long maxMillis) {
    }

    public final class Scope implements AutoCloseable {
        private final RequestStats previous;
        private final RequestStats stats;
        private boolean closed;

        private Scope(RequestStats previous, RequestStats stats) {
            this.previous = previous;
            this.stats = stats;
        }

        public Snapshot snapshot() {
            return stats.snapshot();
        }

        public List<QuerySnapshot> querySnapshots() {
            return stats.querySnapshots();
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (previous == null) {
                current.remove();
            } else {
                current.set(previous);
            }
        }
    }
}
