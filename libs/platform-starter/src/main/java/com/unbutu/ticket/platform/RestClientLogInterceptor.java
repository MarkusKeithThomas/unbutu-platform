package com.unbutu.ticket.platform;

import java.io.IOException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Gọi service khác: gửi kèm {@code X-Request-Id} của request hiện tại, và ghi WARN khi service ĐÍCH không kết nối được /
 * timeout / trả 5xx / chậm → biết gãy ở service được gọi, không phải service đang gọi. Gọi tốt thì không ghi gì.
 */
class RestClientLogInterceptor implements ClientHttpRequestInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RestClientLogInterceptor.class);

    private final long slowMs;

    RestClientLogInterceptor(long slowMs) {
        this.slowMs = slowMs;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId != null && !request.getHeaders().containsHeader(RequestIdFilter.HEADER)) {
            request.getHeaders().set(RequestIdFilter.HEADER, requestId);
        }
        long start = System.nanoTime();
        try {
            ClientHttpResponse response = execution.execute(request, body);
            long ms = (System.nanoTime() - start) / 1_000_000;
            int status = response.getStatusCode().value();
            if (status >= 500) {
                warn(request, ms, "LỖI", "HTTP " + status);
            } else if (ms >= slowMs) {
                warn(request, ms, "CHẬM", "HTTP " + status);
            }
            return response;
        } catch (IOException e) {
            warn(request, (System.nanoTime() - start) / 1_000_000, "LỖI", Failures.describe(e));
            throw e;
        }
    }

    private static void warn(HttpRequest request, long ms, String kind, String failure) {
        URI uri = request.getURI();
        if ("127.0.0.1".equals(uri.getHost())) {
            return;   // tiến trình con trong cùng container (k6 của loadtest-service), không phải service khác
        }
        // Chỉ ghi path: query string có thể chứa chữ ký/dữ liệu thanh toán.
        log.atWarn()
                .addKeyValue("upstream", uri.getHost())
                .addKeyValue("event.duration_ms", ms)
                .addKeyValue("failure", failure)
                .log("GỌI {} {}: {} {} sau {} ms – {}", uri.getHost(), kind, request.getMethod(), uri.getPath(), ms, failure);
    }
}
