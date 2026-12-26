# HANDOFF – việc cần làm ngay

> Chỉ ghi việc tiếp theo. Cuối mỗi phiên **viết đè** file này. Không chép task đã xong.
> Chi tiết task: `docs/tasks/<mảng>.md` (chỉ đọc mục "Đang mở"). Cập nhật: 2026-12-26.

## Làm ngay – tăng năng lực máy (`docs/tasks/capacity.md`)
Hiện 400 rps xem / 10 lượt mua/giây, nghẽn CPU. Số đo + cách tính: `docs/loadtest/2026-12-26-nang-luc-may.md`.
1. **CAP-0** chờ người dùng: merge `pro-ticket-workload#26` (RAM 768 MiB, **merge = rollout ngay**) + tạo 1 sự kiện đang bán (prod đang trống)
   → chạy `/admin/loadtest` browse + purchase → ghi mốc vào bảng "Kết quả".
2. **CAP-1** người dùng cắm dây LAN. Rồi CAP-2 (lấy mẫu trace 5%), CAP-3 (k6 từ Mac), CAP-4 (liveness gateway).
3. Cần người dùng chọn trước đợt 2–3: nơi đặt SigNoz (CAP-8), Cloudflare hay Vercel làm CDN (CAP-9).

## Kiểm sau deploy `a936642` (đã lên prod 2026-12-26)
- SigNoz: `body CONTAINS 'NGHẼN'`, `log.logger = 'k8s.event'`, `requestId = 'ipn-…'` ra đủ payment → booking → inventory → notification.
- `/admin/orders`, `/admin/payments` (ADM-2/3), giao diện `/admin/loadtest` + "Ẩn khỏi khách": người dùng xem trên trình duyệt.

## Song song / sau
- K8S-10: **backup Postgres chạy lần cuối ~24 ngày trước** (xem 2026-12-26) → sáng 27/12 kiểm Job 02:00 đã chạy (`kubectl -n infra get cronjob,jobs`);
  chưa có cảnh báo khi fail; dashboard SigNoz → pod metrics.
- TIX-2: check-in, email vé, `booking.refunded` → VOID (`docs/tasks/catalog.md`). Admin: vé QR trong chi tiết đơn, ADM-5 (`docs/tasks/admin.md`).
- Flash-sale kho nhỏ kiểm oversell; LT-E k6 → SigNoz (`docs/tasks/loadtest.md`).

## Ghi chú
- k6 REST API trả `Content-Type: text/plain` → loadtest-service đọc String rồi parse. Số liệu trực tiếp không có p99 (chỉ p90/p95).
- zsh: `"$svc:ci"` bị hiểu là modifier → build image tag bằng `bash -c` hoặc `"${svc}:ci"`.
- Local DB có sẵn volume → DB service mới tạo tay (`CREATE USER … ; CREATE DATABASE …_db …`).
- Smoke local: image `:ci` có thể dính cache cũ → `docker build --no-cache` khi nghi ngờ; cần `make down` (cổng 8080).
- Funnel công khai `:10000` → `127.0.0.1:8090` (`sds-web-1`, ngoài repo) – cố ý public (người dùng xác nhận 2026-11-29).
- User test local: `admin@local.test` / `Password123` (ADMIN). Docker Desktop hay tắt → `open -a Docker`.

## Kiểm tra nhanh đầu phiên
```bash
gh pr list; gh run list -L 5; gh pr list -R MarkusKeithThomas/pro-ticket-workload
KUBECONFIG=~/.kube/unbutu.yaml kubectl -n prod get pods
```
