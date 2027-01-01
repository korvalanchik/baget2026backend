package com.example.baget.monitoring;

import java.util.List;
import net.ttddyy.dsproxy.ExecutionInfo;
import net.ttddyy.dsproxy.QueryInfo;
import net.ttddyy.dsproxy.listener.QueryExecutionListener;

/**
 * Records JDBC execution duration without retaining SQL text or bind values.
 */
public final class JdbcQueryExecutionListener implements QueryExecutionListener {

    private final JdbcQueryMetrics metrics;

    public JdbcQueryExecutionListener(JdbcQueryMetrics metrics) {
        this.metrics = metrics;
    }

    @Override
    public void beforeQuery(ExecutionInfo execInfo, List<QueryInfo> queryInfoList) {
        // No SQL text or parameter values are captured.
    }

    @Override
    public void afterQuery(ExecutionInfo execInfo, List<QueryInfo> queryInfoList) {
        metrics.recordQuery(execInfo.getElapsedTime());
    }
}
