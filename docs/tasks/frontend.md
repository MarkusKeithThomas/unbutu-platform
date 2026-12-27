# Task – giao diện chạy trên Vercel (VER)

Mục tiêu: giao diện (khách + admin) chạy trên Vercel gói Hobby, Java/DB giữ nguyên trên `unbutu`; hai bên có CI/CD riêng.
Lý do [đo 2026-12-27, 1 lượt ~17 s từ Mac qua tailnet]: 10 lượt mở trang mới/giây tốn **~0,56 / 4 luồng CPU** (`tailscaled` 0,47 · gateway 0,14 ·
nginx 0,02) và 25 Mbps mạng nhà; mỗi lượt 319 KB chưa nén. RAM chỉ bớt 4 MB.

## Đang mở
- [ ] **VER-1 · Đưa lên Vercel** (`frontend/vercel.json`: `/api/*` → Funnel, còn lại → SPA; chỉ build khi `frontend/` đổi).
  1. Người dùng: tạo tài khoản Vercel bằng GitHub của chủ repo, `vercel login` trên Mac.
  2. Deploy bản thử → kiểm: đăng nhập, F5 giữ phiên, mua vé tới QR, `/admin`, mở thẳng `/events/<id>`.
  3. Nối GitHub (Root Directory = `frontend`): push `main` → prod, PR → bản xem thử.
- [ ] **VER-2 · Chuyển khách sang địa chỉ Vercel**: đổi `UI_BASE_URL` của payment + identity ở `pro-ticket-workload` (merge là rollout ngay).
  Giữ `PUBLIC_BASE_URL` (trang ngân hàng giả lập + return đi thẳng về gateway). Bật login Google sau này: `GOOGLE_REDIRECT_URI` phải là địa chỉ Vercel,
  nếu không cookie phiên nằm ở `ts.net`.
- [ ] **VER-3 · Tách CI/CD**: bỏ build frontend khỏi `ci.yml` + `release.yml`, thêm `frontend/**` vào `paths-ignore`.
  Giữ pod `frontend` làm dự phòng tới khi Vercel chạy ổn 1 tuần, rồi mới xoá.
- [ ] **VER-4 · Cache API đọc ở Vercel** (cùng CAP-9): xem `x-vercel-cache` là HIT ở `/api/catalog/events`, và **không bao giờ** HIT ở API cần đăng nhập
  (hiện trả `no-store`; vé trả `private`). Đo lại CPU.

## Giới hạn
Hobby: chỉ phi thương mại, 1 triệu request CDN + 10 GB tải từ máy gốc mỗi tháng (https://vercel.com/docs/plans/hobby) → **không bắn load test qua địa chỉ Vercel**.

## Đã xong
