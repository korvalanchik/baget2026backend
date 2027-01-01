package com.example.baget.monitoring;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
