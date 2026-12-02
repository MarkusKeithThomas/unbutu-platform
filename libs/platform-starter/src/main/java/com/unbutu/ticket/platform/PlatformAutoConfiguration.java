package com.unbutu.ticket.platform;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.apache.catalina.connector.Connector;
import org.apache.tomcat.util.threads.ThreadPoolExecutor;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.boot.tomcat.ConfigurableTomcatWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.kafka.listener.RecordInterceptor;

/**
 * Quy ước chung cho service Spring MVC (README của module). Chỉ bật cho ứng dụng servlet – gateway (WebFlux) dùng
 * filter riêng. Trace header ({@code traceparent}) do OpenTelemetry Java agent tự truyền; ở đây chỉ lo {@code X-Request-Id}
 * và log chỉ chỗ gãy/nghẽn.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class PlatformAutoConfiguration {

    /** Request / lời gọi / message lâu hơn mức này → WARN. */
    private static final String SLOW_MS = "${platform.log.slow-ms:1000}";

    @Bean
    FilterRegistrationBean<RequestIdFilter> requestIdFilter() {
        var registration = new FilterRegistrationBean<>(new RequestIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Bean
    FilterRegistrationBean<AccessLogFilter> accessLogFilter(@Value(SLOW_MS) long slowMs) {
        var registration = new FilterRegistrationBean<>(new AccessLogFilter(slowMs));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);   // sau RequestIdFilter → MDC đã có requestId
        return registration;
    }

    /** Job {@code @Scheduled} không có request → mỗi lần chạy 1 requestId {@code job-…} để gom log của lần chạy đó. */
    @Bean
    ThreadPoolTaskSchedulerCustomizer requestIdSchedulerCustomizer() {
        return scheduler -> scheduler.setTaskDecorator(task -> () -> {
            MDC.put(RequestIdFilter.MDC_KEY, "job-" + UUID.randomUUID());
            try {
                task.run();
            } finally {
                MDC.remove(RequestIdFilter.MDC_KEY);
            }
        });
    }

    /** Gọi service khác qua {@code RestClient.Builder} được inject → gửi kèm {@code X-Request-Id}, log khi đích lỗi/chậm. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RestClientCustomizer.class)
    static class RestClientLogging {

        @Bean
        RestClientCustomizer requestIdRestClientCustomizer(@Value(SLOW_MS) long slowMs) {
            var interceptor = new RestClientLogInterceptor(slowMs);
            return builder -> builder.requestInterceptor(interceptor);
        }
    }

    /** Spring Boot tự gắn bean RecordInterceptor vào mọi {@code @KafkaListener}. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RecordInterceptor.class)
    static class KafkaLogging {

        @Bean
        RecordInterceptor<Object, Object> kafkaLogInterceptor(@Value(SLOW_MS) long slowMs) {
            return new KafkaLogInterceptor(slowMs);
        }
    }

    /** Hết kết nối DB: request xếp hàng chờ pool. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(HikariDataSource.class)
    static class DbPoolPressure {

        @Bean
        JvmPressureMonitor.Check dbPoolPressureCheck(ObjectProvider<DataSource> dataSources) {
            return () -> {
                if (!(dataSources.getIfAvailable() instanceof HikariDataSource ds)) {
                    return null;
                }
                HikariPoolMXBean pool = ds.getHikariPoolMXBean();
                int waiting = pool == null ? 0 : pool.getThreadsAwaitingConnection();
                return waiting == 0 ? null : new JvmPressureMonitor.Finding("db_pool",
                        "%d luồng chờ kết nối DB (đang dùng %d/%d)".formatted(waiting, pool.getActiveConnections(),
                                ds.getMaximumPoolSize()));
            };
        }
    }

    /** Sắp hết luồng Tomcat: request mới phải chờ ở hàng đợi, chưa vào tới access log. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({ConfigurableTomcatWebServerFactory.class, Connector.class})
    static class HttpThreadPressure {

        private final AtomicReference<Connector> connector = new AtomicReference<>();

        @Bean
        WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory> tomcatConnectorCapture() {
            return factory -> factory.addConnectorCustomizers(connector::set);
        }

        @Bean
        JvmPressureMonitor.Check httpThreadPressureCheck() {
            return () -> {
                Connector c = connector.get();
                if (c == null || !(c.getProtocolHandler().getExecutor() instanceof ThreadPoolExecutor pool)) {
                    return null;
                }
                int busy = pool.getActiveCount();
                int max = pool.getMaximumPoolSize();
                return busy < max * 0.8 ? null : new JvmPressureMonitor.Finding("http_threads",
                        "luồng HTTP bận %d/%d, %d request đang chờ".formatted(busy, max, pool.getQueue().size()));
            };
        }
    }
}
