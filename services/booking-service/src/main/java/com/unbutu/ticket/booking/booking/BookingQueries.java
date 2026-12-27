package com.unbutu.ticket.booking.booking;

import com.unbutu.ticket.events.booking.BookingEvents;
import com.unbutu.ticket.outbox.Outbox;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Cửa công khai cho các package khác (quyết toán thanh toán) – repository giữ package-private. */
@Component
@RequiredArgsConstructor
public class BookingQueries {

    public record Snapshot(UUID id, String code, UUID eventId, String status, long total, int ticketCount,
                           List<BookingEvents.Item> lines) {

        /** Hạng vé → số lượng. */
        public Map<UUID, Integer> items() {
            Map<UUID, Integer> items = new LinkedHashMap<>();
            lines.forEach(l -> items.merge(l.ticketTypeId(), l.quantity(), Integer::sum));
            return items;
        }
    }

    private final BookingRepository repo;
    private final Outbox outbox;

    public Optional<Snapshot> snapshot(UUID id) {
        return Optional.ofNullable(snapshots(List.of(id)).get(id));
    }

    public Map<UUID, Snapshot> snapshots(Collection<UUID> ids) {
        var items = repo.items(ids);
        Map<UUID, Snapshot> out = new LinkedHashMap<>();
        for (var r : repo.findByIds(ids)) {
            var lines = items.getOrDefault(r.id(), List.of()).stream()
                    .map(i -> new BookingEvents.Item(i.ticketTypeId(), i.name(), i.unitPrice(), i.quantity())).toList();
            out.put(r.id(), new Snapshot(r.id(), r.code(), r.eventId(), r.status(), r.total(), r.ticketCount(), lines));
        }
        return out;
    }

    public void backToPending(UUID id) {
        repo.backToPending(id);
    }

    /**
     * → CONFIRMED + ghi booking.confirmed vào outbox trong CÙNG transaction: commit thì chắc chắn có event, rollback thì
     * cả hai cùng mất. Event lặp (payment.succeeded đến 2 lần) → UPDATE không đổi dòng nào → không phát lần 2.
     *
     * @param requestIds mã đơn → requestId của lần thanh toán (để log của notification nối được với request gốc)
     * @return các đơn vừa được xác nhận
     */
    @Transactional
    public Set<UUID> confirm(Collection<Snapshot> bookings, Map<UUID, String> requestIds) {
        Map<UUID, List<BookingEvents.Item>> lines = new HashMap<>();   // dòng vé không đổi sau khi tạo đơn → dùng lại, không đọc lại
        bookings.forEach(b -> lines.put(b.id(), b.lines()));
        var confirmed = repo.confirm(lines.keySet());
        outbox.appendAll(BookingEvents.TOPIC, BookingEvents.CONFIRMED, confirmed.stream()
                .map(r -> new Outbox.Message(r.id(), new BookingEvents.BookingConfirmed(
                        r.id(), r.code(), r.userId(), r.eventId(), r.eventTitle(), r.venue(), r.startsAt(),
                        r.buyerName(), r.buyerEmail(), r.buyerPhone(), r.total(), r.paymentMethod(), lines.get(r.id()),
                        r.confirmedAt()), requestIds.get(r.id())))
                .toList());
        return confirmed.stream().map(BookingRepository.ConfirmedRow::id).collect(Collectors.toSet());
    }

    public void refundPending(UUID id, String reason) {
        repo.refundPending(id, reason);
    }

    public void refunded(UUID id) {
        repo.refunded(id);
    }
}
