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
 * Emits aggregate JDBC timing and optional SQL fingerprint logs for API requests.
 */
public final class JdbcMonitoringFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JdbcMonitoringFilter.class);

    private final JdbcQueryMetrics metrics;
    private final boolean queryDetailsEnabled;

    public JdbcMonitoringFilter(JdbcQueryMetrics metrics, boolean queryDetailsEnabled) {
        this.metrics = metrics;
        this.queryDetailsEnabled = queryDetailsEnabled;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        JdbcQueryMetrics.Scope scope = metrics.beginRequest();
        int status = response.getStatus();
        try {
            filterChain.doFilter(request, response);
            status = response.getStatus();
        } catch (IOException | ServletException | RuntimeException exception) {
            // The servlet container may set the final error status after this filter unwinds.
            status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
            throw exception;
        } finally {
            JdbcQueryMetrics.Snapshot snapshot = scope.snapshot();
            var querySnapshots = queryDetailsEnabled ? scope.querySnapshots() : java.util.List.<JdbcQueryMetrics.QuerySnapshot>of();
            scope.close();

            log.info(
                    "JDBC_MONITOR method={} path={} status={} executions={} sqlTotalMs={} sqlAvgMs={} sqlMaxMs={}",
                    request.getMethod(),
                    request.getRequestURI(),
                    status,
                    snapshot.executions(),
                    snapshot.totalMillis(),
                    snapshot.averageMillis(),
                    snapshot.maxMillis());

            for (JdbcQueryMetrics.QuerySnapshot query : querySnapshots) {
                log.info(
                        "JDBC_QUERY method={} path={} fingerprint={} executions={} sqlTotalMs={} sqlMaxMs={}",
                        request.getMethod(),
                        request.getRequestURI(),
                        query.fingerprint(),
                        query.executions(),
                        query.totalMillis(),
                        query.maxMillis());
            }
        }
    }
}
