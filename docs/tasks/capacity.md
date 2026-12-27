# Task – phục vụ tải tối đa trên máy `unbutu` (CAP)

Mục tiêu: **browse 1.000+ rps, purchase 25+ lượt/giây** trên đúng laptop hiện có, công nghệ gần production công ty.
Hiện tại: 1.500 rps / 25 lượt/giây đo trong server; 300 rps đo từ ngoài qua HTTPS. Số đo, cách tính, nguồn: `docs/loadtest/2026-12-26-nang-luc-may.md`.

Quy tắc: **mỗi lần chỉ đổi 1 thứ → đo lại đúng 2 kịch bản → ghi 1 dòng vào bảng "Kết quả"**. Không tăng ≥ 10% thì lùi lại.
Tiêu chí PASS: browse p95 < 300 ms; purchase p95 < 1.500 ms và có QR p95 < 5 s; lỗi < 1%; bỏ lượt < 5%.

## Đang mở
### Đợt 2 – code + tách tải nền
- [ ] **CAP-11 · Sau deploy máy yếu nhiều phút** (ưu tiên 1): lượt mua vé đầu sau deploy chỉ đạt 3,7/giây ở bậc 10, lượt ba mới PASS 25/giây.
  27/12: pod chạy không 12–18 phút vẫn FAIL ở 15/giây → chờ không đủ, phải có lượt mua chạy qua.
  Đo: profile JFR lúc nguội (local, giới hạn CPU như prod) để biết có đúng là JIT không. Hướng: Java 25 + AOT cache (Spring Boot hỗ trợ từ Java 25;
  muốn lợi cả lúc chạy thì training run phải giống tải thật), hoặc tự làm nóng trước khi pod nhận khách.
  Xong khi: trong 2 phút sau rollout, purchase 10/giây PASS.
- [ ] **CAP-5b · Nén response ở gateway** (cache đã xong ở #92). Đo CPU trước/sau vì nén cũng tốn CPU.
- [ ] **CAP-6 · Chặn tải thay vì sụp**: rate limit theo IP/tài khoản (Redis) + giới hạn request đồng thời, vượt → 429 nhanh.
  Xong khi: bắn gấp 2 lần trần, lượng phục vụ được vẫn ≥ 90% trần và không pod nào restart.
- [ ] **CAP-7b · Luồng mua vé nhẹ hơn, phần còn lại**: virtual threads cùng Java 25; giảm hỏi lặp chờ QR; consumer Kafka xử lý theo lô.
  JFR (local) không thấy điểm nóng đơn lẻ: CPU rải đều Kafka, Jackson, Spring MVC, OTel agent. Mỗi ý 1 PR.
- [ ] **CAP-8 · SigNoz ra khỏi máy** – **cần người dùng chọn nơi đặt** (máy khác ở nhà / VPS / SaaS). Giải phóng ~0,3 core + ~1,1 GB RAM lúc rảnh,
  nhiều hơn khi có tải. Chỉ đổi exporter của collector, không sửa service (ADR-0006).

### Đợt 3 – biên
- [ ] **CAP-9 · CDN trước gateway** – **cần người dùng chọn**: Cloudflare (cần tên miền; thay Funnel bằng Tunnel) hoặc Vercel (rewrite có cache
  theo `Cache-Control` của origin). API đã trả sẵn `Cache-Control: public` + `stale-while-revalidate`.
  Lợi thêm: bớt request tới `tailscaled` (đang tốn 0,6–0,86 core ở 400–500 rps để giải mã).
  Xong khi: tải lại trang sự kiện thấy header cache HIT và gateway không ghi thêm request.
- [ ] **CAP-10 · Phòng chờ** cho giờ mở bán: thả người vào theo đúng số lượt mua/giây đo được. Làm sau khi có số của CAP-7.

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

¹ Chỉ `GET /api/catalog/events`, chưa phải `browse` đủ 4 API.
² Không so được với các dòng "k6 từ Mac": không đi qua mạng và TLS.
³ 1 lượt đo, khi JVM đã nóng; hai lượt ngay sau deploy đều FAIL (CAP-11).

## Đã xong
- 2026-12-26 · CAP-7 (một phần): đánh thức outbox sau commit, IPN giả lập gửi song song, bớt 1 query (#92). Có QR p95 ở 20/giây: 2,7 → 0,9 s.
- 2026-12-26 · CAP-5 (phần cache): `LocalResponseCache` 5 s (catalog), 1 s (availability); access log lấy mẫu 1/20 (#92, pro-ticket-workload #30).
- 2026-12-26 · CAP-0: đủ mốc browse + purchase. CAP-1 (dây LAN) bỏ: người dùng không có dây, nút web đo không qua Wi-Fi.
- 2026-12-26 · CAP-2: trace 5% + access log chỉ khi lỗi/chậm cho 7 service (chart #89; pro-ticket-workload #27, #28, #29). CPU quan sát ở 400 rps: 1,05 → 0,43 core.
  Chưa kiểm tiêu chí lúc purchase (< 0,3 core) – làm cùng CAP-0.
- 2026-12-26 · CAP-3: `make loadtest` chạy k6 trên Mac qua tailnet; sửa lỗi chấm điểm từng bậc (#90).
- 2026-12-26 · CAP-4: liveness gateway `timeoutSeconds` 10, `failureThreshold` 6 (pro-ticket-workload #27).
