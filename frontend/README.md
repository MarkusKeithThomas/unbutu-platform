# frontend

UI TicketHub – **React 18 + Vite + TypeScript** (design: `private-docs/ui-html`). Chạy trên **Vercel**
(https://unbutu-tickethub.vercel.app): push `main` có đổi `frontend/` → Vercel tự build + deploy; PR → bản xem thử.
`vercel.json` chuyển `/api/*` về api-gateway trên unbutu → UI và API cùng origin, cookie refresh (`Path=/api/identity`,
HttpOnly) hoạt động không cần CORS. `Dockerfile` + `nginx.conf`: stack local và pod dự phòng trên k3s.

| Lệnh | |
|---|---|
| `npm install` | lần đầu |
| `npm run dev` | http://localhost:5173, `/api` proxy tới gateway local (`make up` trước) |
| `npm run build` | ra `dist/` (Vercel chạy lệnh này khi deploy) |

Trang: `/login`, `/register`, `/auth/callback` (sau login Google), `/` (cần đăng nhập).
Phiên đăng nhập: access token chỉ trong bộ nhớ; mở lại trang → `POST /api/identity/refresh` (cookie) để khôi phục.
Mọi lời gọi refresh đồng thời được gộp làm 1 (refresh token xoay vòng, dùng lại sẽ bị thu hồi cả phiên).
