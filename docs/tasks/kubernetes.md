# Task – chuyển prod từ Docker Compose sang k3s + Argo CD (K8S)

Mục tiêu: **học Kubernetes + GitOps trên hệ thống thật**: prod trên `unbutu` chạy trong cluster **k3s 1 node**, deploy bằng
**Argo CD** (pull từ git), vẫn giữ: build image một lần, deploy theo digest, Approve thủ công, secret chỉ ở AWS (ADR-0004),
chỉ `127.0.0.1:8080` → Funnel. Local vẫn Docker Compose. Quyết định: ADR-0010 (thay ADR-0001).

Mô hình học (2026-11-29): **cluster A** = k3s trên `unbutu` (prod thật: Helm, ESO, Argo CD, CI/CD) + **cluster B** = k3d nhiều
node trên Mac (sân tập: drain, affinity, PDB, NetworkPolicy, RBAC) – task `K8S-LAB-*`. EKS vài giờ rồi xoá: tuỳ chọn ở cuối.

Hiện trạng server (đo 2026-11-29): i5-5200U 2 lõi/4 luồng (**CPU là giới hạn chính**), 11 GiB RAM (dùng 4,8, available 6,7),
disk trống 395 GB, Ubuntu 24.04, kernel 6.8, cgroup v2. Chung máy: compose `observability` (SigNoz), `sds` + self-hosted runner
repo khác – **không được làm hỏng**. k3s + Argo CD + ESO ≈ +1,2 GB → không chạy song song compose và k8s lâu (≈ 10 GB).

Thứ tự làm (2026-11-29): K8S-1 → **K8S-7 (Argo CD)** → 2 → 3 → 4 → 5 → 6 → 8 → 9 → 10.

## Đã chốt (2026-11-29, người dùng)
- **Repo GitOps** = thư mục `prod/k8s/` trong `pro-ticket-workload` (Argo đọc bằng deploy key chỉ đọc).
- **Stateful vào k8s**: Postgres/Redis/Redpanda thành StatefulSet + PVC `local-path`.
- ufw thêm `allow from 10.42.0.0/16` + `10.43.0.0/16` (pod/service k3s).

## Đang mở
- [ ] **K8S-10 · còn**: cảnh báo khi Job `pg-backup` fail (hiện chỉ xem `kubectl get jobs`); dashboard SigNoz docker_stats → pod metrics (kubelet_stats); Tailscale `tag:ci` + trust credential: **đã xoá** (người dùng, 2026-11-29); SSM
  `/unbutu/prod/<svc>/env-map`: **đã xoá** (pro-ticket-workload #22, 2026-11-29). Tuỳ chọn: bootstrap còn cấp `ssm:*` trên
  `parameter/unbutu/*` cho role apply + boundary → thu hẹp khi sửa bootstrap lần tới.

### Bài tập phụ (cluster B – k3d trên Mac, xen kẽ sau K8S-2)
- [ ] **K8S-LAB-1 · Nhiều node**: k3d 1 server + 2 agent, cài chart của app; `kubectl drain`, `PodDisruptionBudget`, anti-affinity, node chết.
- [ ] **K8S-LAB-2 · NetworkPolicy + RBAC**: chỉ gateway gọi được service; ServiceAccount/Role "dev chỉ xem log" (khớp G3 §7).
- [ ] **K8S-LAB-3 (tuỳ chọn) · EKS vài giờ**: Terraform dựng EKS + ALB + IRSA + EBS CSI, deploy chart, rồi `destroy`.

## Đã xong
- 2026-11-29: **K8S-1 cài k3s** `v1.37.2+k3s1` (config `deploy/k8s/k3s/`): node Ready, coredns/metrics-server/local-path chạy,
  pod có DNS + ra Internet; không cổng mới trên `0.0.0.0` (đổi flannel sang `host-gw` để bỏ VXLAN `udp 8472`); Docker/prod/SigNoz/`sds`
  không ảnh hưởng (`/api/catalog/ping` ok); RAM available 6,7 → 5,9 GiB. Namespace `prod`/`infra`/`argocd`/`external-secrets`.
  Kubeconfig Mac `~/.kube/unbutu.yaml` (qua tailnet).
- 2026-11-29: **K8S-7 cài Argo CD** (chart `argo/argo-cd` 10.20.0, app v3.6.3; values `pro-ticket-workload/prod/k8s/argocd/values.yaml`):
  không dex/notifications, RAM ~170 MiB lúc rảnh. UI **https://unbutu.tail3c11f4.ts.net:10443** (chỉ tailnet, `tailscale serve`
  → Service `argocd-ui` ClusterIP cố định `10.43.100.10` – không publish cổng). Repo GitOps đọc bằng deploy key chỉ đọc
  (Secret `argocd/repo-pro-ticket-workload`). App-of-apps: `root` (tự sync) → AppProject `prod` + app `namespaces` (sync tay).
  Terraform bỏ qua `prod/k8s/**` (pro-ticket-workload #10, #11).
  Sự cố: Argo `DeadlineExceeded` khi đọc git – `cni0` còn MTU 1450 từ VXLAN sau khi đổi sang `host-gw`, pod mới MTU 1500 →
  gói lớn rơi (SSH bắt tay được, `git fetch` treo). Sửa: `ip link set cni0 mtu 1500` + restart pod cũ (sau reboot tự đúng).
- 2026-11-29: K8S-7 xong hẳn – người dùng đổi mật khẩu admin, bấm SYNC app `namespaces` (Synced/Healthy, 3 namespace có
  tracking-id của Argo); đã xoá `argocd-initial-admin-secret`. Bẫy: đổi mật khẩu → phiên cũ bị huỷ, bấm SYNC bị từ chối
  âm thầm (`Unauthenticated`) → đăng nhập lại rồi mới sync.
- 2026-11-29: **K8S-2 chart `spring-service`** (`deploy/k8s/charts/`, #60): Deployment + Service theo digest (fail nếu thiếu),
  probe Actuator (startup ≤ 300 s), non-root/root fs chỉ đọc/drop ALL, env từ Secret `<svc>-env` + OTel. Workflow `k8s.yml`
  (helm lint --strict + kubeconform); `ci.yml` bỏ qua `deploy/k8s/**`. App `catalog-service` multi-source (chart repo này +
  `pro-ticket-workload/prod/k8s/values/catalog-service.yaml`, PR #12). Thứ tự merge: chart trước, app sau.
- 2026-11-29: **K8S-3 External Secrets** (ESO 2.15.0 qua Argo, pro-ticket-workload #13/#14; chart #62): `ClusterSecretStore
  aws-secretsmanager` (IAM user chỉ đọc `unbutu-server`, key ở Secret `external-secrets/aws-unbutu-server` – pipe từ `/root/.aws`
  trên server) **Valid**. Thiết kế: Argo nạp thẳng `prod/services/<svc>/env.yaml` làm Helm values (nguồn duy nhất, cùng file
  Terraform đọc) – `env:` → biến thường, `secrets:` → `ExternalSecret <svc>-env`. SSM env-map chỉ còn cho `deploy.sh` (bỏ ở K8S-10).
- 2026-11-29: **K8S-4 hạ tầng stateful** (chart `deploy/k8s/charts/infra` #63, app `infra` pro-ticket-workload #15): Postgres 17 /
  Redis 7.4 / Redpanda 25.2 = StatefulSet + PVC `local-path` ở ns `infra`, non-root, cùng tham số compose; ExternalName
  `postgres`/`redis`/`redpanda` ở ns `prod`. Postgres khởi tạo **rỗng** (đủ 7 `*_db`). Kiểm: `catalog-service` trên k8s Ready,
  `/api/catalog/ping` ok, Flyway 5 migration, topic `catalog.event.v1` trên Redpanda k8s. RAM available 6,7 → 4,1 GiB
  (catalog + hạ tầng chạy trùng compose) → **thêm 7 service còn lại không đủ RAM khi compose còn chạy** → K8S-9 phải dừng compose.
  Compose chưa stop gì: bản k8s chưa nhận traffic thật.
- 2026-11-29: **K8S-5 OTel** (chart `deploy/k8s/charts/otel-collector` #65, app pro-ticket-workload #16): collector `otelcol-k8s`
  0.166.0 ở ns `infra`, `hostNetwork`, OTLP 4317/4318 + health chỉ nghe IP tailnet (không 0.0.0.0, tắt 8888) → `otlp_http`
  `127.0.0.1:14318` = SigNoz ingester publish **loopback** (`compose.observability.yml`, người dùng cho phép deploy). Thêm: log pod
  `/var/log/pods/{prod,infra}_*` (parse ECS, `service.name` = nhãn `app.kubernetes.io/name`), `kubelet_stats` (CPU/RAM pod).
  Kiểm ClickHouse 5′: 900 span catalog có `k8s.pod.name`, 25 log `catalog-service`, 920 mẫu `k8s.pod.*`. Chart `spring-service`
  không đổi (ExternalName `otel-collector` ở ns `prod`). Dashboard CPU/RAM theo pod: làm ở K8S-9/10 (thay panel docker_stats).
- 2026-11-29: **K8S-6 đường vào – bản thử** (chart 0.3.0 #67, app pro-ticket-workload #17): chart `spring-service` có `hostPort`
  **chỉ 127.0.0.1** (fail nếu IP khác), có hostPort → rolling update `maxSurge 0/maxUnavailable 1` (1 node, nhả cổng trước = downtime
  ngắn mỗi deploy, như compose). hostPort = DNAT của CNI portmap (không có socket LISTEN – `ss` không thấy). `api-gateway` k8s trên
  `127.0.0.1:18080`: `/api/catalog/**` 200 (gọi catalog k8s, DB rỗng), `/api/identity/ping` 500 (chưa có identity trên k8s – đúng);
  IP tailnet/LAN đóng. Funnel vẫn → gateway compose `:8080` (200). RAM available 3,8 GiB.
  Phương án khác nếu muốn deploy gateway không downtime: Funnel → ClusterIP cố định (như Argo UI) thay hostPort – hỏi ở K8S-9.
- 2026-11-29: **K8S-8 CD GitOps – code** : `deploy.yml` (sau deploy compose + kiểm Internet) checkout pro-ticket-workload bằng deploy key
  **ghi chỉ repo đó** (`GITOPS_DEPLOY_KEY`, secret environment `production` → chỉ sau Approve, chỉ `main`), `yq` đổi `image.digest` +
  `appVersion` trong `prod/k8s/values/<svc>.yaml` (chỉ service đã có file; kiểm `image.repository` khớp), commit `deploy(prod): …`,
  push (rebase + thử 3 lần). Argo: `catalog-service`, `api-gateway` bật **auto-sync + selfHeal + prune**; `infra`/ESO/otel vẫn tay.
- 2026-11-29: **K8S-8 chạy thật lần đầu** (Release `46255350006` lần 2, commit `0d5d779`): commit GitOps `b5c99ef`
  `deploy(prod): api-gateway catalog-service → 0d5d779` → Argo tự sync (≤ 3′, không bấm SYNC), 2 pod lên digest mới, gateway k8s
  `:18080` → catalog 200, compose `:8080` 200. Lần 1 fail: bản Deploy cũ `782e31f` (chờ duyệt từ 09:17) cũng được Approve → bị cancel
  giữa chừng nhưng `deploy.sh` trên server vẫn chạy hết (compose về `782e31f` vài phút) → giữ lock → bản mới fail "đang có lần deploy
  khác chạy". Bài học ghi ở CLAUDE.md "Bẫy".
- 2026-11-29: **K8S-9 cutover** (runbook `docs/runbooks/k8s-cutover.md`, downtime ~9′): chart spring-service 0.4.0 (uid đổi được),
  infra 0.2.1 (kafka-ui; pod template không nhãn chart – #72, #73); pro-ticket-workload #19 (app + values 7 service), #20 (replicas 1,
  gateway `127.0.0.1:8080`, kafka-ui `:8091`). Postgres `pg_dump | pg_restore --clean` 7 DB khớp số dòng; Redis `MIGRATE COPY` 45 key;
  Redpanda topic tạo lại rỗng (outbox xả, lag 0). Compose `prod-*` stop (giữ volume), `deploy.sh` → `deploy.sh.disabled-k8s`,
  Deploy chỉ commit GitOps (#74). Funnel không đổi. Kiểm: 9 deployment Ready, Funnel `/` + catalog + inventory 200, SigNoz có trace 8 service.
  Gồm phần còn lại của K8S-6 (gateway :8080).
- 2026-11-29: **K8S-10 phần 1** (người dùng yêu cầu dọn sau khi mua vé + QR OK trên k8s): **sync-wave** (pro-ticket-workload #21) –
  digest chuyển sang `apps/<svc>.yaml` (`helm.valuesObject`), wave: hạ tầng âm → identity+catalog(1) → inventory+payment(2) →
  booking+notification(3) → loadtest+frontend(4) → gateway(5); health Lua cho Application (`argocd/values.yaml`, `helm upgrade`);
  app hạ tầng auto-sync (namespaces/ESO/infra không prune). **CI/CD** (#76): job deploy gộp vào `release.yml`, chờ gateway báo SHA
  qua Internet; xoá `deploy.yml`, `deploy.sh`, `compose.app.yml`, smoke compose; xoá secret `DEPLOY_SSH_KEY`, biến `DEPLOY_KNOWN_HOSTS`,
  `TS_OIDC_*`. **Server**: xoá 13 container + 3 volume + network `prod_default` + image cũ (−33 GB), `/opt/unbutu-platform/{bin,prod}`,
  user `deploy` + sudoers. **Tài liệu**: runbook `k8s.md`, ARCHITECTURE §2/§4.1/§4.3/§4.6/§6/§7, README, ADR-0005 bị thay thế.
- 2026-11-29: **Deploy đầu tiên theo sync-wave** (Release `46276395476`, `2055f33`): commit GitOps `8a56665` 15:09:37 → pod lên đúng
  thứ tự: identity+catalog 15:11:34 → inventory+payment 15:13:13 → booking+notification 15:14:43 → frontend+loadtest 15:16:03 →
  gateway 15:17:14 (Ready 15:18:02); mỗi wave chờ wave trước Ready (~8 s). Job chờ gateway báo SHA: xanh sau ~495 s. 0 ERROR, 0 restart,
  load 3,2–3,9 (lần deploy 9 JVM cùng lúc trước đó: 7,8).
- 2026-11-29: **Gateway không downtime** (người dùng đồng ý đổi Funnel): chart spring-service 0.5.0 `publicService` (#80) → Service
  `api-gateway-public` ClusterIP cố định `10.43.100.20:80` (pro-ticket-workload #23) → `sudo tailscale funnel --bg --https=443
  http://10.43.100.20:80` (đổi ~60 ms, 15:24 UTC) → bỏ hostPort (#24) → rolling `maxSurge 1`. Đo lúc rollout: 56/56 request public 200.
  `127.0.0.1:8080` đã đóng.
- 2026-11-29: **Backup Postgres** (người dùng đồng ý ~0,40 USD/tháng – chủ yếu phí secret): bucket `unbutu-pg-backup-038774852192`
  (versioning, SSE, chặn public, TLS-only, giữ 30 ngày) + user `backup/unbutu-pg-backup` chỉ PutObject (bootstrap, admin apply);
  key → Secrets Manager `unbutu/prod/pg-backup` → ESO; chart infra 0.3.0 CronJob `pg-backup` 02:00 VN (#82, pro-ticket-workload #25).
  Chạy thử: 9 file / 3,8 MB; diễn tập khôi phục 7 DB vào Postgres tạm khớp 100% số dòng; key bị chặn list/đọc/xoá.
- 2026-11-29: **K8S-1 thử reboot** (từ xa, người dùng đồng ý): `systemctl reboot` 15:41:48 UTC → SSH lại 15:43:08 → node Ready 15:43:14
  → mọi pod Ready 15:46:47. Site public lỗi 15:41:50 → 15:46:47 (**~5′**: máy lên ~80 s + 9 JVM khởi động cùng lúc ~3,5′ – sync-wave
  không áp khi reboot). Funnel/serve (:443, :8443, :9443, :10443, :10000), SigNoz, `sds-web`, 15 app Argo Synced/Healthy, dữ liệu
  Postgres/Redis còn nguyên, `cni0` MTU 1500, không cổng mới trên 0.0.0.0. Funnel `:10000` → `sds-web`: người dùng xác nhận cố ý public.
  Repo GitOps private gói free → không có branch protection (push thẳng `main`).
