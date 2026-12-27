package com.unbutu.ticket.gateway;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Giao diện chạy trên Vercel (docs/tasks/frontend.md): khách mở trang ở địa chỉ của gateway → chuyển sang {@code ui.redirect-url},
 * giữ nguyên đường dẫn + query. Không đụng {@code /api/**} (Vercel gọi về đây) và {@code /actuator/**}.
 * <p>Để trống = tắt: gateway phục vụ giao diện từ route {@code frontend} (local, hoặc dự phòng khi Vercel lỗi).
 * Dùng 302 + {@code no-store}, không dùng 301/308: trình duyệt nhớ 301 rất lâu, tắt đi khách vẫn bị chuyển.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)   // sau AccessLogWebFilter → lần chuyển hướng vẫn có access log
class UiRedirectWebFilter implements WebFilter {

    private final String target;

    UiRedirectWebFilter(@Value("${ui.redirect-url:}") String url) {
        String base = url.strip().replaceAll("/+$", "");
        if (!base.isEmpty() && !base.matches("https?://[^/?#\\s]+")) {
            throw new IllegalArgumentException("ui.redirect-url phải có dạng https://<host>, đang là: " + url);
        }
        this.target = base;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        if (target.isEmpty() || !isPage(request)) {
            return chain.filter(exchange);
        }
        URI uri = request.getURI();
        String query = uri.getRawQuery();
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.FOUND);
        response.getHeaders().setLocation(URI.create(target + uri.getRawPath() + (query == null ? "" : "?" + query)));
        response.getHeaders().setCacheControl(CacheControl.noStore());
        return response.setComplete();
    }

    private static boolean isPage(ServerHttpRequest request) {
        HttpMethod method = request.getMethod();
        String path = request.getPath().value();
        return (method == HttpMethod.GET || method == HttpMethod.HEAD) && !under(path, "/api") && !under(path, "/actuator");
    }

    private static boolean under(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }
}
