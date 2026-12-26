# Task – phục vụ tải tối đa trên máy `unbutu` (CAP)

Mục tiêu: **browse 1.000+ rps, purchase 25+ lượt/giây** trên đúng laptop hiện có, công nghệ gần production công ty.
Mốc trước đợt 1: 400 rps / 10 lượt/giây. Số đo, cách tính, nguồn: `docs/loadtest/2026-12-26-nang-luc-may.md`.

Quy tắc: **mỗi lần chỉ đổi 1 thứ → đo lại đúng 2 kịch bản → ghi 1 dòng vào bảng "Kết quả"**. Không tăng ≥ 10% thì lùi lại.
Tiêu chí PASS: browse p95 < 300 ms; purchase p95 < 1.500 ms và có QR p95 < 5 s; lỗi < 1%; bỏ lượt < 5%.

## Đang mở
### Đợt 0 – có mốc sạch (bắt buộc trước)
- [ ] **CAP-0 · Đo mốc bằng 2 kịch bản chuẩn** (#26 đã merge: catalog + gateway 768 MiB)
  1. Approve bản deploy có #90 (sửa chấm điểm từng bậc).
  2. Tạo 1 sự kiện đang bán (`/admin`): prod **chưa có sự kiện nào** nên `browse` dừng ngay ở setup.
  3. `/admin/loadtest`: browse `100,200,300,400,500,600` rồi purchase `5,10,15,20`, 30 s/bậc.
  Xong khi: dòng "sau đợt 1" của bảng "Kết quả" có đủ browse + purchase.

### Đợt 1 – cấu hình, gần như không sửa code
- [ ] **CAP-1 · Cắm dây LAN** cho server (người dùng); Mac cũng cắm dây lúc đo. Wi-Fi có lúc giật 130–140 ms ở cả hai đầu nên p95 đo từ Mac chưa tin được.
  Xong khi: `ip -br link show enp8s0` = UP và route mặc định đi qua nó.

### Đợt 2 – code + tách tải nền
- [ ] **CAP-5 · Cache + nén ở gateway**: `LocalResponseCache` cho GET `/api/catalog/events/**` (và availability 1 s), bật nén.
  Chú ý: gateway cache không xoá được khi admin sửa sự kiện → TTL ngắn (5 s).
- [ ] **CAP-6 · Chặn tải thay vì sụp**: rate limit theo IP/tài khoản (Redis) + giới hạn request đồng thời, vượt → 429 nhanh.
  Xong khi: bắn gấp 2 lần trần, lượng phục vụ được vẫn ≥ 90% trần và không pod nào restart.
- [ ] **CAP-7 · Luồng mua vé nhẹ hơn**: (a) virtual threads (`spring.threads.virtual.enabled`) cùng Java 25; (b) giảm hỏi lặp chờ QR
  (bậc 20/s tốn ~11 request/lượt so với ~7 ở bậc 10/s); (c) consumer Kafka xử lý theo lô; (d) IPN giả lập gửi song song (trần 50/s).
  Profile bằng JFR trước khi sửa. Mỗi ý 1 PR.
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
| | sau đợt 1 (CAP-0) | | | | |

¹ Chỉ `GET /api/catalog/events`, chưa phải `browse` đủ 4 API.

## Đã xong
- 2026-12-26 · CAP-2: trace 5% + access log chỉ khi lỗi/chậm cho 7 service (chart #89; pro-ticket-workload #27, #28, #29). CPU quan sát ở 400 rps: 1,05 → 0,43 core.
  Chưa kiểm tiêu chí lúc purchase (< 0,3 core) – làm cùng CAP-0.
- 2026-12-26 · CAP-3: `make loadtest` chạy k6 trên Mac qua tailnet; sửa lỗi chấm điểm từng bậc (#90).
- 2026-12-26 · CAP-4: liveness gateway `timeoutSeconds` 10, `failureThreshold` 6 (pro-ticket-workload #27).
