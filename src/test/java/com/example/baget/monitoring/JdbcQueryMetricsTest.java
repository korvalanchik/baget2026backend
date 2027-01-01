package com.example.baget.monitoring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class JdbcQueryMetricsTest {

    @Test
    void aggregatesQueriesWithinRequestScope() {
        JdbcQueryMetrics metrics = new JdbcQueryMetrics();

        try (JdbcQueryMetrics.Scope scope = metrics.beginRequest()) {
            metrics.recordQuery(12);
            metrics.recordQuery(8);
            metrics.recordQuery(20);

            assertEquals(
                    new JdbcQueryMetrics.Snapshot(3, 40, 13, 20),
                    scope.snapshot());
        }
    }

    @Test
    void doesNotLeakMeasurementsBetweenRequests() {
        JdbcQueryMetrics metrics = new JdbcQueryMetrics();

        try (JdbcQueryMetrics.Scope first = metrics.beginRequest()) {
            metrics.recordQuery(10);
            assertEquals(1, first.snapshot().executions());
        }

        try (JdbcQueryMetrics.Scope second = metrics.beginRequest()) {
            assertEquals(0, second.snapshot().executions());
            metrics.recordQuery(5);
            assertEquals(5, second.snapshot().totalMillis());
        }
    }

    @Test
    void restoresOuterScopeAfterNestedScope() {
        JdbcQueryMetrics metrics = new JdbcQueryMetrics();

        try (JdbcQueryMetrics.Scope outer = metrics.beginRequest()) {
            metrics.recordQuery(7);
            try (JdbcQueryMetrics.Scope inner = metrics.beginRequest()) {
                metrics.recordQuery(30);
                assertEquals(30, inner.snapshot().totalMillis());
            }

            metrics.recordQuery(3);
            assertEquals(2, outer.snapshot().executions());
            assertEquals(10, outer.snapshot().totalMillis());
        }
    }

    @Test
    void groupsExecutionsByFingerprint() {
        JdbcQueryMetrics metrics = new JdbcQueryMetrics();

        try (JdbcQueryMetrics.Scope scope = metrics.beginRequest()) {
            metrics.recordQuery(12, "abc");
            metrics.recordQuery(8, "abc");
            metrics.recordQuery(20, "def");

            List<JdbcQueryMetrics.QuerySnapshot> queries = scope.querySnapshots();
            assertEquals(2, queries.size());
            assertEquals(new JdbcQueryMetrics.QuerySnapshot("abc", 2, 20, 12), queries.get(0));
            assertEquals(new JdbcQueryMetrics.QuerySnapshot("def", 1, 20, 20), queries.get(1));
        }
    }

    @Test
    void fingerprintsNormalizeLiteralsAndWhitespaceWithoutExposingSql() {
        String first = SqlFingerprint.fromSql("SELECT *  FROM customers WHERE id = 123 AND name = 'Alice'");
        String second = SqlFingerprint.fromSql(" select * from customers where id=456 and name='Bob' ");

        assertEquals(first, second);
        assertEquals(64, first.length());
        assertTrue(first.matches("[0-9a-f]{64}"));
        assertNotEquals(first, SqlFingerprint.fromSql("SELECT * FROM orders WHERE id = 123"));
    }
}
