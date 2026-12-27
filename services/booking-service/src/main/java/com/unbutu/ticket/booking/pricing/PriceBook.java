package com.unbutu.ticket.booking.pricing;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Bản sao giá + thông tin sự kiện từ catalog (qua catalog.event.v1). Snapshot có version → chỉ nhận bản mới hơn. */
@Repository
@RequiredArgsConstructor
public class PriceBook {

    public record Price(UUID ticketTypeId, UUID eventId, String name, long price, String status) {
    }

    public record EventInfo(UUID eventId, String title, String venue, Instant startsAt) {
    }

    private final JdbcClient jdbc;

    // Đơn nào cũng cần giá + tên sự kiện nhưng chúng gần như không đổi → nhớ 5 s trong RAM. Bảng này vốn đã trễ so với catalog
    // (đồng bộ qua Kafka); đổi giá / dừng bán có hiệu lực chậm thêm tối đa 5 s. Dừng bán còn được inventory kiểm lại lúc giữ vé.
    private final Cache<UUID, Price> priceCache = Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(5)).maximumSize(20_000).build();
    private final Cache<UUID, EventInfo> eventCache = Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(5)).maximumSize(5_000).build();

    void upsertPrice(UUID ticketTypeId, UUID eventId, String name, long price, String status, Instant version) {
        jdbc.sql("""
                        insert into ticket_type_prices (ticket_type_id, event_id, name, price, status, catalog_updated_at)
                        values (:tt, :event, :name, :price, :status, :ver)
                        on conflict (ticket_type_id) do update
                           set event_id = excluded.event_id, name = excluded.name, price = excluded.price,
                               status = excluded.status, deleted = false, catalog_updated_at = excluded.catalog_updated_at
                         where ticket_type_prices.catalog_updated_at < excluded.catalog_updated_at""")
                .param("tt", ticketTypeId).param("event", eventId).param("name", name).param("price", price)
                .param("status", status).param("ver", Timestamp.from(version))
                .update();
    }

    void markDeleted(UUID ticketTypeId) {
        jdbc.sql("update ticket_type_prices set deleted = true where ticket_type_id = :tt").param("tt", ticketTypeId).update();
    }

    void upsertEvent(UUID eventId, String title, String venue, Instant startsAt, boolean hidden, Instant version) {
        jdbc.sql("""
                        insert into event_info (event_id, title, venue, starts_at, hidden, catalog_updated_at)
                        values (:id, :title, :venue, :starts, :hidden, :ver)
                        on conflict (event_id) do update
                           set title = excluded.title, venue = excluded.venue, starts_at = excluded.starts_at,
                               hidden = excluded.hidden, catalog_updated_at = excluded.catalog_updated_at
                         where event_info.catalog_updated_at < excluded.catalog_updated_at""")
                .param("id", eventId).param("title", title).param("venue", venue)
                .param("starts", startsAt == null ? null : Timestamp.from(startsAt)).param("hidden", hidden)
                .param("ver", Timestamp.from(version))
                .update();
    }

    /** Giá hiện hành của các hạng vé (chưa xoá). Thiếu hạng nào → không có trong kết quả. */
    public List<Price> prices(Collection<UUID> ticketTypeIds) {
        return cached(priceCache, ticketTypeIds, Price::ticketTypeId, ids -> jdbc.sql("""
                        select ticket_type_id, event_id, name, price, status from ticket_type_prices
                        where ticket_type_id in (:ids) and not deleted""")
                .param("ids", ids)
                .query((rs, i) -> new Price(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getLong(4), rs.getString(5)))
                .list());
    }

    /** Lấy từ RAM, thiếu cái nào mới đọc DB cái đó. Không nhớ kết quả "không có" → sự kiện mới tạo thấy được ngay. */
    private static <V> List<V> cached(Cache<UUID, V> cache, Collection<UUID> ids, Function<V, UUID> key,
                                      Function<Collection<UUID>, List<V>> load) {
        List<V> found = new ArrayList<>(cache.getAllPresent(ids).values());
        if (found.size() < Set.copyOf(ids).size()) {
            var have = found.stream().map(key).collect(Collectors.toSet());
            for (V v : load.apply(ids.stream().filter(id -> !have.contains(id)).distinct().toList())) {
                cache.put(key.apply(v), v);
                found.add(v);
            }
        }
        return found;
    }

    public Optional<EventInfo> event(UUID eventId) {
        return events(List.of(eventId)).stream().findFirst();
    }

    public List<EventInfo> events(Collection<UUID> eventIds) {
        if (eventIds.isEmpty()) {
            return List.of();
        }
        return cached(eventCache, eventIds, EventInfo::eventId, ids -> jdbc.sql("select event_id, title, venue, starts_at from event_info where event_id in (:ids)")
                .param("ids", ids)
                .query((rs, i) -> new EventInfo(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant()))
                .list());
    }
}
