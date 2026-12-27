package com.unbutu.ticket.inventory.reservation;

import com.unbutu.ticket.inventory.stock.StockLedger;
import com.unbutu.ticket.inventory.stock.StockStore;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Chốt vé sau khi thanh toán thành công. Thứ tự: đã chốt? → Redis (xoá hold / lấy lại khi trả muộn) → sổ cái Postgres
 * (UPDATE có điều kiện + ghi commits, 1 transaction). Sổ cái từ chối → trả lại Redis → SOLD_OUT (booking hoàn tiền).
 * Postgres là chốt chặn cuối: dù Redis từng mất hold và bán lại, sold không bao giờ vượt tổng.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommitService {

    public enum Outcome { COMMITTED, SOLD_OUT }

    public record Result(Outcome outcome, UUID ticketTypeId) {
    }

    private static final class LedgerRejected extends RuntimeException {
        final UUID ticketTypeId;

        LedgerRejected(UUID tt) {
            super(null, null, false, false);
            this.ticketTypeId = tt;
        }
    }

    private final StockStore store;
    private final StockLedger ledger;
    private final TransactionTemplate tx;

    public Result commit(UUID eventId, UUID reservationId, Map<UUID, Integer> items) {
        if (ledger.isCommitted(reservationId)) {
            return new Result(Outcome.COMMITTED, null);           // chốt lại (retry / event lặp) → idempotent
        }
        var redis = store.commit(eventId, reservationId, items);
        if ("SOLD_OUT".equals(redis.outcome())) {
            log.warn("Chốt vé {}: hold đã mất và không còn đủ vé ({})", reservationId, redis.ticketTypeId());
            return new Result(Outcome.SOLD_OUT, redis.ticketTypeId());
        }
        return settle(eventId, reservationId, items, "LATE".equals(redis.outcome()));
    }

    /** Phần sổ cái của 1 đơn, sau khi Redis đã trừ. */
    private Result settle(UUID eventId, UUID reservationId, Map<UUID, Integer> items, boolean late) {
        try {
            tx.executeWithoutResult(s -> {
                ledger.recordCommit(reservationId, eventId, late);
                items.forEach(this::addSold);
            });
        } catch (LedgerRejected e) {
            store.compensate(eventId, items);
            log.error("Chốt vé {}: SỔ CÁI từ chối (sold + qty > tổng) hạng {} – Redis đã lệch, hoàn tiền", reservationId, e.ticketTypeId);
            return new Result(Outcome.SOLD_OUT, e.ticketTypeId);
        } catch (DuplicateKeyException race) {
            // Request song song đã chốt trước: cả hai cùng trừ Redis 1 lần, chỉ 1 lần là bán thật → trả lại lần của mình.
            store.compensate(eventId, items);
            return new Result(Outcome.COMMITTED, null);
        }
        log.info("Chốt vé {} ({}): {}", reservationId, late ? "trả muộn, lấy lại từ số còn" : "từ hold", items);
        return new Result(Outcome.COMMITTED, null);
    }

    private void addSold(UUID ticketTypeId, int qty) {
        if (!ledger.addSold(ticketTypeId, qty)) {
            throw new LedgerRejected(ticketTypeId);
        }
    }

    public record Request(UUID eventId, UUID reservationId, Map<UUID, Integer> items) {
    }

    private record Taken(Request req, boolean late) {
    }

    /**
     * Chốt nhiều đơn: 1 SELECT + 1 lượt Redis mỗi sự kiện + 1 transaction, dòng {@code stock} chỉ bị khoá 1 lần cho cả lô.
     * Cùng ý nghĩa với gọi {@link #commit} từng đơn: đơn hết vé không ảnh hưởng đơn khác, gọi lại cả lô vẫn an toàn.
     */
    public Map<UUID, Result> commitAll(Collection<Request> batch) {
        Map<UUID, Request> todo = new LinkedHashMap<>();
        batch.forEach(r -> todo.putIfAbsent(r.reservationId(), r));
        Map<UUID, Result> out = new HashMap<>();
        for (UUID done : ledger.committed(List.copyOf(todo.keySet()))) {
            out.put(done, new Result(Outcome.COMMITTED, null));
            todo.remove(done);
        }
        List<Taken> taken = new ArrayList<>(todo.size());
        todo.values().stream().collect(Collectors.groupingBy(Request::eventId)).forEach((eventId, reqs) -> {
            var results = store.commitAll(eventId, reqs.stream().map(r -> new StockStore.CommitItem(r.reservationId(), r.items())).toList());
            for (int i = 0; i < reqs.size(); i++) {
                var r = results.get(i);
                if ("SOLD_OUT".equals(r.outcome())) {
                    log.warn("Chốt vé {}: hold đã mất và không còn đủ vé ({})", reqs.get(i).reservationId(), r.ticketTypeId());
                    out.put(reqs.get(i).reservationId(), new Result(Outcome.SOLD_OUT, r.ticketTypeId()));
                } else {
                    taken.add(new Taken(reqs.get(i), "LATE".equals(r.outcome())));
                }
            }
        });
        if (taken.isEmpty()) {
            return out;
        }
        try {
            tx.executeWithoutResult(s -> {
                ledger.recordCommits(taken.stream()
                        .map(t -> new StockLedger.Commit(t.req().reservationId(), t.req().eventId(), t.late())).toList());
                Map<UUID, Integer> sum = new TreeMap<>();         // thứ tự cố định → 2 lô song song không khoá chéo nhau
                taken.forEach(t -> t.req().items().forEach((tt, q) -> sum.merge(tt, q, Integer::sum)));
                sum.forEach(this::addSold);
            });
            taken.forEach(t -> out.put(t.req().reservationId(), new Result(Outcome.COMMITTED, null)));
            log.info("Chốt vé theo lô: {} đơn ({} trả muộn)", taken.size(), taken.stream().filter(Taken::late).count());
        } catch (LedgerRejected | DuplicateKeyException e) {      // 1 đơn vướng → chốt riêng từng đơn, đơn khác vẫn qua
            taken.forEach(t -> out.put(t.req().reservationId(),
                    settle(t.req().eventId(), t.req().reservationId(), t.req().items(), t.late())));
        }
        return out;
    }
}
