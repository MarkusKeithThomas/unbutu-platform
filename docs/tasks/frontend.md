# Task – giao diện chạy trên Vercel (VER)

Mục tiêu: giao diện (khách + admin) chạy trên Vercel gói Hobby, Java/DB giữ nguyên trên `unbutu`; hai bên có CI/CD riêng.
Lý do [đo 2026-12-27, 1 lượt ~17 s từ Mac qua tailnet]: 10 lượt mở trang mới/giây tốn **~0,56 / 4 luồng CPU** (`tailscaled` 0,47 · gateway 0,14 ·
nginx 0,02) và 25 Mbps mạng nhà; mỗi lượt 319 KB chưa nén. RAM chỉ bớt 4 MB.

## Đang mở
- [ ] **VER-1 · Đưa lên Vercel** (`frontend/vercel.json`: `/api/*` → Funnel, còn lại → SPA; chỉ build khi `frontend/` đổi).
  Đã chạy ở https://unbutu-tickethub.vercel.app (deploy bằng CLI 2026-12-27; gọi API như trình duyệt: đăng ký → đăng nhập → refresh → mua vé → QR đều đạt).
  Còn lại: người dùng cho ứng dụng Vercel trên GitHub quyền đọc repo này → nối Git (Root Directory đã đặt `frontend`): push `main` → prod, PR → bản xem thử.
- [ ] **VER-5 · Địa chỉ cũ đưa khách sang Vercel**: khách còn mở giao diện ở `ts.net` thì thanh toán xong bị đưa sang Vercel, nơi chưa đăng nhập.
  Cách sửa: gateway chuyển hướng mọi đường dẫn không phải `/api/**` và `/actuator/**` sang địa chỉ Vercel (làm cùng VER-3).
- Bật login Google sau này: `GOOGLE_REDIRECT_URI` phải là địa chỉ Vercel, nếu không cookie phiên nằm ở `ts.net`.
- [ ] **VER-3 · Xoá pod `frontend`** sau khi Vercel chạy ổn ~1 tuần (từ 2027-01-03): route `frontend` ở gateway, app + values ở `pro-ticket-workload`.
  Tới lúc đó pod đứng yên ở bản cuối, không nhận bản mới (CI/CD đã tách).
- [ ] **VER-4 · Đo lại CPU khi đọc qua cache Vercel** (cùng CAP-9). Đã thấy `/api/catalog/events` HIT, `/availability` STALE (dùng lại bản cũ ≤ 2 s);
  API cần đăng nhập luôn MISS, gọi vé không token → 401.

## Giới hạn
Hobby: chỉ phi thương mại, 1 triệu request CDN + 10 GB tải từ máy gốc mỗi tháng (https://vercel.com/docs/plans/hobby) → **không bắn load test qua địa chỉ Vercel**.

## Đã xong
- 2026-12-27 · VER-2: `UI_BASE_URL` của payment + identity là địa chỉ Vercel (pro-ticket-workload #31); mua thử → quay về đúng `/orders/{id}` trên Vercel.
- 2026-12-27 · Tách CI/CD: `ci.yml` + `release.yml` chỉ còn Java; sửa `frontend/` không build lại Java và không cần Approve.
