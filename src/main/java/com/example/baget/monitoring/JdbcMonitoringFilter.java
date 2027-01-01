package com.example.baget.monitoring;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Emits one aggregate JDBC timing line for each synchronous API request.
 */
public final class JdbcMonitoringFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JdbcMonitoringFilter.class);

    private final JdbcQueryMetrics metrics;

    public JdbcMonitoringFilter(JdbcQueryMetrics metrics) {
        this.metrics = metrics;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        JdbcQueryMetrics.Scope scope = metrics.beginRequest();
        try {
            filterChain.doFilter(request, response);
        } finally {
            JdbcQueryMetrics.Snapshot snapshot = scope.snapshot();
            scope.close();

            log.info(
                    "JDBC_MONITOR method={} path={} status={} executions={} sqlTotalMs={} sqlAvgMs={} sqlMaxMs={}",
                    request.getMethod(),
                    request.getRequestURI(),
                    response.getStatus(),
                    snapshot.executions(),
                    snapshot.totalMillis(),
                    snapshot.averageMillis(),
                    snapshot.maxMillis());
        }
    }
}
