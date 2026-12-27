# Task – giao diện chạy trên Vercel (VER)

Mục tiêu: giao diện (khách + admin) chạy trên Vercel gói Hobby, Java/DB giữ nguyên trên `unbutu`; hai bên có CI/CD riêng.
Lý do [đo 2026-12-27, 1 lượt ~17 s từ Mac qua tailnet]: 10 lượt mở trang mới/giây tốn **~0,56 / 4 luồng CPU** (`tailscaled` 0,47 · gateway 0,14 ·
nginx 0,02) và 25 Mbps mạng nhà; mỗi lượt 319 KB chưa nén. RAM chỉ bớt 4 MB.

## Đang mở
- [ ] **VER-5 · Địa chỉ cũ đưa khách sang Vercel**: code ở gateway (`UiRedirectWebFilter`), tắt mặc định. Còn lại:
  1. Người dùng Approve bản deploy có code này.
  2. Merge PR đặt `UI_REDIRECT_URL` ở `pro-ticket-workload/prod/services/api-gateway/env.yaml` (gateway khởi động lại, không downtime).
  3. Kiểm: `curl -I https://unbutu.tail3c11f4.ts.net/orders` → 302 sang Vercel; `/api/**` vẫn trả như cũ; mua thử 1 vé.
  Vercel lỗi: bỏ `UI_REDIRECT_URL` → giao diện dự phòng trên máy chạy lại (tới khi làm VER-3). Khách đang đăng nhập ở địa chỉ cũ phải đăng nhập lại 1 lần.
- Bật login Google sau này: `GOOGLE_REDIRECT_URI` phải là địa chỉ Vercel, nếu không cookie phiên nằm ở `ts.net`.
- [ ] **VER-3 · Xoá pod `frontend`** sau khi Vercel chạy ổn ~1 tuần (từ 2027-01-03): route `frontend` ở gateway, app + values ở `pro-ticket-workload`. Xoá rồi thì không tắt được chuyển hướng (VER-5) nữa.
  Tới lúc đó pod đứng yên ở bản cuối, không nhận bản mới (CI/CD đã tách).
- [ ] **VER-4 · Đo lại CPU khi đọc qua cache Vercel** (cùng CAP-9). Đã thấy `/api/catalog/events` HIT, `/availability` STALE (dùng lại bản cũ ≤ 2 s);
  API cần đăng nhập luôn MISS, gọi vé không token → 401.

## Giới hạn
Hobby: chỉ phi thương mại, 1 triệu request CDN + 10 GB tải từ máy gốc mỗi tháng (https://vercel.com/docs/plans/hobby) → **không bắn load test qua địa chỉ Vercel**.

## Đã xong
- 2026-12-27 · VER-1: https://unbutu-tickethub.vercel.app, dự án Vercel `unbutu-tickethub` nối Git (Root Directory `frontend`): push `main` → prod, PR → bản xem thử (#94).
  Rollback: Vercel → Deployments → bản cũ → Promote, hoặc `git revert`.
- 2026-12-27 · VER-2: `UI_BASE_URL` của payment + identity là địa chỉ Vercel (pro-ticket-workload #31); mua thử → quay về đúng `/orders/{id}` trên Vercel.
- 2026-12-27 · Tách CI/CD: `ci.yml` + `release.yml` chỉ còn Java; sửa `frontend/` không build lại Java và không cần Approve.
