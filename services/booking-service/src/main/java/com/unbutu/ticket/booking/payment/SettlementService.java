package com.unbutu.ticket.booking.payment;

import com.unbutu.ticket.booking.booking.BookingQueries;
import com.unbutu.ticket.booking.inventory.InventoryClient;
import com.unbutu.ticket.events.payment.PaymentEvents;
import com.unbutu.ticket.platform.RequestIdFilter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

/**
 * Quyết toán đơn theo kết quả thanh toán (payment.result.v1). Mọi bước idempotent (UPDATE … WHERE status = <cũ>,
 * inventory commit / payment refund idempotent) → event đến 2 lần, consumer retry giữa chừng đều an toàn.
 *
 * <pre>
 * SUCCEEDED → chốt vé ở inventory → CONFIRMED
 *          ↘ không còn đủ vé (trả muộn) / sai số tiền → REFUND_PENDING → hoàn tiền → (payment.refunded) REFUNDED
 * FAILED    → AWAITING_PAYMENT → PENDING (thanh toán lại nếu còn hạn)
 * </pre>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementService {

    private static final Set<String> CLOSED = Set.of("CONFIRMED", "REFUND_PENDING", "REFUNDED");

    private final BookingQueries bookings;
    private final InventoryClient inventory;
    private final PaymentClient payment;

    /** 1 kết quả SUCCEEDED trong lô; {@code requestId} của lần thanh toán. */
    public record Paid(PaymentEvents.PaymentResult result, String requestId) {
    }

    /**
     * Đường nhanh cho cả lô: 1 lần đọc đơn, 1 lần gọi inventory, 1 transaction xác nhận. Chỉ xử lý đơn bình thường và trả về
     * mã các đơn ĐÃ XONG; mọi trường hợp khác (event lặp, sai tiền, hết vé, đơn lạ) để {@link #onResult} xử lý từng đơn.
     */
    public Set<UUID> settleAll(Map<UUID, Paid> paid) {
        var ready = bookings.snapshots(paid.keySet()).values().stream()
                .filter(b -> !CLOSED.contains(b.status()) && b.total() == paid.get(b.id()).result().amount())
                .toList();
        if (ready.isEmpty()) {
            return Set.of();
        }
        var committed = inventory.commitAll(ready.stream()
                .map(b -> new InventoryClient.CommitRequest(b.eventId(), b.id(), b.items())).toList());
        var ok = ready.stream().filter(b -> committed.contains(b.id())).toList();
        if (ok.isEmpty()) {
            return Set.of();
        }
        Map<UUID, String> requestIds = new HashMap<>();
        paid.forEach((id, p) -> requestIds.put(id, p.requestId()));
        var confirmed = bookings.confirm(ok, requestIds);
        log.info("CONFIRMED {} đơn: {}", confirmed.size(),
                ok.stream().filter(b -> confirmed.contains(b.id())).map(BookingQueries.Snapshot::code).toList());
        return confirmed;
    }

    public void onResult(String type, PaymentEvents.PaymentResult r) {
        switch (type) {
            case PaymentEvents.SUCCEEDED -> settlePaid(r);
            case PaymentEvents.FAILED -> bookings.backToPending(r.bookingId());
            case PaymentEvents.REFUNDED -> bookings.refunded(r.bookingId());
            default -> {
            }
        }
    }

    private void settlePaid(PaymentEvents.PaymentResult r) {
        var b = bookings.snapshot(r.bookingId()).orElse(null);
        if (b == null) {
            log.error("payment.succeeded cho đơn không tồn tại {} – hoàn tiền", r.bookingId());
            payment.refund(r.bookingId());
            return;
        }
        switch (b.status()) {
            case "CONFIRMED", "REFUNDED" -> {
                return;                                     // đã xử lý (event lặp)
            }
            case "REFUND_PENDING" -> {
                payment.refund(b.id());                    // lần trước hoàn tiền lỗi → thử lại
                return;
            }
            default -> {
            }
        }
        if (r.amount() != b.total()) {
            log.error("Đơn {} thu {} đ nhưng tổng {} đ – hoàn tiền", b.code(), r.amount(), b.total());
            refund(b.id(), "AMOUNT_MISMATCH");
            return;
        }
        // Lỗi mạng tới inventory → exception → consumer retry (DefaultErrorHandler backoff), không mất tiền của khách.
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (inventory.commit(b.eventId(), b.id(), b.items())) {
            bookings.confirm(List.of(b), requestId == null ? Map.of() : Map.of(b.id(), requestId));
            log.info("Đơn {} CONFIRMED ({} đ, {} vé)", b.code(), b.total(), b.ticketCount());
        } else {
            log.warn("Đơn {} đã trả tiền nhưng không còn đủ vé (trả muộn) – hoàn tiền", b.code());
            refund(b.id(), "SOLD_OUT_AFTER_PAYMENT");
        }
    }

    private void refund(UUID bookingId, String reason) {
        bookings.refundPending(bookingId, reason);
        payment.refund(bookingId);                         // payment.refunded → REFUNDED
    }
}
