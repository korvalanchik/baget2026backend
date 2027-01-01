package com.example.baget.monitoring;

import java.util.List;
import net.ttddyy.dsproxy.ExecutionInfo;
import net.ttddyy.dsproxy.QueryInfo;
import net.ttddyy.dsproxy.listener.QueryExecutionListener;

/**
 * Records JDBC execution duration and, when explicitly enabled, a one-way
 * fingerprint of normalized SQL. SQL text and bind values are never retained.
 */
public final class JdbcQueryExecutionListener implements QueryExecutionListener {

    private final JdbcQueryMetrics metrics;
    private final boolean queryDetailsEnabled;

    public JdbcQueryExecutionListener(JdbcQueryMetrics metrics, boolean queryDetailsEnabled) {
        this.metrics = metrics;
        this.queryDetailsEnabled = queryDetailsEnabled;
    }

    @Override
    public void beforeQuery(ExecutionInfo execInfo, List<QueryInfo> queryInfoList) {
        // No SQL text or parameter values are captured.
    }

    @Override
    public void afterQuery(ExecutionInfo execInfo, List<QueryInfo> queryInfoList) {
        if (!queryDetailsEnabled) {
            metrics.recordQuery(execInfo.getElapsedTime());
            return;
        }

        String fingerprint = SqlFingerprint.from(queryInfoList);
        metrics.recordQuery(execInfo.getElapsedTime(), fingerprint);
    }
}
