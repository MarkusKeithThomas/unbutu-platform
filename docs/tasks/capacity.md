# Task – phục vụ tải tối đa trên máy `unbutu` (CAP)

Mục tiêu: **browse 1.000+ rps, purchase 25+ lượt/giây** trên đúng laptop hiện có, công nghệ gần production công ty.
Hiện tại: 1.500 rps / 30 lượt/giây (máy đã nóng) đo trong server; 300 rps đo từ ngoài qua HTTPS. Số đo, cách tính, nguồn: `docs/loadtest/2026-12-26-nang-luc-may.md`.

Quy tắc: **mỗi lần chỉ đổi 1 thứ → đo lại đúng 2 kịch bản → ghi 1 dòng vào bảng "Kết quả"**. Không tăng ≥ 10% thì lùi lại.
Tiêu chí PASS: browse p95 < 300 ms; purchase p95 < 1.500 ms và có QR p95 < 5 s; lỗi < 1%; bỏ lượt < 5%.

## Đang mở
Bằng chứng + thiết kế từng mục: `docs/loadtest/2026-12-27-ra-soat-kien-truc.md` (§3 theo số task). Làm từ trên xuống.

### Đợt 2 – luồng mua vé + độ nóng của máy
- [ ] **CAP-12 · Chốt vé sau thanh toán không dồn hàng** (ưu tiên 1): chặng booking đọc `payment.result.v1` chiếm phần lớn thời gian chờ ở ≥ 25/giây.
  a) ✔ 2026-12-27: `KAFKA_PAYMENT_CONCURRENCY` 3 → 6, 25/giây có QR p95 0,6–0,7 s. b) listener theo lô + `commit-batch` ở inventory: đã lên prod (`eba90d1`), **chờ đo lúc máy nóng**.
  Xong khi: 25/giây có QR p95 < 2 s, 2 lượt liền.
- [ ] **CAP-11 · Sau deploy máy yếu** – nguyên nhân đã đo: JIT chiếm 57–65% CPU của service backend, và release nào cũng khởi động lại cả 8 service.
  a) ✔ 2026-12-27: chỉ deploy service có thay đổi (đúng ở lần deploy thật: 5/8 service khởi động lại). b) tự làm nóng trước khi nhận khách. c) Java 25 + AOT cache.
  Xong khi: trong 2 phút sau rollout, purchase 10/giây PASS; đổi 1 service thì pod khác không restart.
- [ ] **CAP-13 · Giữ vé trước, ghi đơn một lần**: bớt 1 transaction mỗi đơn, khách gặp hết vé không ghi DB. **Cần người dùng đồng ý** đổi hành vi gọi lại cùng Idempotency-Key sau khi hết vé.
- [ ] **CAP-14 · Gộp câu SQL** ở tạo thanh toán (4 → 1 SELECT), checkout (2 → 1), CONFIRMED (4 → 1 + outbox); tạo đơn không đọc lại; giá + tên sự kiện nhớ 5 s.
  Đã lên prod cùng CAP-12b (`eba90d1`), chờ đo CPU mỗi lượt mua lúc máy nóng (mốc: ~0,10 s ở 30/giây sau CAP-12a).
- [ ] **CAP-17 · RAM booking** 512 → 768 MiB (như catalog, gateway): lên 91% giới hạn ở 35–40 lượt/giây, vượt là pod bị kill giữa lúc bán vé. Merge là booking khởi động lại → làm **sau** khi đo lúc nóng.
- [ ] **CAP-6 · Chặn tải thay vì sụp**: giới hạn lượt giữ vé đồng thời ở gateway → 429 + `Retry-After`; giao diện + k6 chờ QR lùi dần.
  Xong khi: bắn gấp 2 lần trần, lượng phục vụ được vẫn ≥ 90% trần và không pod nào restart.

### Đợt 2b – giảm chi phí nền (~0,8/4 luồng khi không có khách)
- [ ] **CAP-15 · Probe `exec` → `httpGet`/`tcpSocket`** cho Redpanda, Postgres, Redis. Đo CPU containerd lúc rảnh (nay 0,15 luồng).
- [ ] **CAP-8 · SigNoz ra khỏi máy** – **cần người dùng chọn nơi đặt** (máy khác ở nhà / VPS / SaaS). Bớt ~0,23 luồng lúc rảnh, ~0,45 khi đông, ~1,1 GB RAM.
  Chỉ đổi exporter của collector, không sửa service (ADR-0006).
- [ ] **CAP-16 · Bớt index bảng nóng**: `bookings` 11 index, `payments` 9; 0 UPDATE là HOT. Làm sau CAP-13 (lúc đó còn ít UPDATE hơn).
- [ ] **CAP-5b · Nén response ở gateway** (cache đã xong ở #92). Đo CPU trước/sau vì nén cũng tốn CPU.

### Đợt 3 – biên
- [ ] **CAP-9 · CDN trước gateway** – **cần người dùng chọn**: Cloudflare (cần tên miền; thay Funnel bằng Tunnel) hoặc Vercel (rewrite có cache
  theo `Cache-Control` của origin). API đã trả sẵn `Cache-Control: public` + `stale-while-revalidate`.
  Lợi thêm: bớt request tới `tailscaled` (đang tốn 0,6–0,86 core ở 400–500 rps để giải mã).
  Xong khi: tải lại trang sự kiện thấy header cache HIT và gateway không ghi thêm request.
- [ ] **CAP-10 · Phòng chờ** cho giờ mở bán: thả người vào theo đúng số lượt mua/giây đo được. Làm sau CAP-6.

## Kết quả
| Ngày | Thay đổi | browse PASS tới | purchase PASS tới | CPU máy | Ghi chú |
|---|---|---|---|---|---|
| 2026-11-22 | mốc cũ (compose) | 400 rps | 10/s | ~3,7/4 (purchase) | k6 chung máy |
| 2026-12-26 | trước CAP-2 (RAM 768 MiB) | 300 rps ¹ | – | 3,7/4 ở bậc 400 | k6 từ Mac |
| 2026-12-26 | CAP-2 (gateway + catalog) | **400 rps** ¹ | – | 2,8/4 ở bậc 400 | k6 từ Mac |
| 2026-12-26 | sau đợt 1 (CAP-0, `c76abdd`) | **500 rps** ² | **20/s** ² | 4/4 (purchase) | k6 trong server |
| 2026-12-26 | CAP-5 + CAP-7 (#92, `31a4870`) | **1.500 rps** ² | **25/s** ² ³ | 4/4 (purchase) · 2,9/4 (browse) | k6 trong server |
| 2026-12-27 | như trên, đo từ Mac qua HTTPS | **300 rps** (400–500 lúc đạt lúc không) | – | 1,8/4 | tailnet, Wi-Fi |
| 2026-12-27 | đo lại purchase (`4caeaf5`) | – | **25/s** ² (2 lượt, có QR p95 ~4 s) | 4/4 | k6 trong server |
| 2026-12-27 | CAP-12a: 6 luồng chốt vé | – | **30/s** ² ⁴ (2 lượt, có QR p95 1,0–1,5 s; chưa thử cao hơn) | 3,8/4 | k6 trong server |
| 2026-12-27 | CAP-12b + 14 (`eba90d1`), **ngay sau deploy** | – | 30/s ở lượt B, 20/s ở lượt A ² ⁵ | 4/4 | k6 trong server |

¹ Chỉ `GET /api/catalog/events`, chưa phải `browse` đủ 4 API.
² Không so được với các dòng "k6 từ Mac": không đi qua mạng và TLS.
⁴ Các service khác cũng nóng hơn lần đo trước → chưa tách được phần do 6 luồng.
⁵ Máy chưa nóng, không so được với dòng trên. Bán được cao nhất 36,4/giây nhưng có QR p95 6 s.
³ 1 lượt đo, khi JVM đã nóng; hai lượt ngay sau deploy đều FAIL (CAP-11).

## Đã xong
- 2026-12-27 · CAP-7b tách thành CAP-12, 13, 14; bỏ virtual threads (máy thiếu CPU, không thiếu luồng).
- 2026-12-26 · CAP-7 (một phần): đánh thức outbox sau commit, IPN giả lập gửi song song, bớt 1 query (#92). Có QR p95 ở 20/giây: 2,7 → 0,9 s.
- 2026-12-26 · CAP-5 (phần cache): `LocalResponseCache` 5 s (catalog), 1 s (availability); access log lấy mẫu 1/20 (#92, pro-ticket-workload #30).
- 2026-12-26 · CAP-0: đủ mốc browse + purchase. CAP-1 (dây LAN) bỏ: người dùng không có dây, nút web đo không qua Wi-Fi.
- 2026-12-26 · CAP-2: trace 5% + access log chỉ khi lỗi/chậm cho 7 service (chart #89; pro-ticket-workload #27, #28, #29). CPU quan sát ở 400 rps: 1,05 → 0,43 core.
  Chưa kiểm tiêu chí lúc purchase (< 0,3 core) – làm cùng CAP-0.
- 2026-12-26 · CAP-3: `make loadtest` chạy k6 trên Mac qua tailnet; sửa lỗi chấm điểm từng bậc (#90).
- 2026-12-26 · CAP-4: liveness gateway `timeoutSeconds` 10, `failureThreshold` 6 (pro-ticket-workload #27).
