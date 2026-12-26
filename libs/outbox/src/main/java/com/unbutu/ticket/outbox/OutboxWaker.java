package com.unbutu.ticket.outbox;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Đánh thức {@link OutboxRelay} ngay sau khi transaction nghiệp vụ commit, thay vì chờ tới nhịp poll kế tiếp.
 * Gom các lần gọi trong {@code outbox.wake-delay} thành 1 lần chạy → tải cao vẫn gửi theo lô.
 * Poll định kỳ vẫn chạy: lưới an toàn khi tiến trình chết giữa commit và đánh thức, hoặc broker vừa lỗi.
 */
class OutboxWaker implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(OutboxWaker.class);

    private final OutboxRelay relay;
    private final long delayMs;
    private final AtomicBoolean queued = new AtomicBoolean();
    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("outbox-waker").factory());

    OutboxWaker(OutboxRelay relay, Duration delay) {
        this.relay = relay;
        this.delayMs = delay.toMillis();
    }

    void wake() {
        if (!queued.compareAndSet(false, true)) {
            return;   // đã có 1 lần chạy sắp tới, nó sẽ đọc luôn event này
        }
        try {
            executor.schedule(this::run, delayMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            queued.set(false);   // service đang tắt – event chờ trong bảng, lần khởi động sau gửi
        }
    }

    private void run() {
        queued.set(false);   // đặt TRƯỚC khi đọc bảng: event commit từ lúc này trở đi sẽ xếp lần chạy mới
        try {
            relay.publishPending();
        } catch (RuntimeException e) {
            log.warn("Outbox: đánh thức lỗi, chờ nhịp poll kế tiếp: {}", e.toString());
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
