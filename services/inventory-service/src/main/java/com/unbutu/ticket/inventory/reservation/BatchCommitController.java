package com.unbutu.ticket.inventory.reservation;

import com.unbutu.ticket.inventory.reservation.ReservationRequest.Item;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Chốt vé theo lô (nội bộ, gateway không route): booking gom các đơn vừa thanh toán xong. Luôn trả 200 kèm kết quả từng đơn;
 * gọi lại cả lô an toàn (idempotent theo reservationId).
 */
@RestController
@RequiredArgsConstructor
class BatchCommitController {

    record Entry(@NotNull UUID eventId, @NotNull UUID reservationId, @NotEmpty @Size(max = 10) List<@Valid Item> items) {
    }

    record BatchRequest(@NotEmpty @Size(max = 200) List<@Valid Entry> reservations) {
    }

    record EntryResult(UUID reservationId, CommitService.Outcome status, UUID ticketTypeId) {
    }

    record BatchResponse(List<EntryResult> results) {
    }

    private final CommitService commits;

    @PostMapping("/internal/reservations/commit-batch")
    BatchResponse commit(@Valid @RequestBody BatchRequest req) {
        var results = commits.commitAll(req.reservations().stream().map(e -> {
            Map<UUID, Integer> items = new LinkedHashMap<>();
            e.items().forEach(i -> items.merge(i.ticketTypeId(), i.quantity(), Integer::sum));
            return new CommitService.Request(e.eventId(), e.reservationId(), items);
        }).toList());
        return new BatchResponse(results.entrySet().stream()
                .map(r -> new EntryResult(r.getKey(), r.getValue().outcome(), r.getValue().ticketTypeId())).toList());
    }
}
