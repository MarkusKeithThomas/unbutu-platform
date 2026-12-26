# Runbook: hệ thống gãy / nghẽn ở đâu

Dùng khi load test FAIL, API chậm hoặc lỗi. Đi từ trên xuống, dừng ở bước đầu tiên có dấu hiệu.
SigNoz (chỉ tailnet): `https://unbutu.tail3c11f4.ts.net:8443`. Chọn khung giờ **đúng lúc sự cố** trước.

## 1. Log: lọc gì trong SigNoz → Logs
Thêm cột: `service.name`, `trace_id`, `requestId` (timestamp có sẵn). Lưu thành View "Sự cố".

| Muốn biết | Bộ lọc |
|---|---|
| Service nào đang nghẽn, vì gì | `body CONTAINS 'NGHẼN'` (group by `service.name`, `pressure.cause`) |
| Service nào gãy, nhìn từ gateway | `service.name = 'api-gateway' AND severity_text = 'WARN'` → cột `upstream`, `failure` |
| Service A gọi B lỗi/chậm | `body CONTAINS 'GỌI '` → cột `upstream` = B |
| Chuỗi sau thanh toán (Kafka) | `body CONTAINS 'KAFKA '` hoặc `body CONTAINS 'OUTBOX DỒN'` |
| Pod bị giết / probe fail / restart | `log.logger = 'k8s.event'` |
| Toàn bộ đường đi của 1 request | `requestId = '<id>'` (header `X-Request-Id` trong response) |
| Một giao dịch từ IPN tới vé QR | `requestId = 'ipn-<mã giao dịch>'`, vd. `ipn-ORD-101533-1` (ngân hàng giả lập) |

### Đọc dòng `NGHẼN [mã]`
| Mã | Nghĩa | Xử lý |
|---|---|---|
| `cpu` | CPU máy ≥ 90%. Số trong ngoặc là phần của riêng service này | Xem bước 2: ai đang ăn CPU |
| `stall` | Luồng sẵn sàng chạy mà phải chờ ≥ 250 ms | Đi cùng `cpu` = thiếu CPU; đi cùng `gc` = GC dừng JVM |
| `gc` / `heap` | GC ≥ 10% thời gian / heap ≥ 90% sau GC | Tăng RAM hoặc tìm rò rỉ bộ nhớ |
| `memory` | RAM container ≥ 90% giới hạn | Sắp **OOMKilled**: tăng `resources.limits.memory` |
| `db_pool` | Có luồng chờ kết nối DB | Query chậm hoặc pool nhỏ: xem bước 4 |
| `http_threads` | ≥ 80% luồng Tomcat bận | Service phía sau chậm (tìm `GỌI … CHẬM`) |

### Dòng nào có đủ trace_id + requestId?
| Nguồn log | service.name | timestamp | trace_id | requestId |
|---|---|---|---|---|
| Request HTTP | ✔ | ✔ | ✔ | ✔ UUID do gateway sinh |
| Xử lý event Kafka | ✔ | ✔ | ✔ (trace của lần gửi Kafka, **khác** trace của request gốc) | ✔ **cùng** id với request sinh ra event |
| Job định kỳ | ✔ | ✔ | ✔ | ✔ `job-<uuid>`, mỗi lần chạy 1 id |
| `NGHẼN`, khởi động, sự kiện k8s, Postgres/Redis/Redpanda | ✔ | ✔ | – | – (không thuộc request nào) |

→ Qua Kafka phải lọc bằng `requestId`, không phải `trace_id`.

**Khi service đã bật CAP-2** (`tracesSampleRatio`, `logLevels` trong `pro-ticket-workload/prod/k8s/values/<svc>.yaml`): chỉ ~5% request có trace,
và service sau gateway chỉ ghi access log khi lỗi (5xx) hoặc chậm. Gateway chỉ ghi 1/20 GET thành công và nhanh (`ACCESS_LOG_SAMPLE`); lỗi, chậm
và request ghi luôn có log. Nghi cache trả dữ liệu cũ: đặt `GATEWAY_CACHE_ENABLED: "false"` ở env của gateway. `trace_id` có trong log không có nghĩa là
mở được trace đó. Cần trace đủ để tìm lỗi: tạm đặt `tracesSampleRatio: "1"` ở `api-gateway` (service sau theo quyết định của gateway).

## 2. CPU / RAM của máy – nghi phạm số 1 (chỉ 2 nhân thật, 4 luồng)
```bash
ssh unbutu 'top -b -d 5 -n 2 | awk "/^top/{n++} n==2" | head -20'   # %idle < 10 = hết CPU
ssh unbutu 'sudo k3s kubectl top pods -A --sort-by=cpu | head'       # pod
ssh unbutu 'docker stats --no-stream'                                # SigNoz (ClickHouse > 50% lúc rảnh là bất thường)
ssh unbutu 'sudo k3s kubectl -n prod get pods'                       # RESTARTS tăng = bị giết giữa chừng
ssh unbutu 'sudo k3s kubectl -n prod describe pod <pod> | grep -A6 "Last State"'   # OOMKilled / 143 (bị dừng)
```
SigNoz: dashboard **Host Metrics**, `k8s.pod.cpu.usage`, `k8s.pod.memory.working_set`.

## 3. Request chậm ở chặng nào – SigNoz → Traces
Mở 1 trace chậm, so thời gian span của gateway với span của service phía sau:
- Gateway lâu, service phía sau nhanh → **chờ ở gateway / thiếu CPU** (load test 2026-11-29: 156 ms so với 5 ms).
- Service lâu, span DB/Redis ngắn → code của service hoặc chờ pool DB.
- Span DB lâu → bước 4.
- k6 báo chậm hơn nhiều so với **mọi** span → request kẹt trước khi vào app (hàng đợi socket): tìm `NGHẼN`.

## 4. Postgres · Redis · Kafka
```bash
ssh unbutu "sudo k3s kubectl -n infra exec postgres-0 -- sh -c 'psql -U \$POSTGRES_USER -c \"select datname, state, wait_event_type, count(*) from pg_stat_activity group by 1,2,3 order by 4 desc\"'"
ssh unbutu 'sudo k3s kubectl -n infra exec redis-0 -- redis-cli slowlog get 5'
ssh unbutu 'sudo k3s kubectl -n infra exec redpanda-0 -- rpk group describe booking-service notification-service inventory-service'   # LAG
```
SigNoz: dashboard **Service RED + JVM** (HikariCP, Kafka lag). `KAFKA ĐỌC TRỄ` = consumer không theo kịp.

## 5. Chính k6
Bậc FAIL vì `dropped` mà p95 thấp → k6 hết VU/CPU (bị giới hạn 1 core), không phải hệ thống gãy. Đọc thêm `loadtest.md`.
`purchase` tính bằng **lượt mua/giây**: 1 lượt ≈ 6 request trở lên, đừng so trực tiếp với rps của `browse`.

## Ngưỡng
`platform.log.slow-ms` (mặc định 1000; env `PLATFORM_LOG_SLOW_MS`): request / lời gọi / message lâu hơn → WARN.
Tắt log `NGHẼN`: `PLATFORM_PRESSURE_ENABLED=false`. Code: `libs/platform-starter`, gateway `AccessLogWebFilter`.
