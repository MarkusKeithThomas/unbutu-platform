package com.unbutu.ticket.platform;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.listener.RecordInterceptor;

/**
 * Nối log qua Kafka: header {@code X-Request-Id} (OutboxRelay gắn) → MDC {@code requestId}, nên log của consumer mang cùng
 * requestId với request đã sinh ra event. Event không có header (cũ, hoặc do job sinh) → {@code <topic>-<partition>-<offset>}.
 * <p>Ghi WARN khi xử lý lỗi, xử lý chậm, hoặc đọc trễ (event nằm chờ lâu trong topic = consumer không theo kịp).
 */
class KafkaLogInterceptor implements RecordInterceptor<Object, Object> {

    private static final Logger log = LoggerFactory.getLogger(KafkaLogInterceptor.class);

    private static final long LAG_WARN_MS = 5_000;
    private static final long LAG_LOG_EVERY_MS = 10_000;

    private final long slowMs;
    private final ThreadLocal<Long> startedAt = new ThreadLocal<>();
    private final AtomicLong lastLagLog = new AtomicLong();

    KafkaLogInterceptor(long slowMs) {
        this.slowMs = slowMs;
    }

    @Override
    public ConsumerRecord<Object, Object> intercept(ConsumerRecord<Object, Object> r, Consumer<Object, Object> consumer) {
        Header h = r.headers().lastHeader(RequestIdFilter.HEADER);
        MDC.put(RequestIdFilter.MDC_KEY, h != null && h.value() != null
                ? new String(h.value(), StandardCharsets.UTF_8)
                : r.topic() + "-" + r.partition() + "-" + r.offset());
        startedAt.set(System.nanoTime());

        // Cả hàng đợi trễ thì message nào cũng trễ → chỉ ghi 1 dòng mỗi 10 s.
        long now = System.currentTimeMillis();
        long lagMs = now - r.timestamp();
        long last = lastLagLog.get();
        if (lagMs >= LAG_WARN_MS && now - last >= LAG_LOG_EVERY_MS && lastLagLog.compareAndSet(last, now)) {
            log.atWarn().addKeyValue("kafka.topic", r.topic()).addKeyValue("kafka.lag_ms", lagMs)
                    .log("KAFKA ĐỌC TRỄ {}: event chờ {} ms mới tới lượt (partition {} offset {})",
                            r.topic(), lagMs, r.partition(), r.offset());
        }
        return r;
    }

    @Override
    public void success(ConsumerRecord<Object, Object> r, Consumer<Object, Object> consumer) {
        long ms = elapsedMs();
        if (ms >= slowMs) {
            log.atWarn().addKeyValue("kafka.topic", r.topic()).addKeyValue("event.duration_ms", ms)
                    .log("KAFKA XỬ LÝ CHẬM {}: {} ms (partition {} offset {})", r.topic(), ms, r.partition(), r.offset());
        }
    }

    @Override
    public void failure(ConsumerRecord<Object, Object> r, Exception e, Consumer<Object, Object> consumer) {
        String failure = Failures.describe(e);
        log.atWarn().addKeyValue("kafka.topic", r.topic()).addKeyValue("event.duration_ms", elapsedMs())
                .addKeyValue("failure", failure)
                .log("KAFKA XỬ LÝ LỖI {} (partition {} offset {}): {}", r.topic(), r.partition(), r.offset(), failure);
    }

    @Override
    public void afterRecord(ConsumerRecord<Object, Object> r, Consumer<Object, Object> consumer) {
        startedAt.remove();
        MDC.remove(RequestIdFilter.MDC_KEY);
    }

    private long elapsedMs() {
        Long start = startedAt.get();
        return start == null ? 0 : (System.nanoTime() - start) / 1_000_000;
    }
}
