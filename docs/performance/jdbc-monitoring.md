# JDBC query monitoring

JDBC monitoring is optional and is disabled by default.

## Enable locally

Set the environment variable before starting the local Spring Boot application.

PowerShell:

```powershell
$env:JDBC_MONITORING_ENABLED = "true"
.\\gradlew bootRun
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

## Output

For each synchronous `/api/*` request, the application writes one
`JDBC_MONITOR` INFO log entry containing:

- HTTP method, request path, and response status;
- number of JDBC execution callbacks;
- accumulated, average, and maximum SQL execution time in milliseconds.

SQL text, bind parameters, and result data are never logged or retained.

The instrumentation wraps the Spring Boot-created `dataSource` bean. HikariCP
remains the underlying connection pool; no second pool or database-side
configuration is introduced.

The request context is thread-local and is cleared after every request. The
current implementation measures synchronous servlet request processing; SQL
work dispatched to a separate asynchronous thread is not attributed to the
original request.
