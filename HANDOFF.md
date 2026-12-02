# HANDOFF – việc cần làm ngay

> Chỉ ghi việc tiếp theo. Cuối mỗi phiên **viết đè** file này. Không chép task đã xong.
> Chi tiết task: `docs/tasks/<mảng>.md` (chỉ đọc mục "Đang mở"). Cập nhật: 2026-12-02.

## Làm tiếp – k3s + Argo CD (`docs/tasks/kubernetes.md`, runbook `docs/runbooks/k8s.md`)
Prod trên k3s; compose cũ đã xoá hẳn. Deploy: Approve → digest vào `pro-ticket-workload/prod/k8s/apps/<svc>.yaml` → Argo theo sync-wave.
1. Sync-wave + gateway không downtime đã xong (Funnel → ClusterIP `10.43.100.20:80`).
2. Backup Postgres đã chạy (CronJob 02:00 → S3). Sáng 2026-11-30 kiểm Job 02:00 thành công (`kubectl -n infra get jobs`). Chưa có cảnh báo khi fail.
3. Dashboard SigNoz → pod metrics. (Tailscale `tag:ci` + trust credential, SSM env-map: đã xoá 2026-11-29.)

## Làm ngay – log chỉ chỗ gãy + gỡ nghẽn (`docs/runbooks/bottleneck.md`)
1. PR `feat/failure-logs`: merge → Argo tự áp otel-collector (sự kiện k8s → SigNoz); log của service cần người dùng **Approve deploy**.
   Sau deploy kiểm SigNoz: `body CONTAINS 'NGHẼN'`, `log.logger = 'k8s.event'`, `requestId = 'ipn-…'` ra đủ payment → booking → inventory → notification.
2. **LT-F** (`docs/tasks/loadtest.md`): catalog sắp OOM (505/512 MB) → tăng RAM trước, rồi đo lại `browse` 100,200,300,400,500.

## Song song – Load test (`docs/tasks/loadtest.md`, runbook `docs/runbooks/loadtest.md`)
1. Nút bấm `/admin/loadtest` đã chạy trên prod (browse + purchase).
2. **LT-A**: dò điểm gãy `browse` + `purchase` → `docs/loadtest/baseline.md`. Trần giả: IPN giả lập tuần tự ≤ 50/s.
3. Sau: sửa trần IPN giả lập; flash-sale kho nhỏ kiểm oversell; LT-E k6 → SigNoz + dashboard "Load test".
   Giao diện `/admin/loadtest` + công tắc "Ẩn khỏi khách" mới kiểm bằng tsc – người dùng xem trên trình duyệt.

## Song song / sau
- TIX-2: check-in, email vé, `booking.refunded` → VOID (`docs/tasks/catalog.md`).
- **Admin** (`docs/tasks/admin.md`): ADM-2/3 ở nhánh `feat/admin-orders-payments` (migration booking V6, payment V4) → sau deploy kiểm
  `/admin/orders`, `/admin/payments`. Tiếp: vé QR trong chi tiết đơn (notification admin API), ADM-5 thao tác admin.

## Ghi chú
- k6 REST API trả `Content-Type: text/plain` → loadtest-service đọc String rồi parse. Số liệu trực tiếp không có p99 (chỉ p90/p95).
- zsh: `"$svc:ci"` bị hiểu là modifier → build image tag bằng `bash -c` hoặc `"${svc}:ci"`.
- Local DB có sẵn volume → DB service mới tạo tay (`CREATE USER … ; CREATE DATABASE …_db …`); `loadtest_db` local đã tạo.
- Smoke local: image `:ci` có thể dính cache cũ → `docker build --no-cache` khi nghi ngờ; cần `make down` (cổng 8080).
- Funnel công khai `:10000` → `127.0.0.1:8090` (`sds-web-1`, ngoài repo) – cố ý public (người dùng xác nhận 2026-11-29).
- kafka-ui prod: `https://unbutu.tail3c11f4.ts.net:9443` (chỉ đọc, tailnet). Local `localhost:8091`.
- User test local: `admin@local.test` / `Password123` (ADMIN). Docker Desktop hay tắt → `open -a Docker`.

## Kiểm tra nhanh đầu phiên
```bash
gh pr list; gh run list -L 5; gh pr list -R MarkusKeithThomas/pro-ticket-workload
ssh -o BatchMode=yes unbutu 'docker ps --format "{{.Names}} {{.Status}}"'
```
