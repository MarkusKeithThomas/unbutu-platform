package com.unbutu.ticket.platform;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;

/**
 * Log "service này đang nghẽn ở đâu". Cần vì lúc quá tải request kẹt TRƯỚC khi tới access log (hàng đợi socket, event loop)
 * → log từng request trông vẫn bình thường (load test 2026-11-29: k6 thấy p99 23 s, gateway chỉ ghi tối đa 2,2 s).
 * <p>
 * Mỗi {@value #WINDOW_SECONDS} s kiểm 1 lần trên luồng riêng; chỉ ghi WARN khi vượt ngưỡng: ngay khi nguyên nhân đổi, sau đó
 * nhắc lại mỗi phút; hết nghẽn ghi 1 dòng INFO. Lọc trên SigNoz: {@code pressure.cause}.
 */
public class JvmPressureMonitor implements ApplicationListener<ApplicationReadyEvent>, AutoCloseable {

    /** Nguồn áp lực riêng của từng loại service (pool DB, luồng Tomcat…). Trả {@code null} = bình thường. */
    @FunctionalInterface
    public interface Check {
        Finding check();
    }

    /** @param cause mã ngắn để lọc/group (cpu, memory, db_pool…); @param detail số liệu cho người đọc */
    public record Finding(String cause, String detail) {
    }

    private static final Logger log = LoggerFactory.getLogger(JvmPressureMonitor.class);

    private static final int WINDOW_SECONDS = 10;
    private static final long REPEAT_NANOS = 60_000_000_000L;
    private static final double CPU_MAX = 0.90;
    private static final double MEMORY_MAX = 0.90;
    private static final double GC_MAX = 0.10;
    private static final long STALL_MAX_MS = 250;

    private final List<Check> checks;
    private Thread thread;

    private long lastGcMs;
    private String lastCauses = "";
    private long lastLogAt;

    public JvmPressureMonitor(List<Check> checks) {
        this.checks = checks;
    }

    /** Bắt đầu khi service đã sẵn sàng: lúc khởi động CPU luôn cao, không phải nghẽn. */
    @Override
    public synchronized void onApplicationEvent(ApplicationReadyEvent event) {
        if (thread == null) {
            lastGcMs = gcMillis();
            thread = Thread.ofPlatform().daemon().name("pressure-monitor").start(this::run);
        }
    }

    @Override
    public synchronized void close() {
        if (thread != null) {
            thread.interrupt();
        }
    }

    private void run() {
        try {
            while (true) {
                long windowStart = System.nanoTime();
                long stallMs = 0;
                for (int i = 0; i < WINDOW_SECONDS; i++) {
                    long t = System.nanoTime();
                    Thread.sleep(1000);
                    // Ngủ 1 s mà dậy trễ = luồng sẵn sàng chạy nhưng phải chờ CPU (hoặc JVM dừng vì GC).
                    stallMs = Math.max(stallMs, (System.nanoTime() - t) / 1_000_000 - 1000);
                }
                try {
                    report(evaluate(stallMs, (System.nanoTime() - windowStart) / 1_000_000));
                } catch (RuntimeException e) {
                    log.debug("Không đọc được số liệu áp lực: {}", e.toString());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();   // service đang tắt
        }
    }

    private List<Finding> evaluate(long stallMs, long windowMs) {
        List<Finding> found = new ArrayList<>();
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            double machine = os.getCpuLoad();
            if (machine >= CPU_MAX) {
                found.add(new Finding("cpu", "CPU máy %d%% (riêng service này %d%%)"
                        .formatted(pct(machine), pct(Math.max(0, os.getProcessCpuLoad())))));
            }
        }
        if (stallMs >= STALL_MAX_MS) {
            found.add(new Finding("stall", "luồng phải chờ CPU/GC tới %d ms".formatted(stallMs)));
        }
        long gc = gcMillis();
        double gcRatio = (double) (gc - lastGcMs) / windowMs;
        lastGcMs = gc;
        if (gcRatio >= GC_MAX) {
            found.add(new Finding("gc", "GC chiếm %d%% thời gian".formatted(pct(gcRatio))));
        }
        double heap = heapAfterGc();
        if (heap >= MEMORY_MAX) {
            found.add(new Finding("heap", "heap còn %d%% sau GC".formatted(pct(heap))));
        }
        double container = containerMemory();
        if (container >= MEMORY_MAX) {
            found.add(new Finding("memory", "RAM container %d%% giới hạn – sắp bị OOMKilled".formatted(pct(container))));
        }
        for (Check c : checks) {
            Finding f = c.check();
            if (f != null) {
                found.add(f);
            }
        }
        return found;
    }

    private void report(List<Finding> found) {
        String causes = found.stream().map(Finding::cause).collect(Collectors.joining(","));
        long now = System.nanoTime();
        if (causes.isEmpty()) {
            if (!lastCauses.isEmpty()) {
                log.info("HẾT NGHẼN (trước đó: {})", lastCauses);
            }
        } else if (!causes.equals(lastCauses) || now - lastLogAt >= REPEAT_NANOS) {
            log.atWarn()
                    .addKeyValue("pressure.cause", causes)
                    .log("NGHẼN [{}]: {}", causes, found.stream().map(Finding::detail).collect(Collectors.joining(" · ")));
            lastLogAt = now;
        }
        lastCauses = causes;
    }

    private static long gcMillis() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(GarbageCollectorMXBean::getCollectionTime).filter(t -> t > 0).sum();
    }

    /** Vùng heap lớn nhất (old gen) còn bao nhiêu % ngay sau lần GC gần nhất – rác đã dọn nên đây là RAM thật sự cần. */
    private static double heapAfterGc() {
        double max = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            MemoryUsage after = pool.getType() == MemoryType.HEAP ? pool.getCollectionUsage() : null;
            if (after != null && after.getMax() > 0 && (pool.getName().contains("Old") || pool.getName().contains("Tenured"))) {
                max = Math.max(max, (double) after.getUsed() / after.getMax());
            }
        }
        return max;
    }

    /** RAM không thu hồi được (anon) / giới hạn container (cgroup v2). Không ở trong container hoặc không giới hạn → 0. */
    private static double containerMemory() {
        try {
            String max = Files.readString(Path.of("/sys/fs/cgroup/memory.max")).strip();
            if ("max".equals(max)) {
                return 0;
            }
            for (String line : Files.readAllLines(Path.of("/sys/fs/cgroup/memory.stat"))) {
                if (line.startsWith("anon ")) {
                    return Double.parseDouble(line.substring(5)) / Double.parseDouble(max);
                }
            }
        } catch (IOException | NumberFormatException e) {
            // macOS / cgroup v1: không có file này.
        }
        return 0;
    }

    static int pct(double ratio) {
        return (int) Math.round(ratio * 100);
    }
}
