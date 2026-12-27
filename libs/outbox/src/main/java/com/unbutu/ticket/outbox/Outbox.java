package com.unbutu.ticket.outbox;

import com.unbutu.ticket.events.EventEnvelope;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ghi event vào bảng outbox TRONG transaction nghiệp vụ đang chạy (MANDATORY: gọi ngoài transaction → lỗi ngay).
 * Commit cùng lúc với thay đổi dữ liệu; rollback thì event cũng mất → DB và event log không bao giờ lệch nhau.
 */
public class Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;
    private final Runnable afterCommit;

    /** @param afterCommit gọi sau khi transaction commit (đánh thức relay) – phải nhanh, không ném lỗi. */
    public Outbox(JdbcClient jdbc, JsonMapper json, Clock clock, Runnable afterCommit) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.afterCommit = afterCommit;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String topic, UUID key, String type, Object payload) {
        var envelope = new EventEnvelope<>(UUID.randomUUID(), type, clock.instant(), payload, MDC.get("requestId"));
        jdbc.sql("""
                        insert into outbox (event_id, topic, msg_key, type, payload, occurred_at)
                        values (:eventId, :topic, :key, :type, cast(:payload as jsonb), :occurredAt)""")
                .param("eventId", envelope.eventId())
                .param("topic", topic)
                .param("key", key.toString())
                .param("type", type)
                .param("payload", json.writeValueAsString(envelope))
                .param("occurredAt", Timestamp.from(envelope.occurredAt()))
                .update();
        wakeAfterCommit();
    }

    /** 1 event trong lô; {@code requestId}: của request đã sinh ra nó (cả lô chạy chung 1 luồng nên không lấy từ MDC). */
    public record Message(UUID key, Object payload, String requestId) {
    }

    /** Như {@link #append} cho nhiều event cùng loại, bằng 1 câu INSERT. Thứ tự gửi = thứ tự trong {@code messages}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendAll(String topic, String type, List<Message> messages) {
        if (messages.isEmpty()) {
            return;
        }
        var now = clock.instant();
        var ids = new String[messages.size()];
        var keys = new String[messages.size()];
        var payloads = new String[messages.size()];
        for (int i = 0; i < ids.length; i++) {
            var m = messages.get(i);
            var envelope = new EventEnvelope<>(UUID.randomUUID(), type, now, m.payload(), m.requestId());
            ids[i] = envelope.eventId().toString();
            keys[i] = m.key().toString();
            payloads[i] = json.writeValueAsString(envelope);
        }
        jdbc.sql("""
                        insert into outbox (event_id, topic, msg_key, type, payload, occurred_at)
                        select u.id, :topic, u.key, :type, u.payload, :occurredAt
                        from unnest(cast(:ids as uuid[]), cast(:keys as text[]), cast(:payloads as jsonb[]))
                             with ordinality as u (id, key, payload, ord)
                        order by u.ord""")
                .param("topic", topic).param("type", type).param("occurredAt", Timestamp.from(now))
                .param("ids", ids).param("keys", keys).param("payloads", payloads)
                .update();
        wakeAfterCommit();
    }

    private void wakeAfterCommit() {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                afterCommit.run();
            }
        });
    }
}
