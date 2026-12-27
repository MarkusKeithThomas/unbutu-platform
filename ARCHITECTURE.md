# Kiến trúc hệ thống – unbutu platform

> Tài liệu nguồn sự thật (source of truth) về hạ tầng và kiến trúc. Cập nhật file này mỗi khi hạ tầng hoặc quyết định kiến trúc thay đổi.
> Trạng thái: **Prod đang chạy (api-gateway + catalog-service + postgres) · CI/CD đầy đủ, deploy cần duyệt · Cấu hình/secret trên AWS · SigNoz đang chạy (project `observability`, UI `https://unbutu.tail3c11f4.ts.net:8443` chỉ tailnet) – đã thu log Docker của prod, chưa có trace/metrics** (cập nhật 2026-11-16)
> Các bước đã làm theo thứ tự: [docs/setup-steps.md](docs/setup-steps.md)

---

## 1. Tổng quan

Hệ thống microservice Java Spring Boot, **mỗi container = 1 service**, chạy trên **một máy chủ tự host tại nhà** (`unbutu`). Các service giao tiếp nội bộ qua DNS theo tên service (giống Kubernetes Service/ClusterIP). Chỉ duy nhất API Gateway được mở ra Internet qua **Tailscale Funnel**. Frontend chạy trên **Vercel** (https://unbutu-tickethub.vercel.app, tự deploy khi `frontend/` đổi trên `main`; `docs/tasks/frontend.md`). Pod `frontend` (nginx) trên k3s chỉ còn là bản dự phòng: gateway chuyển hướng trang web sang Vercel khi có `UI_REDIRECT_URL`, bỏ biến này là quay về pod.

```
User (trình duyệt)
  │ https://<app>.vercel.app
  ▼
Vercel (UI tĩnh + CDN)
  │ rewrite /api/*  →  https://unbutu.tail3c11f4.ts.net/api/*
  ▼
Tailscale Funnel relay (IP công khai của Tailscale, chỉ chuyển tiếp TLS, không giải mã)
  │ đường hầm WireGuard (unbutu chủ động mở ra ngoài → không cần mở port router)
  ▼
unbutu: tailscaled giải mã TLS → proxy http://10.43.100.20:80 (Service api-gateway-public, k3s – kube-proxy → pod gateway Ready)
  ▼
┌──────────────── Docker network nội bộ "prod_default" ───────────┐
│ api-gateway (Spring Cloud Gateway) :8080  ← DUY NHẤT publish port │
│   /api/catalog/**  → http://catalog-service:8080   (đang chạy)    │
│   /api/<domain>/** → http://<domain>-service:8080  (thêm dần)     │
│ *-service  (KHÔNG publish port – chỉ gọi được từ trong mạng)      │
│ postgres   (mỗi service 1 database riêng)                         │
└───────────────────────────────────────────────────────────────────┘
```

---

## 2. Hạ tầng hiện tại (đã cấu hình & đã kiểm chứng)

### 2.1 Máy chủ `unbutu`
| Mục | Giá trị |
|---|---|
| Vị trí | Máy chủ đặt tại nhà, vào bằng `ssh unbutu` (§2.3) |
| Phần cứng | HP ProBook 450 G2 (laptop, 2015), CPU i5-5200U 2 nhân / 4 luồng tối đa 2,7 GHz, 11 GiB RAM, SSD 512 GB (LVM đã mở rộng hết: / = 466 GB), swap 4 GB |
| OS | Ubuntu 24.04.5 LTS, x86_64 |
| User | `chauhoaithuong` (sudo không cần mật khẩu: `/etc/sudoers.d/chauhoaithuong`) |
| Mạng | Wifi `wlo1`, IP LAN DHCP (từng là .219, hiện .167) → **không dùng IP LAN** |
| Năng lực | Đo được: 400 rps xem sự kiện, 10 lượt mua vé/giây; nghẽn ở CPU (`docs/loadtest/2026-12-26-nang-luc-may.md`, kế hoạch tăng: `docs/tasks/capacity.md`) |
| Pin | **Hỏng (0%)** – chạy hoàn toàn bằng sạc; cúp điện = tắt ngay |
| Ổ đĩa | Không mã hóa (boot không cần nhập gì) |

### 2.2 Đã cấu hình trên server
- **Docker** 29.9.3 + **Compose** v5.7.1, tự khởi động; user đã ở nhóm `docker`.
- **k3s** `v1.37.2+k3s1` 1 node (K8S-1, ADR-0010, 2026-11-29) – chạy song song Docker (containerd riêng). API + kubelet chỉ trên IP tailnet, tắt Traefik/servicelb, flannel `host-gw`, `secrets-encryption`; chờ tailscaled có IP mới start. Cấu hình + cách cài: `deploy/k8s/k3s/`. Namespace: `prod`, `infra`, `argocd`, `external-secrets`. Kubeconfig Mac: `~/.kube/unbutu.yaml`.
- **Argo CD** (K8S-7, 2026-11-29) trong namespace `argocd`, đọc GitOps `pro-ticket-workload/prod/k8s/` (deploy key chỉ đọc). UI `https://unbutu.tail3c11f4.ts.net:10443` – `tailscale serve` (chỉ tailnet) → ClusterIP cố định `10.43.100.10`, không publish cổng trên host.
- **Tailscale** 1.104.7, tài khoản tailnet của chủ repo.
  - Tailscale IP: `100.67.135.86` · MagicDNS: `unbutu.tail3c11f4.ts.net`
  - **Funnel bật**: `https://unbutu.tail3c11f4.ts.net` (443) → `http://10.43.100.20:80` (ClusterIP cố định của gateway trên k3s, từ 2026-11-29; trước đó `127.0.0.1:8080`). Cấu hình lưu trong tailscaled, tồn tại qua reboot. Funnel `:10000` → `127.0.0.1:8090` (`sds-web`, ngoài repo – **cố ý public**, người dùng xác nhận 2026-11-29).
  - **Key expiry: đã tắt** (node key không hết hạn).
  - **Tailscale SSH: KHÔNG bật** (chế độ "check" mặc định bắt xác thực trình duyệt → phá CI/automation). Dùng OpenSSH + key.
- **Firewall ufw**: default deny incoming. Cho phép: mọi thứ trên `tailscale0`; `22/tcp` từ `192.168.1.0/24` (dự phòng LAN); `41641/udp` (Tailscale direct); `5353/udp` từ LAN (mDNS cho `unbutu.local`); từ `10.42.0.0/16` + `10.43.0.0/16` (pod/service k3s – chỉ tồn tại trong máy, 2026-11-29).
- **Không sleep**: lid switch = ignore (logind.conf.d/server.conf), sleep/suspend/hibernate targets bị `mask`, wifi power save off.
- **Tự boot sau mất điện**: `GRUB_RECORDFAIL_TIMEOUT=5`. BIOS "Power On When AC Detected" – **cần người dùng bật tay (F10)**, chưa xác nhận.
- **unattended-upgrades** bật (cập nhật bảo mật tự động).
- **Docker log rotation**: `/etc/docker/daemon.json` → json-file, max-size 10m × 3 file/container.
- **sshd hardening** (`/etc/ssh/sshd_config.d/10-hardening.conf`): PermitRootLogin no, X11Forwarding no, MaxAuthTries 3. PasswordAuthentication vẫn **yes** (chỉ truy cập được qua tailnet/LAN).
- **smartmontools** cài sẵn: `sudo smartctl -H -A /dev/sda` (SSD Transcend 512 GB, SMART PASSED lúc setup).
- Timezone hệ thống: UTC.
- Đã kiểm thử reboot (2026-11-15): docker, tailscaled, ssh, ufw, container, Funnel tự lên lại; Funnel cần ~1 phút sau boot.
- Container thử `hello` đã xoá; `127.0.0.1:8080` giờ là `prod-api-gateway-1`.
- **Deploy** (§6.2): GitOps qua Argo CD (K8S-9, 2026-11-29). Compose app cũ đã **xoá hẳn** (container, volume, image, `deploy.sh`, user `deploy` – K8S-10, 2026-11-29, theo yêu cầu người dùng). `/opt/unbutu-platform/` chỉ còn `observability/` (SigNoz). Snapshot dữ liệu lúc cutover: `/root/k8s-cutover/pg_dumpall.sql` (root 600).
- **AWS CLI v2** (`/usr/local/bin/aws`, kiểm chữ ký GPG) + `/root/.aws` (600) = IAM user `unbutu-server` chỉ đọc (ADR-0004). Thêm gói `unzip`, `jq` có sẵn.

### 2.3 Truy cập từ máy dev (MacBook, `chaus-macbook-pro`, Tailscale IP `100.84.174.47`)
`~/.ssh/config`:
- `ssh unbutu` → `unbutu.tail3c11f4.ts.net` (qua Tailscale, dùng mọi mạng) – key `~/.ssh/id_ed25519_unbutu` (không passphrase).
- `ssh unbutu-lan` → `unbutu.local` (mDNS, chỉ khi cùng LAN).
- `~/.ssh/id_rsa` cũ có passphrase không nhớ → không dùng cho server này.

Thiết bị khác muốn SSH: cài Tailscale + đăng nhập cùng tài khoản (hoặc được share node), rồi SSH bằng mật khẩu/key. Người dùng cuối **không** cần Tailscale – chỉ dùng link Vercel.

---

## 3. Mục tiêu dự án

Dự án là **môi trường luyện kỹ năng backend/vận hành giống môi trường công ty**, không tốn thời gian vào Kubernetes. **Quyết định: Docker Compose** (không k3s/k8s).

| # | Mục tiêu | Thực hiện ở | Mục |
|---|---|---|---|
| G1 | CI/CD thật: PR → test → merge `main` → build image → deploy prod (cần duyệt), rollback theo healthcheck | GitHub Actions + GHCR + Tailscale | §6 |
| G2 | Đóng vai người trace bug: tìm lỗi qua log/trace tập trung, không SSH | SigNoz (OpenTelemetry + ClickHouse), ADR-0006 | §5 |
| G3 | Làm việc với hệ thống **theo phân quyền** (dev không có quyền vào prod) | Linux user, Tailscale ACL, SigNoz role, GitHub Environments | §7 |
| G4 | Nghiên cứu & cài các system design bắt buộc ở **API Gateway** | Spring Cloud Gateway + Redis | §4 |
| G5 | **requestId/traceId xuyên suốt mọi service**, tra trên SigNoz | OpenTelemetry/OTLP (W3C `traceparent`) + `X-Request-Id` + ECS JSON log | §5 |
| G6 | Lộ trình kỹ năng senior: metrics, incident, migration, saga, backup, load test, chaos, security | Xem checklist | §8 |

---

## 4. Kiến trúc ứng dụng

### 4.1 Sơ đồ (trên unbutu)
```
Internet ─▶ Funnel :443 ─▶ 10.43.100.20:80 (Service api-gateway-public, ClusterIP cố định)
Tailnet  ─▶ tailscale serve :8443  ─▶ 127.0.0.1:3301 (SigNoz UI)     ← chỉ trong tailnet, không Funnel
Tailnet  ─▶ tailscale serve :9443  ─▶ 127.0.0.1:8091 (hostPort pod kafka-ui, chỉ đọc – ADR-0008)
Tailnet  ─▶ tailscale serve :10443 ─▶ 10.43.100.10:80 (Argo CD UI, ClusterIP cố định – ADR-0010)
(Không có staging trên server – môi trường thứ 2 là local trên MacBook, ADR-0003.)

┌─ k3s (1 node, ADR-0010) ──────────────────────────────────────────────┐
│ ns prod : api-gateway ─┬─▶ identity / catalog                          │
│                        ├─▶ booking ─▶ inventory      frontend (nginx)  │
│                        └─▶ payment   notification    loadtest (k6)     │
│ ns infra: postgres · redis · redpanda (StatefulSet, PVC local-path)    │
│           kafka-ui · otel-collector (log pod + kubelet_stats + OTLP)   │
│ ns argocd: Argo CD ◀── poll git pro-ticket-workload/prod/k8s           │
│ ns external-secrets: ESO ◀── AWS Secrets Manager                       │
└──────────────┬────────────────────────────────────────────────────────┘
               │ OTLP (trace, metrics, log) → 127.0.0.1:14318
               ▼
        ┌─ compose project "observability" (ADR-0006) ─────────────┐
        │ signoz-ingester ─▶ clickhouse ◀─ signoz (UI, query, alert)│
        └──────────────────────────────────────────────────────────┘
```

### 4.2 Thành phần – hệ thống đặt vé sự kiện / phim
| Service | Vai trò | Dữ liệu | Ghi chú |
|---|---|---|---|
| `api-gateway` | Spring Cloud Gateway (WebFlux) – cổng vào duy nhất | Redis | xem §4.4 |
| `identity-service` | Đăng ký/đăng nhập, phát JWT (RS256 + JWKS), role CUSTOMER/ORGANIZER/ADMIN | `identity_db` | |
| `catalog-service` | Sự kiện/phim, địa điểm, phòng, suất diễn, loại vé & giá | `catalog_db` | đọc nhiều → cache |
| `inventory-service` | Sơ đồ ghế theo suất, **giữ ghế có TTL**, xác nhận/nhả ghế, chống double-booking | `inventory_db` + Redis | bài toán concurrency chính |
| `booking-service` | Đơn đặt vé, **điều phối Saga**, Outbox, idempotency key, phát hành vé QR | `booking_db` | |
| `payment-service` | Cổng thanh toán **giả lập** (cấu hình tỉ lệ lỗi/độ trễ), webhook, hoàn tiền | `payment_db` | dùng để luyện sự cố |
| `notification-service` | **Vé điện tử QR** (ADR-0009) khi `booking.confirmed`; sau: email/Telegram | `notification_db` | consumer idempotent, vé = dữ liệu gốc |
| `postgres` | PostgreSQL 17, 1 database + user riêng/service | | nội bộ |
| `redis` | Rate limit (gateway), seat hold TTL (inventory) | | nội bộ |
| `rabbitmq` | Event bất đồng bộ giữa service | | nội bộ |
| `signoz` / `clickhouse` / `otel-collector` | Log, metrics, trace, alert (ADR-0006) | | project `observability` |
| `kafka-ui` | Xem topic/message/consumer lag/DLT của Redpanda – **chỉ đọc** (ADR-0008) | | project `prod`, tailnet `:9443` |
| `frontend` | UI React + Vite (khách + `/admin`) | | trên Vercel; pod nginx trên unbutu là dự phòng, sẽ xoá (VER-3) |

Thư viện dùng chung: `libs/platform-starter` (requestId, ECS log, Problem Details, RestClient), `libs/event-contracts` (schema event).
Chi tiết từng service: `services/<tên>/README.md`.

### 4.2.1 Luồng đặt vé (Saga do booking-service điều phối) – theo code 2026-12-27
```
Client ─POST /api/bookings (Idempotency-Key)─▶ gateway ─▶ booking-service
  1. booking: lưu đơn PENDING → inventory: giữ vé trong Redis (10 phút) → booking: cập nhật hạn giữ     [REST]
     hết vé → đơn CANCELLED
  2. POST /{id}/checkout → booking: AWAITING_PAYMENT → payment: tạo giao dịch, trả URL ngân hàng            [REST]
  3. ngân hàng gọi IPN → payment: SUCCEEDED/FAILED + outbox "payment.*"                 (1 transaction)
  4a. payment.succeeded → booking gọi inventory chốt vé [REST] → CONFIRMED + outbox "booking.confirmed" → notification phát QR
      không còn vé (trả muộn) → REFUND_PENDING → payment hoàn tiền → REFUNDED
  4b. payment.failed → về PENDING cho trả lại; hết hạn giữ → EXPIRED → inventory nhả vé
  5. IPN thất lạc → job đối soát của payment hỏi lại ngân hàng
```
Mọi bước mang cùng `traceId` + `requestId` (REST header và message header). Điểm nghẽn + hướng sửa: `docs/loadtest/2026-12-27-ra-soat-kien-truc.md`.

### 4.3 Kubernetes trên k3s (từ 2026-11-29, ADR-0010)
| Khái niệm | Ở đây |
|---|---|
| Namespace | `prod` (service), `infra` (stateful + kafka-ui + otel), `argocd`, `external-secrets` |
| Deployment/Pod | chart chung `deploy/k8s/charts/spring-service` (frontend dùng cùng chart, uid 101); values ở `pro-ticket-workload/prod/k8s/values/<svc>.yaml` |
| Service DNS | `http://<svc>:8080`; hạ tầng qua ExternalName `postgres`/`redis`/`redpanda` trong `prod` → giữ URL như compose |
| Ingress | không có: Funnel → Service `api-gateway-public` (ClusterIP cố định `10.43.100.20:80`) → pod gateway Ready; rolling `maxSurge 1` → deploy không downtime (đo 2026-11-29: 56/56 request 200 lúc rollout) |
| ConfigMap/Secret | `env.yaml` (pro-ticket-workload) = Helm values: `env` → biến, `secrets` → ExternalSecret → ESO lấy từ AWS (ADR-0004) |
| PersistentVolume | `local-path` (ổ máy unbutu) – backup Postgres: CronJob 02:00 → S3 chỉ-ghi, giữ 30 ngày (runbook `k8s.md`) |
| Thứ tự rollout | Argo sync-wave trên Application: hạ tầng (âm) → identity+catalog → inventory+payment → booking+notification → loadtest → gateway |
| RBAC | Linux user + Tailscale ACL + SigNoz role (§7); Argo UI chỉ admin |

### 4.4 API Gateway – các hạng mục system design (nghiên cứu & cài dần)
| Ưu tiên | Hạng mục | Cách làm (Spring Cloud Gateway) |
|---|---|---|
| P0 | Routing theo path `/api/<domain>/**` | `RouteLocator` / `spring.cloud.gateway.routes` |
| P0 | **Request ID / correlation** | Global filter: nhận hoặc sinh `X-Request-Id`, đẩy xuống downstream, trả về response header; tracing tự sinh `traceparent` |
| P0 | Access log có cấu trúc | **Đã có** (`AccessLogWebFilter`): method, path, status, latency, client IP (XFF qua Funnel), requestId, trace_id. Còn userId (sau JWT) |
| P0 | Xác thực JWT tại biên | Spring Security OAuth2 Resource Server; gateway chuyển `X-User-Id`/`X-User-Roles` xuống service |
| P0 | Timeout | `httpclient.connect-timeout`, `response-timeout` theo route |
| P0 | CORS | `globalcors` (dù đi qua Vercel rewrite vẫn cần khi gọi thẳng ts.net) |
| P1 | Rate limiting | `RequestRateLimiter` + Redis (token bucket), key theo user/IP |
| P1 | Circuit breaker + fallback | Resilience4j `CircuitBreaker` filter, `fallbackUri` |
| P1 | Retry (chỉ GET/idempotent) | `Retry` filter + backoff |
| P1 | Giới hạn kích thước request | `RequestSize` filter |
| P1 | Chuẩn hoá lỗi | Global error handler → JSON thống nhất `{code, message, requestId}` |
| P2 | Phân quyền theo route (RBAC) | Security rule theo path + role |
| P2 | API versioning | `/api/v1/...`, `/api/v2/...` |
| P2 | Canary / weighted routing | `Weight` predicate (vd. 90% v1 / 10% v2) |
| P2 | Response cache | `LocalResponseCache` filter hoặc Redis |
| P2 | IP allow/deny, API key cho đối tác | Custom predicate/filter |
| P2 | Idempotency key cho POST | Header `Idempotency-Key` + Redis |
| P2 | Metrics | Actuator + Micrometer → OTLP → SigNoz (làm cùng S1) |
| P3 | Aggregation / BFF | Endpoint gateway gộp nhiều service |

### 4.5 Quy ước bắt buộc
- API công khai dưới `/api/<domain>/**`; service gọi nhau bằng `http://<service-name>:8080`, URL từ biến môi trường.
- **Không bao giờ** publish port ra `0.0.0.0` – Docker bỏ qua ufw. Prod gateway không mở cổng trên máy (Funnel → ClusterIP); cổng chỉ-tailnet bind vào IP Tailscale `100.67.135.86`.
- Gọi HTTP giữa service **chỉ** dùng `RestClient.Builder`/`WebClient.Builder` do Spring inject (để tracing tự propagate header). Không `new RestTemplate()`.
- Log ra **stdout**, định dạng JSON ECS (`logging.structured.format.console=ecs`), mỗi dòng có `trace.id`, `span.id`, `requestId`, `service.name`, `service.environment`. Không log password/token/PII.
- Mỗi service có Actuator + `healthcheck`; `depends_on` chỉ trỏ tới hạ tầng (postgres, rabbitmq, redis), không trỏ tới service khác (service phải chịu được lúc service khác chưa sẵn sàng).
- Mỗi service có `application-local.yml` (port cố định, `localhost`) và URL service khác đặt qua thuộc tính `services.<tên>.url` (ghi đè bằng biến `<TÊN>_SERVICE_URL`). JVM `-XX:MaxRAMPercentage=75`, `mem_limit` ~512m.
- Database-per-service trong 1 container Postgres: mỗi service 1 database + user riêng, Flyway riêng; không đọc bảng của service khác.
- Cấu hình + secret prod: khai báo trong repo private `pro-ticket-workload` (`prod/services/<svc>/env.yaml`: `env` + đường dẫn `secrets`), value chỉ nằm trong AWS Secrets Manager (nhập trên Console). Không có `.env` gõ tay, không có value trong git hay Terraform state (ADR-0004).
- Link `ts.net` công khai → bảo mật bằng JWT tại gateway, không dựa vào giấu URL.

### 4.6 Ngân sách RAM (11 GiB)
Chỉ 1 môi trường trên server (`prod`) – không có staging vì laptop không đủ RAM (ADR-0003).

| Nhóm | Ước tính |
|---|---|
| prod (k3s): 7 service Spring Boot (limit 512 MiB) + postgres + redis + redpanda (limit 1,25 GiB) + kafka-ui | ~4,5 GB |
| k3s + Argo CD + ESO + otel-collector | ~1 GB |
| observability: SigNoz – ClickHouse (limit ~2 GB) + OTel Collector + SigNoz UI/query (ADR-0006) | ~3 GB |
| prod: `loadtest-service` (JVM ≤ 256 MB heap + k6, `mem_limit 1536m`, `cpus: 1`) – chỉ tốn nhiều khi đang chạy load test | ~0,3 GB lúc rảnh / ≤ 1,5 GB |
| OS + Docker + Tailscale | ~1 GB |
| **Tổng** | **~8 GB** (đo 2026-11-21: đang dùng 3,2 GB, còn 8,6 GB available) – còn ~3 GB dư cho S4 (§8) và đỉnh tải (S1 đã nằm trong SigNoz) và đỉnh tải; vẫn cân nhắc `-XX:+UseSerialGC`, giới hạn thread pool |

---

## 5. Logging, tracing & metrics (G2, G5) – SigNoz (ADR-0006)

### 5.1 Luồng dữ liệu
```
log:    service (Logback, ECS JSON → stdout) → Docker json-file → otel-collector (đọc log Docker, gắn tên container)
trace:  service (OTel Java agent) ──OTLP──▶ otel-collector      (network telemetry, http://otel-collector:4318)
metric: service (OTel Java agent: JVM, HTTP, JDBC) ──OTLP──▶ otel-collector
          → clickhouse (TTL 15 ngày cho log/trace/metrics) → SigNoz UI: Logs / Traces / Dashboards / Alerts
```
Log vẫn ra stdout nên `docker logs` vẫn đọc được khi SigNoz chết. Đo đạc bằng OpenTelemetry Java agent, chỉ bật ở prod (ADR-0006 §"Đo đạc service").

### 5.2 requestId xuyên service
1. Request vào gateway: nếu có `X-Request-Id` thì dùng, không thì sinh UUID. Micrometer Tracing đồng thời tạo `traceId` và header W3C `traceparent`.
2. Gateway forward kèm `X-Request-Id` + `traceparent` → service A.
3. Service A: tracing đọc `traceparent` → cùng `traceId`; filter đọc `X-Request-Id` vào **MDC** + baggage để tự đi tiếp.
4. A gọi B bằng `RestClient` (inject) → header được propagate tự động.
5. Mọi dòng log có `trace.id` + `requestId`. Response trả `X-Request-Id` cho client; lỗi JSON cũng chứa `requestId`.
6. Kafka: `Outbox` lưu `requestId` vào envelope, relay gửi header `X-Request-Id` → consumer đưa vào MDC. `traceId` **không** nối
   qua outbox (relay gửi trong trace riêng) → tra chuỗi bất đồng bộ bằng `requestId`. Job định kỳ: `job-<uuid>`.
7. Log không thuộc request nào (`NGHẼN`, khởi động, sự kiện k8s, Postgres/Redis) chỉ có `service.name` + timestamp.

### 5.3 Quy trình trace bug (vai trò dev)
Hệ thống chậm/gãy mà chưa biết ở đâu: `docs/runbooks/bottleneck.md`.

User báo lỗi + `requestId` (hiện trên màn hình lỗi FE) → SigNoz Logs → lọc `requestId = <id>` → lấy `trace.id` → mở trace waterfall (span nào chậm/lỗi) + log liên kết theo thời gian ở gateway → booking → inventory → tìm `log.level : ERROR` + stacktrace → xác định service/commit (`service.version` = git SHA của image).

---

## 6. CI/CD (G1)

### 6.1 Repo (monorepo, Gradle Kotlin DSL – đã tạo khung)
```
unbutu-platform/
├── CLAUDE.md · ARCHITECTURE.md · README.md
├── settings.gradle.kts · gradlew · gradle/wrapper/     # Gradle 9.9.1, Java 21
├── gradle/libs.versions.toml · buildSrc/ (convention plugin) · lombok.config · Makefile
├── .editorconfig · .gitignore
├── libs/
│   ├── platform-starter/       # requestId, ECS log, Problem Details, RestClient, outbox
│   └── event-contracts/        # schema event dùng chung
├── services/                   # package gốc com.unbutu.ticket.<tên>
│   ├── api-gateway/
│   ├── identity-service/
│   ├── catalog-service/
│   ├── inventory-service/
│   ├── booking-service/
│   ├── payment-service/
│   └── notification-service/
├── frontend/                   # React + Vite; vercel.json (rewrite /api/* → ts.net)
├── deploy/
│   ├── docker/service.Dockerfile  # 1 Dockerfile dùng chung (layered jar, không chạy root)
│   ├── postgres/init/          # tạo database cho từng service
│   ├── signoz/                 # config ClickHouse/Keeper/otel-collector cho SigNoz (ADR-0006)
│   ├── compose.observability.yml # SigNoz trên server – admin chạy tay (docs/runbooks/signoz.md)
│   ├── k8s/                    # k3s config (admin cài tay) + Helm chart spring-service, infra, otel-collector
│   └── compose.local.yml
├── docs/{adr,postmortems,runbooks,diagrams}/ · docs/setup-steps.md
├── tools/{k6,chaos}/
└── .github/workflows/          # ci.yml · release.yml (build + deploy GitOps) · k8s.yml (helm lint + kubeconform)
```
Đã có code: `api-gateway`, `catalog-service`. Chưa có: các service còn lại, `libs/*`, `frontend/`, `pull_request_template.md`. `deploy/compose.observability.yml` đã soạn, chưa dựng.

### 6.2 Pipeline
| Sự kiện | Việc làm | Môi trường |
|---|---|---|
| Mở/cập nhật PR | build, unit + integration test, build thử image (`ci.yml`, image bỏ đi) | – |
| Merge `main` | `ci.yml` chạy lại trên main; CI xanh → `release.yml`: build image **một lần** → push `ghcr.io/<user>/<svc>:<sha>` → job deploy (environment `production`) **chờ duyệt** → commit digest GitOps → Argo CD rollout | **prod** |
| PR/merge **chỉ** đụng `*.md`, `docs/**`, `deploy/signoz/**`, `deploy/compose.observability.yml`, `deploy/compose.local.yml`, `deploy/k8s/**` (chart kiểm riêng ở `k8s.yml`) | `paths-ignore` trong `ci.yml` → không CI, không Release, không Deploy (không tốn build). Commit có lẫn file khác thì chạy đầy đủ | – |
| Rollback | `git revert` commit `deploy(prod): …` ở pro-ticket-workload (PR) → Argo về digest cũ; hoặc Argo UI → History and Rollback (tạm, selfHeal sẽ trả về git) | **prod** |

Chỉ 2 môi trường (ADR-0003): **local** (MacBook, `compose.local.yml` + IntelliJ) và **prod** (`unbutu`, qua CI/CD). Không có staging – laptop không đủ RAM.

**Nguyên tắc build một lần, deploy theo digest:**
- Image chỉ được build ở `release.yml`, một lần cho mỗi commit trên `main` có CI xanh, tag = git SHA đầy đủ.
- Deploy luôn tham chiếu **digest** (`ghcr.io/...@sha256:...`, ghi trong `images.env`), không tham chiếu tag di động như `latest` → thứ chạy ở prod đúng từng byte với image đã build từ SHA đó.
- Image đã build bị giữ trên GHCR → rollback = deploy lại digest của SHA cũ, không `docker build`.
- `ci.yml` không huỷ lần chạy trên `main` (`cancel-in-progress` chỉ bật cho PR) → mỗi SHA trên main đều có kết quả CI xanh/đỏ; release chỉ chạy cho SHA có CI xanh.
- Duyệt deploy: GitHub Environment `production` với required reviewers (miễn phí vì repo public); image đã push sẵn, chỉ bước deploy chờ bấm.

Deploy (job `deploy` trong `release.yml`, từ K8S-10 2026-11-29 – ADR-0010; lịch sử SSH + `deploy.sh`: ADR-0005):
1. chờ **Approve** (environment `production`, chỉ nhánh `main`) → tải artifact `images-<sha>`;
2. checkout `pro-ticket-workload` bằng deploy key **ghi chỉ repo đó** (secret `GITOPS_DEPLOY_KEY` của environment `production`);
3. với từng service: so code (`deploy/scripts/service-paths.sh`: service + libs nó dùng + phần build chung) giữa bản **đang chạy** (`appVersion`) và SHA mới;
   không đổi → giữ nguyên, pod không khởi động lại (CAP-11a). Có đổi → `yq` ghi digest + `appVersion` vào `prod/k8s/apps/<svc>.yaml` (`spec.sources[0].helm.valuesObject`) → commit `deploy(prod): … → <sha7>`;
4. Argo CD (poll git ≤ 3′): app `root` thấy Application đổi → áp **theo sync-wave**, chờ app wave trước Healthy (health Lua của
   Application trong `prod/k8s/argocd/values.yaml`) → không 9 JVM khởi động cùng lúc (postmortem 2026-11-22);
5. job chờ **từng service vừa deploy** báo đúng SHA (`/api/versions/<tên>`, gateway: `/actuator/info`) **qua DNS public + Funnel** (≤ 25′) + `GET /api/catalog/ping`.
Runner không vào server/cluster (không SSH, không kubeconfig).

Cấu hình/secret (ADR-0004): repo private `pro-ticket-workload` (Terraform, PR → plan, merge → apply qua GitHub OIDC) giữ bản đồ biến từng service; value nhập trên AWS Console; server đọc bằng IAM user chỉ đọc `unbutu-server`.

Lưu ý: GitHub Environments có **required reviewers** cho repo **public** miễn phí; repo private cần gói trả phí → nếu private, thay bằng `workflow_dispatch` thủ công.

---

## 7. Phân quyền (G3) – mô phỏng "dev không vào được prod"

| Vai trò | Ai | Được làm | Không được |
|---|---|---|---|
| **admin** | `chauhoaithuong` (máy MacBook) | Mọi thứ: SSH sudo, cấu hình server | – |
| **deployer** | GitHub Actions – **đã làm** | Chỉ ghi repo GitOps `pro-ticket-workload` (deploy key, sau Approve); Argo CD trong cluster tự áp | vào server/cluster, đọc secret prod |
| **developer** | Tài khoản Tailscale thứ 2 / thiết bị thứ 2 (đóng vai nhân viên) | SigNoz (role Viewer) – trace bug qua log/trace, không SSH. Quyền thêm (vd. `docker compose -p prod ps` qua sudoers giới hạn) sẽ chốt khi làm §7 | SSH prod, đọc `.env`, sửa container prod, xem log prod chứa PII nếu bị ẩn |

Cơ chế:
- **Linux**: user `dev` (chưa tạo), không thuộc nhóm `docker` (nhóm docker = root); quyền cụ thể qua `/etc/sudoers.d/`.
- **Tailscale ACL** (grants): `autogroup:member` → `*` **đã áp dụng** (`tag:ci` → `:22` bỏ ở K8S-10 – CD không còn SSH), kèm `tests` trong policy; `group:dev` → `unbutu:8443` (SigNoz UI) chưa làm.
- **SigNoz**: tài khoản admin (người dùng) + tài khoản `developer` role Viewer (xem log/trace/dashboard, không sửa alert/cấu hình). Kiểm chứng giới hạn role của bản Community khi dựng.
- **GitHub**: environment `production` cần duyệt + chỉ nhánh `main` **đã làm**; branch protection `main` (bắt PR + CI xanh) **chưa bật**.

---

## 8. Lộ trình senior

Mục tiêu: luyện các kỹ năng senior ngoài CI/CD + log + phân quyền + gateway. Làm theo thứ tự giai đoạn; mỗi mục xong thì **đánh dấu `[x]`, ghi ngày, và viết ADR** trong `docs/adr/NNNN-<tên>.md` (bối cảnh → quyết định → hệ quả). Bài tập sự cố ghi postmortem trong `docs/postmortems/`, runbook trong `docs/runbooks/`.

### Giai đoạn 0 – Nền (§4–§7)
- [ ] API Gateway P0 (routing, requestId, access log, JWT, timeout, CORS) – đã có: routing, requestId, timeout, access log (2026-11-16); còn JWT, CORS
- [x] 1 service mẫu end-to-end có ECS log + `trace_id`/`requestId` (2026-11-16: gateway → catalog, trace waterfall + log cùng trace_id, ADR-0006)
- [x] Observability: SigNoz (ClickHouse + OTel Collector), giữ dữ liệu 15 ngày, UI chỉ trong tailnet (2026-11-16, ADR-0006)
- [x] CI/CD: PR test → merge main → build image → prod cần duyệt, rollback theo healthcheck (2026-11-15, ADR-0003/0004/0005)
- [ ] Phân quyền: user `deploy`/`dev`, Tailscale ACL, SigNoz role, branch protection
- [x] ADR-0001: Docker Compose thay vì k3s/k8s (2026-11-15)

### Giai đoạn 1 – Ưu tiên cao
| # | Kỹ năng | Bài tập / tiêu chí hoàn thành | RAM thêm |
|---|---|---|---|
| S1 | **Metrics + Alerting** (OTel metrics → SigNoz dashboard + alert) | Dashboard RED (rate, errors, duration) mỗi service + JVM; SLO vd. 99% request < 300 ms; alert error rate > 5% hoặc service down → hiện trên UI SigNoz (2026-11-22: bỏ Telegram) | 0 (dùng SigNoz) |
| S2 | **Incident & Postmortem** | Cố ý gây ≥3 sự cố (DB chậm, memory leak, timeout dây chuyền); chỉ dùng SigNoz (log, trace, metrics) để tìm nguyên nhân; viết postmortem blameless + runbook cho từng loại | 0 |
| S3 | **DB migration zero-downtime** (Flyway, expand/contract) | Migration chạy trong pipeline; đổi tên 1 cột qua 3 lần deploy, không request nào lỗi trong lúc deploy | 0 |
| S4 | **Giao dịch phân tán** (RabbitMQ, Saga, Outbox) | Luồng đặt vé §4.2.1 (`booking → inventory → payment`) có compensation khi lỗi/hết hạn hold; Outbox không mất event; consumer idempotent; `traceId` đi qua message | ~150 MB |
| S5 | **Backup & restore drill** | `pg_dump` tự động hằng ngày ra ngoài máy; restore thử hằng tháng; ghi RPO/RTO đo được | 0 |

- [ ] S1 Metrics + Alerting
- [ ] S2 Incident drill #1 + postmortem + runbook
- [ ] S3 Flyway + expand/contract
- [ ] S4 RabbitMQ + Saga + Outbox
- [ ] S5 Backup + restore drill

### Giai đoạn 2 – Ưu tiên trung bình
| # | Kỹ năng | Bài tập / tiêu chí hoàn thành |
|---|---|---|
| S6 | **Load test & tìm bottleneck** | k6 bắn tải vào gateway tới điểm gãy; xác định nguyên nhân (connection pool, GC, CPU) bằng JFR/async-profiler, thread dump, heap dump; so sánh virtual threads (Java 21) với thread pool |
| S7 | **Chaos engineering** | Toxiproxy / `docker kill` / `tc netem` gây latency, chết service; chứng minh circuit breaker, timeout, retry hoạt động đúng thiết kế |
| S8 | **Security pipeline** | Trivy scan image + Dependabot trong CI, SBOM; secret đã chuyển sang AWS (ADR-0004) → còn: IAM Roles Anywhere thay access key dài hạn; xoay vòng key JWT; audit log cho thao tác nhạy cảm |
| S9 | **Testing chuyên nghiệp** | Testcontainers (Postgres thật trong CI); contract test giữa service (Spring Cloud Contract hoặc Pact) chặn thay đổi API phá vỡ |
| S10 | **Chiến lược deploy** | Blue-green hoặc canary qua `Weight` route ở gateway; feature flag; rollback 1 lệnh |

- [ ] S6 Load test + profiling
- [ ] S7 Chaos
- [ ] S8 Security pipeline
- [ ] S9 Testcontainers + contract test
- [ ] S10 Canary / blue-green + feature flag

### Nền tảng xuyên suốt (áp dụng từ đầu)
- [ ] **API contract**: OpenAPI (springdoc), lỗi theo **RFC 9457 Problem Details** (kèm `requestId`), phân trang, tương thích ngược.
- [ ] **Tài liệu kiến trúc**: ADR cho mọi quyết định; sơ đồ C4 (context, container) trong `docs/`.
- [ ] **Quy trình**: trunk-based, Conventional Commits, PR template + checklist self-review.

### Ràng buộc tài nguyên
- Thêm S1 + S4 → tổng ~8.5–9 / 11 GiB (§4.6). Không có staging trên server (ADR-0003).
- **Không dùng Kafka** (~1 GB+); dùng RabbitMQ (hoặc Redpanda nếu muốn API Kafka).
- Tracing waterfall đã có trong SigNoz, không cần Tempo/Jaeger riêng (ADR-0006).

---

## 9. Vận hành nhanh
```bash
ssh unbutu                                   # vào server từ mọi mạng (admin)
sudo tailscale funnel status                 # xem Funnel
sudo tailscale funnel --bg --https=443 http://10.43.100.20:80   # bật lại Funnel → gateway (ClusterIP)
sudo tailscale funnel --https=443 off        # tắt public
export KUBECONFIG=~/.kube/unbutu.yaml       # từ Mac
kubectl -n prod get pods; kubectl -n prod logs -f deploy/<svc>
# Argo UI: https://unbutu.tail3c11f4.ts.net:10443 (tailnet)
# rollback: git revert commit `deploy(prod): …` ở pro-ticket-workload, hoặc Actions → Deploy → Run workflow (sha cũ) → Approve
sudo ufw status verbose
```
Kiểm tra từ Internet công khai (bỏ qua MagicDNS trên máy có Tailscale):
```bash
IP=$(dig +short @1.1.1.1 unbutu.tail3c11f4.ts.net A | tail -1)
curl --resolve unbutu.tail3c11f4.ts.net:443:$IP https://unbutu.tail3c11f4.ts.net/
```

---

## 10. Giới hạn & rủi ro đã biết
- Pin hỏng + chỉ 1 máy → không HA; cúp điện/mất wifi = downtime. Nên mua UPS hoặc thay pin.
- Băng thông phụ thuộc upload mạng nhà + giới hạn của Funnel; thêm 1 hop relay → độ trễ cao hơn VPS.
- Funnel chỉ hỗ trợ port công khai 443/8443/10000; domain cố định `*.ts.net`, phụ thuộc Tailscale.
- RAM: prod + SigNoz ~7 GB / 11 GiB (§4.6), ClickHouse phải giới hạn bộ nhớ; không có staging nên thay đổi đi thẳng từ local lên prod – phụ thuộc vào test (Testcontainers) + duyệt deploy + rollback.
- Server dùng **access key dài hạn** (IAM user `unbutu-server`, chỉ đọc) ở `/root/.aws` – lộ root = lộ cấu hình prod. Nợ kỹ thuật: IAM Roles Anywhere (ADR-0004).
- Laptop 2015, 1 ổ đĩa, không RAID → cần **backup Postgres** định kỳ (pg_dump ra ngoài máy) – chưa làm.

## 11. Lộ trình nâng cấp hạ tầng
- **Có tên miền** → Cloudflare Tunnel (`cloudflared` → `127.0.0.1:8080`), chỉ đổi URL trong `vercel.json`.
- **Cần ổn định** → chuyển `deploy/` sang VPS, đổi URL trong `vercel.json`. Không đổi code.
- **Đổi/thêm backend observability** (Grafana LGTM, Datadog…) → chỉ đổi exporter ở OTel Collector, không sửa service (ADR-0006).
- **Học K8s** → chuyển compose sang k3s 1 node + Argo CD, giữ nguyên image (ADR-0010 đề xuất, task `docs/tasks/kubernetes.md`, 2026-11-29).

## 12. Quyết định
Đã chốt:
- [x] **Vé QR trong notification-service** (2026-11-21, ADR-0009): nghe `booking.confirmed` → vé + QR JWS ES256 (verify offline qua JWKS); UI hiện QR ngay sau thanh toán + lịch sử `/orders`. Email là bước sau. Package `ticket` tách được thành ticketing-service.
- [x] **kafka-ui chỉ đọc** (kafbat, project `prod`) xem Redpanda để trace bug – `127.0.0.1:8091` → `tailscale serve :9443`, không Funnel; sửa dữ liệu Kafka chỉ bằng `rpk` qua SSH (ADR-0008, 2026-11-21).
- [x] **k3s 1 node + Argo CD** (ADR-0010, cutover 2026-11-29): GitOps repo `pro-ticket-workload/prod/k8s/`, chart ở `deploy/k8s/charts/`, Postgres/Redis/Redpanda StatefulSet `local-path` ns `infra`, secret qua External Secrets ← AWS. Thay Docker Compose (ADR-0001).
- [x] Đo đạc service: **OpenTelemetry Java agent** (chỉ prod), log JSON ECS stdout có `trace_id`/`span_id`/`requestId` (ADR-0006, 2026-11-16).
- [x] Observability: **SigNoz tự host** (log + metrics + trace + alert), đo đạc theo OpenTelemetry; trace qua `traceId` + `X-Request-Id` (ADR-0006, thay ELK + Prometheus/Grafana).
- [x] 2 môi trường: **local** (MacBook) + **prod** (`unbutu`, qua CI/CD); không staging vì thiếu RAM (ADR-0003). Merge `main` → build image một lần → deploy prod cần duyệt (GitHub Environment `production`).
- [x] Bài toán: đặt vé sự kiện/phim, 7 service (§4.2) + 2 thư viện dùng chung.
- [x] Gradle Kotlin DSL, Java 21 (ADR-0002). Package gốc `com.unbutu.ticket`.
- [x] Message broker: ~~RabbitMQ~~ → **Redpanda (Kafka API) + Transactional Outbox** (ADR-0007, 2026-11-21; khớp đích Kafka/MSK). 1 node, prod chế độ production (`--memory=1G`, có fsync), local developer mode 512 MB. Lý do đổi: event log replay được, consumer group scale ngang, cùng API với đích AWS.
- [x] **Tồn kho** (2026-11-21): Redis + Lua giữ bộ đếm + hold có TTL (chống oversell atomic); **Postgres `inventory_db` là sổ cái** (đã bán) – Redis mất dữ liệu thì dựng lại từ Postgres. Giới hạn **4 vé / tài khoản / sự kiện** (cộng đơn đang giữ + đã thanh toán).
- [x] **Mỗi service = 1 module = 1 image = 1 container**, cả trên server lẫn local.
- [x] **1 container Postgres dùng chung, mỗi service 1 database + 1 user** chỉ có quyền trên database của mình (`identity_db`, `catalog_db`, ...). Service chỉ tạo/sửa bảng của mình qua Flyway riêng; không đọc bảng service khác (gọi API/nghe event).
- [x] **Chạy local kiểu hybrid**: mặc định mọi service trong container (`make up`); service đang code chạy trong IntelliJ với profile `local` (`make ide s=<service>`), gateway trong container gọi nó qua `host.docker.internal`. Mỗi service 1 port cố định trên máy (8080 gateway, 8081 identity, 8082 catalog, 8083 inventory, 8084 booking, 8085 payment, 8086 notification). Trên server service vẫn không mở port ra ngoài.
- [x] Cấu hình + secret prod: repo private `pro-ticket-workload` (Terraform/GitOps, OIDC) giữ đường dẫn, value chỉ trong AWS Secrets Manager; External Secrets Operator lấy vào Secret k8s (ADR-0004, ADR-0010).
- [x] Spring Boot 4.1.2, Spring Cloud 2025.1.4 (Gateway 5.0.4), PostgreSQL 17.
- [x] CD: deploy prod sau khi duyệt → commit digest GitOps → Argo CD theo sync-wave (ADR-0010; trước 2026-11-29: SSH forced command – ADR-0005).
- [x] **Phân quyền API ghi tại service** (2026-11-21): catalog tự verify access token (RS256, JWKS nội bộ `http://identity-service:8080/.well-known/jwks.json`, `iss`, `token_use=access`), role lấy từ claim `roles`. Đường dẫn: đọc công khai `/api/catalog/**` (GET), ghi chỉ `/api/catalog/admin/**` (ADMIN). Gateway verify JWT (§4.4 P0) làm sau – service vẫn giữ kiểm tra (defense in depth).
- [x] **Đường đọc của khách thiết kế cho 50k rps** (2026-11-21): API công khai catalog trả `Cache-Control: public, max-age=30, stale-while-revalidate` (CDN/edge gánh tải), URL không chứa thời gian/user (server tự lấy "now" làm tròn phút), phân trang Slice (không `COUNT`), 1 query có index, không N+1; API công khai không đọc token. Bước sau khi cần: cache trong app + read replica. Tồn kho realtime (A8b) tách sang inventory + Redis.
- [x] **Thanh toán PAY-1** (2026-11-21): cổng giả lập nói đúng giao thức VNPay 2.1.0 (đổi sang sandbox = đổi cấu hình). IPN là nguồn sự thật; payment → `payment.result.v1` qua Outbox. Booking quyết toán trong consumer: gọi **đồng bộ** inventory `commit` / payment `refund` (cả hai idempotent, consumer retry vô hạn có backoff) – lệch có chủ đích so với thiết kế đích (`inventory.command.v1` qua Kafka) cho gọn; đổi sang command topic khi cần tách tải. Trả muộn: còn vé → `CONFIRMED`, hết vé → hoàn tiền; sổ cái inventory (`sold + n ≤ total`) là chốt chặn cuối chống oversell.
- [x] **Cổng thanh toán = giả lập để luyện lỗi** (2026-11-21, người dùng chọn; không tích hợp VNPay sandbox): ngân hàng giả lập có sổ sách + hàng đợi IPN bền + querydr; lỗi thường gặp bật bằng env (`IpnFault` cắm thêm, mặc định happy case). Job đối soát (1′, treo > 2′) dùng querydr như với VNPay thật. Runbook `docs/runbooks/payment-drills.md`.
- [x] **Cache API công khai của catalog: Caffeine (5 s) + Redis (30 s)** (2026-11-22, người dùng chọn – sau load test `browse`:
  ~300 rps thoải mái, gãy ở 400–500 vì CPU; ~80% request vào catalog mà không có CDN). Cache chuỗi JSON (bỏ JPA/DB/serialize),
  admin ghi → xoá cả 2 tầng sau commit. Redis prod dùng chung với inventory (`noeviction`) → chỉ key có số lượng giới hạn
  (10 trang đầu, sự kiện có thật) + TTL; Redis lỗi → đọc DB. Sau: Redis riêng cho cache (`allkeys-lru`) khi nhiều instance.
- [x] **Cache response ở gateway** (2026-12-26, #92): `LocalResponseCache` có sẵn của Spring Cloud Gateway, 5 s cho GET công khai của catalog, 1 s cho
  availability; admin sửa sự kiện → khách thấy chậm thêm tối đa 5 s. Tắt: `GATEWAY_CACHE_ENABLED=false`. Browse trong server 500 → 1.500 rps.
- [x] **Outbox đánh thức relay ngay sau commit** (2026-12-26, #92; gom trong `outbox.wake-delay` 20 ms), polling giữ làm lưới an toàn (ADR-0007).
- [x] **Nút bấm load test trên web** (2026-11-22, người dùng chọn – LT-C): trang `/admin/loadtest` (chỉ ADMIN, qua Funnel như các trang admin khác)
  + `loadtest-service`: image có sẵn binary k6 (Dockerfile target `runtime-k6`), chạy k6 như **tiến trình con** – không mount `docker.sock`.
  1 lượt/lúc, trần `LOADTEST_MAX_RPS` (2000) + tổng ≤ 30′, đọc số liệu trực tiếp qua REST API của k6 (127.0.0.1:6565), lịch sử ở `loadtest_db`.
  Kịch bản k6 dùng chung với `make loadtest` (`loadtest/k6` đóng vào jar). Runbook `docs/runbooks/loadtest.md`.
- [x] GitHub repo **public**: https://github.com/MarkusKeithThomas/unbutu-platform (commit author `chthuong` + email noreply GitHub).

Còn mở:
- [ ] Frontend: React + Vite (đề xuất)?
- [ ] Bật BIOS "Power On When AC Detected" – chờ người dùng xác nhận.
- [ ] Chiến lược backup DB.
- [ ] Có tắt SSH bằng mật khẩu (chỉ dùng key) không?
