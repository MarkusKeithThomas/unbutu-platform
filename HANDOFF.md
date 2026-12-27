# HANDOFF – việc cần làm ngay

> Chỉ ghi việc tiếp theo. Cuối mỗi phiên **viết đè** file này. Không chép task đã xong.
> Chi tiết task: `docs/tasks/<mảng>.md` (chỉ đọc mục "Đang mở"). Cập nhật: 2026-12-27.

## Làm ngay – giao diện trên Vercel (`docs/tasks/frontend.md`)
Đã chạy + tự deploy: https://unbutu-tickethub.vercel.app (chỉ dùng gói Hobby miễn phí).
Địa chỉ `ts.net` cũ đã tự chuyển sang Vercel. Còn lại: từ 2027-01-03 làm VER-3 (xoá pod `frontend`).

## Tiếp theo – tăng năng lực máy (`docs/tasks/capacity.md`)
Prod đang chạy `4caeaf5`. Số đo: `docs/loadtest/2026-12-26-nang-luc-may.md` §9–11 (mua vé 25/giây, đo 3 lượt; lập kế hoạch với 20).
Rà soát 27/12 (`docs/loadtest/2026-12-27-ra-soat-kien-truc.md`) đã tìm ra điểm nghẽn. Làm lần lượt, mỗi lần 1 thứ rồi đo lại:
1. **CAP-12b + 14** (chốt vé theo lô, gộp SQL): code xong → người dùng Approve bản deploy **mới nhất** → làm nóng rồi đo purchase tới 40/giây. CAP-12a xong: 30/giây.
2. **CAP-11a**: đã merge (#100) → xem lần deploy đó có giữ nguyên service không đổi code không (identity phải giữ `4caeaf5`).
3. **CAP-13** (giữ vé trước, ghi đơn một lần): cần người dùng đồng ý đổi hành vi (xem §3.2). Rồi CAP-6 (429 khi quá tải), CAP-11b/c, CAP-15.
4. Cần người dùng chọn: nơi đặt SigNoz (CAP-8); Cloudflare hay Vercel (CAP-9).
5. Prod có sự kiện công khai "Sự kiện thử tải (demo)" và các sự kiện ẩn "Load Test …" kèm ~15.700 đơn test: hỏi người dùng giữ hay dọn.

## Kiểm sau deploy `a936642` (đã lên prod 2026-12-26)
- SigNoz: `body CONTAINS 'NGHẼN'`, `log.logger = 'k8s.event'`, `requestId = 'ipn-…'` ra đủ payment → booking → inventory → notification.
- `/admin/orders`, `/admin/payments` (ADM-2/3), giao diện `/admin/loadtest` + "Ẩn khỏi khách": người dùng xem trên trình duyệt.

## Song song / sau
- K8S-10: backup Postgres 02:00 ngày 27/12 đã chạy xong (Job Complete, 11 giây); chưa có cảnh báo khi fail; dashboard SigNoz → pod metrics.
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
