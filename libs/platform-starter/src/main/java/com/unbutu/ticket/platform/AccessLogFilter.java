package com.unbutu.ticket.platform;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Access log 1 dòng/request của service (cùng tên trường với access log của api-gateway). Chạy sau
 * {@link RequestIdFilter} nên MDC đã có {@code requestId}; {@code trace_id}/{@code span_id} do OpenTelemetry Java agent
 * gắn. Bỏ qua {@code /actuator/**} (healthcheck).
 * <p>Mức log chỉ ra chỗ gãy: exception không ai xử lý → ERROR + stack trace; 5xx hoặc chậm → WARN (trường {@code failure} =
 * nguyên nhân gốc); còn lại INFO.
 */
public class AccessLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AccessLogFilter.class);

    /** = DispatcherServlet.EXCEPTION_ATTRIBUTE: exception mà @ExceptionHandler đã đổi thành response. */
    private static final String HANDLED_EXCEPTION = "org.springframework.web.servlet.DispatcherServlet.EXCEPTION";

    private final long slowMs;

    public AccessLogFilter(long slowMs) {
        this.slowMs = slowMs;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException | Error e) {
            // Lúc này response còn là 200; Tomcat đổi thành 500 sau khi filter xong.
            write(request, 500, start, e, true);
            throw e;
        }
        write(request, response.getStatus(), start, (Throwable) request.getAttribute(HANDLED_EXCEPTION), false);
    }

    private void write(HttpServletRequest request, int status, long start, Throwable error, boolean unhandled) {
        long durationMs = (System.nanoTime() - start) / 1_000_000;
        boolean slow = durationMs >= slowMs;
        var entry = log.atLevel(unhandled ? Level.ERROR : status >= 500 || slow ? Level.WARN : Level.INFO)
                .addKeyValue("http.request.method", request.getMethod())
                .addKeyValue("url.path", request.getRequestURI())
                .addKeyValue("http.response.status_code", status)
                .addKeyValue("event.duration_ms", durationMs);
        String note = slow ? " CHẬM" : "";
        if (status >= 500 && error != null) {
            String failure = Failures.describe(error);
            entry = entry.addKeyValue("failure", failure);
            note += " – " + failure;
        }
        if (unhandled) {
            entry = entry.setCause(error);
        }
        entry.log("{} {} {} {}ms{}", request.getMethod(), request.getRequestURI(), status, durationMs, note);
    }
}
