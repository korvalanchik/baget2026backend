package com.example.baget.monitoring;

import javax.sql.DataSource;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Optional JDBC monitoring. The existing Boot-created Hikari pool remains the
 * physical pool; only its DataSource bean is wrapped when monitoring is enabled.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "app.jdbc-monitoring",
        name = "enabled",
        havingValue = "true")
public class JdbcMonitoringConfiguration {

    @Bean
    JdbcQueryMetrics jdbcQueryMetrics() {
        return new JdbcQueryMetrics();
    }

    @Bean
    JdbcQueryExecutionListener jdbcQueryExecutionListener(
            JdbcQueryMetrics metrics,
            @Value("${app.jdbc-monitoring.query-details-enabled:false}") boolean queryDetailsEnabled) {
        return new JdbcQueryExecutionListener(metrics, queryDetailsEnabled);
    }

    @Bean
    FilterRegistrationBean<JdbcMonitoringFilter> jdbcMonitoringFilter(
            JdbcQueryMetrics metrics,
            @Value("${app.jdbc-monitoring.query-details-enabled:false}") boolean queryDetailsEnabled) {
        FilterRegistrationBean<JdbcMonitoringFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new JdbcMonitoringFilter(metrics, queryDetailsEnabled));
        registration.addUrlPatterns("/api/*");
        registration.setName("jdbcMonitoringFilter");
        registration.setAsyncSupported(true);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }

    @Bean
    static BeanPostProcessor jdbcMonitoringDataSourcePostProcessor(
            JdbcQueryExecutionListener listener) {
        return new DataSourceProxyPostProcessor(listener);
    }

    private static final class DataSourceProxyPostProcessor implements BeanPostProcessor, Ordered {

        private final JdbcQueryExecutionListener listener;

        private DataSourceProxyPostProcessor(JdbcQueryExecutionListener listener) {
            this.listener = listener;
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if ("dataSource".equals(beanName) && bean instanceof DataSource dataSource) {
                return ProxyDataSourceBuilder.create(dataSource)
                        .name("ramarnya")
                        .listener(listener)
                        .build();
            }
            return bean;
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }
    }
}
