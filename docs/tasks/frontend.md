# Task – giao diện chạy trên Vercel (VER)

Mục tiêu: giao diện (khách + admin) chạy trên Vercel gói Hobby, Java/DB giữ nguyên trên `unbutu`; hai bên có CI/CD riêng.
Lý do [đo 2026-12-27, 1 lượt ~17 s từ Mac qua tailnet]: 10 lượt mở trang mới/giây tốn **~0,56 / 4 luồng CPU** (`tailscaled` 0,47 · gateway 0,14 ·
nginx 0,02) và 25 Mbps mạng nhà; mỗi lượt 319 KB chưa nén. RAM chỉ bớt 4 MB.

## Đang mở
- Bật login Google sau này: `GOOGLE_REDIRECT_URI` phải là địa chỉ Vercel, nếu không cookie phiên nằm ở `ts.net`.
- [ ] **VER-3 · Xoá pod `frontend`** sau khi Vercel chạy ổn ~1 tuần (từ 2027-01-03): route `frontend` ở gateway, app + values ở `pro-ticket-workload`. Xoá rồi thì không tắt được chuyển hướng (VER-5) nữa.
  Tới lúc đó pod đứng yên ở bản cuối, không nhận bản mới (CI/CD đã tách).
- [ ] **VER-4b · Đo khi nhiều khách xem qua cache Vercel** (cùng CAP-9): mới đo 1 trang + 1 API, từ một chỗ (Mac).

## Giới hạn
Hobby: chỉ phi thương mại, 1 triệu request CDN + 10 GB tải từ máy gốc mỗi tháng (https://vercel.com/docs/plans/hobby) → **không bắn load test qua địa chỉ Vercel**.

## Đã xong
- 2026-12-27 · VER-1: https://unbutu-tickethub.vercel.app, dự án Vercel `unbutu-tickethub` nối Git (Root Directory `frontend`): push `main` → prod, PR → bản xem thử (#94).
  Rollback: Vercel → Deployments → bản cũ → Promote, hoặc `git revert`.
- 2026-12-27 · VER-2: `UI_BASE_URL` của payment + identity là địa chỉ Vercel (pro-ticket-workload #31); mua thử → quay về đúng `/orders/{id}` trên Vercel.
- 2026-12-27 · VER-5: địa chỉ `ts.net` cũ trả 302 sang đúng trang trên Vercel, giữ đường dẫn + tham số; `/api/**` không đổi (#96 + pro-ticket-workload #32).
  Vercel lỗi: bỏ `UI_REDIRECT_URL` → giao diện dự phòng trên máy chạy lại (tới khi làm VER-3).
- 2026-12-27 · VER-4: 10,7 lượt mở trang/giây qua Vercel → CPU cả máy không tăng đo được; `tailscaled` 0,47 → 0,01 luồng (`docs/loadtest/2026-12-26-nang-luc-may.md` §10).
- 2026-12-27 · Tách CI/CD: `ci.yml` + `release.yml` chỉ còn Java; sửa `frontend/` không build lại Java và không cần Approve.
