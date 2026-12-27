# HANDOFF – việc cần làm ngay

> Chỉ ghi việc tiếp theo. Cuối mỗi phiên **viết đè** file này. Không chép task đã xong.
> Chi tiết task: `docs/tasks/<mảng>.md` (chỉ đọc mục "Đang mở"). Cập nhật: 2026-12-27.

## Làm ngay – giao diện lên Vercel (`docs/tasks/frontend.md`)
Đang chạy: https://unbutu-tickethub.vercel.app (dự án `unbutu-tickethub`, chỉ dùng gói Hobby miễn phí).
1. Người dùng cho ứng dụng Vercel trên GitHub quyền đọc repo → `vercel git connect` → merge PR #94 → kiểm Vercel tự deploy.
2. VER-2: đổi `UI_BASE_URL` (payment + identity) sang địa chỉ Vercel – hiện thanh toán xong khách bị đưa về địa chỉ cũ.

## Tiếp theo – tăng năng lực máy (`docs/tasks/capacity.md`)
Prod đang chạy `31a4870`. Số đo: `docs/loadtest/2026-12-26-nang-luc-may.md` §9.
1. **CAP-11**: sau deploy, mua vé chưa tới 10/giây trong vài phút đầu → profile lúc nguội rồi mới chọn cách sửa.
2. Đo lại purchase `10,15,20,25,30` một lượt lúc máy đã nóng (số 25/giây mới có 1 lượt).
3. **CAP-6** (429 khi quá tải).
4. Cần người dùng chọn: Cloudflare hay Vercel (CAP-9 – đường vào từ ngoài đang là chỗ nghẽn của browse), nơi đặt SigNoz (CAP-8).
5. Prod có sự kiện công khai "Sự kiện thử tải (demo)" và các sự kiện ẩn "Load Test …" kèm ~8.900 đơn test: hỏi người dùng giữ hay dọn.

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
