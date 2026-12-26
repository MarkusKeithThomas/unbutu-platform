package com.unbutu.ticket.gateway;

import java.net.InetSocketAddress;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;

/**
 * Access log có cấu trúc: 1 dòng/request khi request kết thúc (ARCHITECTURE §4.4, OBS-3).
 * Chạy ngay sau {@link RequestIdWebFilter} nên đã có {@code X-Request-Id}. Trường dùng tên theo OpenTelemetry/ECS
 * để lọc trong SigNoz; {@code trace_id}/{@code span_id} do OpenTelemetry Java agent tự gắn vào MDC.
 * Bỏ qua {@code /actuator/**} (healthcheck mỗi vài giây – chỉ gây nhiễu).
 * <p>Trường {@code upstream} = service phía sau nhận request. 5xx hoặc chậm → WARN, kèm {@code failure} khi gateway không gọi
 * được service đó (từ chối kết nối, timeout…) → biết ngay service nào gãy.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class AccessLogWebFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(AccessLogWebFilter.class);

    /** Client đóng kết nối trước khi có response (quy ước của nginx). */
    static final int CLIENT_CLOSED_REQUEST = 499;

    private final long slowMs;

    private final int sample;

    AccessLogWebFilter(@Value("${platform.log.slow-ms:1000}") long slowMs,
                       @Value("${platform.log.access-sample:1}") int sample) {
        this.slowMs = slowMs;
        this.sample = Math.max(1, sample);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (path.startsWith("/actuator")) {
            return chain.filter(exchange);
        }
        long start = System.nanoTime();
        AtomicReference<Throwable> error = new AtomicReference<>();
        return chain.filter(exchange)
                .doOnError(error::set)
                .doFinally(signal -> write(exchange, signal, start, error.get()));
    }

    private void write(ServerWebExchange exchange, SignalType signal, long start, Throwable error) {
        ServerHttpRequest request = exchange.getRequest();
        int code = status(exchange, signal, error);
        long durationMs = (System.nanoTime() - start) / 1_000_000;
        boolean slow = durationMs >= slowMs;
        if (sample > 1 && !slow && code < 400 && request.getMethod() == HttpMethod.GET
                && ThreadLocalRandom.current().nextInt(sample) != 0) {
            return;   // đọc thành công, nhanh: chỉ ghi 1/N (platform.log.access-sample)
        }
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        String upstream = route == null ? "none" : route.getUri().getHost();
        String method = request.getMethod().name();
        String path = request.getPath().value();

        var entry = log.atLevel(code >= 500 || slow ? Level.WARN : Level.INFO)
                .addKeyValue("http.request.method", method)
                .addKeyValue("url.path", path)
                .addKeyValue("http.response.status_code", code)
                .addKeyValue("event.duration_ms", durationMs)
                .addKeyValue("client.address", clientAddress(request))
                .addKeyValue("upstream", upstream)
                .addKeyValue("requestId", request.getHeaders().getFirst(RequestIdWebFilter.HEADER));
        String note = slow ? " CHẬM" : "";
        if (code >= 500) {
            note += " ← " + upstream;
            if (error != null) {
                String failure = error.getClass().getSimpleName() + ": " + error.getMessage();
                entry = entry.addKeyValue("failure", failure);
                note += " – " + failure;
            }
        }
        entry.log("{} {} {} {}ms{}", method, path, code, durationMs, note);
    }

    /** Lỗi chưa thành response lúc này (WebExceptionHandler chạy SAU filter) → tự suy ra status như nó, đừng ghi 200. */
    private static int status(ServerWebExchange exchange, SignalType signal, Throwable error) {
        if (signal == SignalType.CANCEL) {
            return CLIENT_CLOSED_REQUEST;
        }
        if (error != null && !exchange.getResponse().isCommitted()) {
            return error instanceof ErrorResponse r ? r.getStatusCode().value() : 500;
        }
        HttpStatusCode status = exchange.getResponse().getStatusCode();
        return status != null ? status.value() : 200;
    }

    /**
     * IP thật của client. Tailscale Funnel → 127.0.0.1:8080 nên remote address luôn là loopback;
     * khi đó lấy phần tử đầu của {@code X-Forwarded-For} do Funnel thêm vào.
     */
    static String clientAddress(ServerHttpRequest request) {
        InetSocketAddress remote = request.getRemoteAddress();
        boolean viaLocalProxy = remote == null || remote.getAddress() == null || remote.getAddress().isLoopbackAddress();
        String forwarded = request.getHeaders().getFirst("X-Forwarded-For");
        if (viaLocalProxy && forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].strip();
        }
        return remote == null ? "unknown" : remote.getAddress() != null ? remote.getAddress().getHostAddress() : remote.getHostString();
    }
}
