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
- [ ] **K8S-1 · còn: thử reboot** (hỏi người dùng – prod tắt ~2′): k3s tự lên sau tailscaled (drop-in `10-wait-tailscale.conf`),
  compose `prod`/SigNoz/`sds` cũng lên. Phần cài đặt đã xong – xem "Đã xong".
- [ ] **K8S-6 · còn (làm ở K8S-9)**: đổi `hostPort.port` 18080 → 8080 trong `pro-ticket-workload/prod/k8s/values/api-gateway.yaml`
  sau khi stop gateway compose; Funnel không đổi. Phần thử đã xong – xem "Đã xong".
- [ ] **K8S-9 · Chạy thử + cutover** (1 lần thật, không có staging → checklist rollback viết trước): dựng đủ trên `:18080` song song ngắn,
  smoke; cửa sổ bảo trì: xả outbox → stop service compose → `pg_dump` → restore vào Postgres k8s → Redis trống (inventory dựng lại từ
  sổ cái Postgres) → topic Redpanda tạo lại → đổi gateway sang `:8080` → smoke + load test `browse` so baseline.
  Compose chỉ `stop` (không xoá volume) giữ 1 tuần để rollback.
- [ ] **K8S-10 · Dọn dẹp + vận hành**: **workflow** (người dùng yêu cầu 2026-11-29 – bớt CI): xoá `deploy.yml` (job duyệt +
  commit digest đã gộp vào `release.yml` ở K8S-8; rollback = `git revert` ở pro-ticket-workload / Argo Rollback); `ci.yml` bỏ bước
  smoke `compose.app.yml`; giữ `k8s.yml` riêng (gộp vào CI → sửa chart lại build image + Release). Đích: unbutu-platform còn
  CI + Release + K8s manifests, pro-ticket-workload còn Terraform. Kèm xoá secret `DEPLOY_SSH_KEY`, biến `DEPLOY_KNOWN_HOSTS`.
  Hạ tầng: bỏ `deploy.sh`, `DEPLOY_SSH_KEY`, user `deploy`, ACL `tag:ci → :22` (tag:ci còn cần không?),
  `compose.app.yml` prod; CronJob backup Postgres (`pg_dump` → nơi lưu ngoài máy); runbook `docs/runbooks/k8s.md` (kubectl, Argo
  rollback, khôi phục PVC, k3s upgrade); cập nhật `ARCHITECTURE.md` (§2, §4.3, §4.6, §6.2, §12), README, CLAUDE.md (quy tắc cổng).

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
  Repo GitOps private gói free → không có branch protection (push thẳng `main`).
