# JDBC query monitoring

JDBC monitoring is optional and is disabled by default.

## Enable locally

Set the environment variable before starting the local Spring Boot application.

PowerShell:

```powershell
$env:JDBC_MONITORING_ENABLED = "true"
.\gradlew bootRun
```

To disable it again:

```powershell
$env:JDBC_MONITORING_ENABLED = "false"
```

The equivalent Spring property is:

```properties
app.jdbc-monitoring.enabled=true
```

The environment variable takes precedence through the placeholder in
`application.properties`. Do not enable monitoring in production unless
temporarily required for a controlled diagnostic session.

## Optional SQL fingerprint diagnostics

Detailed query grouping is separately disabled by default. Enable it only
during a controlled local diagnostic run:

PowerShell:

```powershell
$env:JDBC_QUERY_DETAILS_ENABLED = "true"
```

Equivalent Spring property:

```properties
app.jdbc-monitoring.query-details-enabled=true
```

This setting has an effect only while JDBC monitoring is enabled.

For each JDBC execution callback, the listener normalizes SQL literals and
whitespace, calculates a SHA-256 fingerprint, and aggregates execution count,
total elapsed time, and maximum elapsed time per fingerprint for the current
request. A batch callback is grouped using the combined normalized statements
and is counted as one JDBC execution callback.

Only the one-way fingerprint and timing aggregates are logged. SQL text, bind
parameters, and result data are never logged or retained.

Example:

```text
JDBC_QUERY method=GET path=/api/crm/customers fingerprint=... executions=10 sqlTotalMs=85 sqlMaxMs=14
```

## Output and limitations

For each synchronous `/api/*` request, the application writes one
`JDBC_MONITOR` INFO log entry containing HTTP method, request path, response
status, JDBC execution callback count, and accumulated, average, and maximum
SQL execution time in milliseconds.

An uncaught exception leaving the servlet chain is logged with status 500;
the container may finalize the response after this filter unwinds.

The instrumentation wraps the Spring Boot-created `dataSource` bean. HikariCP
remains the underlying connection pool; no second pool or database-side
configuration is introduced.

The request context is thread-local and is cleared after every request. The
current implementation measures synchronous servlet request processing; SQL
work dispatched to a separate asynchronous thread is not attributed to the
original request.
