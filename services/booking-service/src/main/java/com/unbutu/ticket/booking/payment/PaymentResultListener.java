package com.unbutu.ticket.booking.payment;

import com.unbutu.ticket.events.payment.PaymentEvents;
import com.unbutu.ticket.platform.RequestIdFilter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Nghe payment.result.v1 (key = bookingId → kết quả của 1 đơn đúng thứ tự), xử lý THEO LÔ: Kafka dồn bao nhiêu thì chốt bấy
 * nhiêu trong 1 lượt, nên càng đông mỗi đơn càng rẻ (CAP-12b, docs/loadtest/2026-12-27-ra-soat-kien-truc.md §3.1).
 * <p>Đường nhanh ({@link SettlementService#settleAll}) lo các đơn bình thường. Phần còn lại, hoặc cả lô khi đường nhanh lỗi,
 * xử lý từng đơn đúng thứ tự; đơn lỗi → offset các đơn trước nó vẫn được ghi, rồi thử lại từ đơn đó có backoff, vô hạn.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class PaymentResultListener {

    private static final long LAG_WARN_MS = 5_000;
    private static final long LAG_LOG_EVERY_MS = 10_000;

    private record Message(String type, PaymentEvents.PaymentResult result) {
    }

    private final JsonMapper json;
    private final SettlementService settlement;
    private final AtomicLong lastLagLog = new AtomicLong();

    // concurrency: N luồng chia 6 partition. Spring tự thêm "-0..N-1" vào group.instance.id.
    // ackMode BATCH: listener theo lô không dùng được RECORD (mặc định của service này).
    @KafkaListener(topics = PaymentEvents.TOPIC, concurrency = "${booking.kafka.payment-concurrency}", batch = "true",
            ackMode = "BATCH", properties = {"group.instance.id=${booking.kafka.instance-id}-payment",
                    "max.poll.records=${booking.kafka.payment-batch}"})
    void onMessages(List<ConsumerRecord<String, String>> records) {
        warnIfLate(records.getFirst());
        Set<UUID> settled = settleFast(records);
        for (var r : records) {
            try {
                MDC.put(RequestIdFilter.MDC_KEY, requestId(r));
                Message m = parse(r);
                if (!settled.contains(m.result().bookingId())) {
                    settlement.onResult(m.type(), m.result());
                }
            } catch (RuntimeException e) {
                throw new BatchListenerFailedException("payment.result " + r.partition() + "-" + r.offset() + ": " + e, e, r);
            } finally {
                MDC.remove(RequestIdFilter.MDC_KEY);
            }
        }
    }

    /** Mã các đơn đã chốt xong bằng đường nhanh. Lỗi → rỗng: từng đơn sẽ được xử lý riêng (mọi bước đều idempotent). */
    private Set<UUID> settleFast(List<ConsumerRecord<String, String>> records) {
        Map<UUID, SettlementService.Paid> paid = new HashMap<>();
        Set<UUID> seen = new HashSet<>();
        for (var r : records) {
            try {
                Message m = parse(r);
                UUID id = m.result().bookingId();
                // Đơn có từ 2 kết quả trong lô (vd. FAILED rồi SUCCEEDED) phải giữ thứ tự → để xử lý từng cái.
                if (!seen.add(id)) {
                    paid.remove(id);
                } else if (PaymentEvents.SUCCEEDED.equals(m.type())) {
                    paid.put(id, new SettlementService.Paid(m.result(), requestId(r)));
                }
            } catch (JacksonException | NullPointerException e) {
                log.debug("message hỏng, để vòng xử lý từng cái báo lỗi: {}", e.toString());
            }
        }
        if (paid.isEmpty()) {
            return Set.of();
        }
        try {
            return settlement.settleAll(paid);
        } catch (RuntimeException e) {
            log.warn("Chốt lô {} đơn lỗi, chuyển sang từng đơn: {}", paid.size(), e.toString());
            return Set.of();
        }
    }

    private Message parse(ConsumerRecord<String, String> r) {
        JsonNode envelope = json.readTree(r.value());
        return new Message(envelope.path("type").asString(),
                json.treeToValue(envelope.path("payload"), PaymentEvents.PaymentResult.class));
    }

    /** Header do OutboxRelay gắn; không có → toạ độ của message (cùng quy ước với KafkaLogInterceptor). */
    private static String requestId(ConsumerRecord<String, String> r) {
        var h = r.headers().lastHeader(RequestIdFilter.HEADER);
        return h != null && h.value() != null ? new String(h.value(), StandardCharsets.UTF_8)
                : r.topic() + "-" + r.partition() + "-" + r.offset();
    }

    /** Bộ log chung (KafkaLogInterceptor) chỉ chạy cho listener từng message → listener theo lô tự báo đọc trễ. */
    private void warnIfLate(ConsumerRecord<String, String> oldest) {
        long now = System.currentTimeMillis();
        long lagMs = now - oldest.timestamp();
        long last = lastLagLog.get();
        if (lagMs >= LAG_WARN_MS && now - last >= LAG_LOG_EVERY_MS && lastLagLog.compareAndSet(last, now)) {
            log.atWarn().addKeyValue("kafka.topic", oldest.topic()).addKeyValue("kafka.lag_ms", lagMs)
                    .log("KAFKA ĐỌC TRỄ {}: event chờ {} ms mới tới lượt (partition {} offset {})",
                            oldest.topic(), lagMs, oldest.partition(), oldest.offset());
        }
    }
}
