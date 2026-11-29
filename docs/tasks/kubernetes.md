# Task – chuyển prod từ Docker Compose sang k3s + Argo CD (K8S)

Mục tiêu: **học Kubernetes + GitOps trên hệ thống thật**: prod trên `unbutu` chạy trong cluster **k3s 1 node**, deploy bằng
**Argo CD** (pull từ git), vẫn giữ: build image một lần, deploy theo digest, Approve thủ công, secret chỉ ở AWS (ADR-0004),
chỉ `127.0.0.1:8080` → Funnel. Local vẫn Docker Compose. Quyết định: ADR-0010 (thay ADR-0001).

Mô hình học (2026-11-29): **cluster A** = k3s trên `unbutu` (prod thật: Helm, ESO, Argo CD, CI/CD) + **cluster B** = k3d nhiều
node trên Mac (sân tập: drain, affinity, PDB, NetworkPolicy, RBAC) – task `K8S-LAB-*`. EKS vài giờ rồi xoá: tuỳ chọn ở cuối.

Hiện trạng server (đo 2026-11-29): i5-5200U 2 lõi/4 luồng (**CPU là giới hạn chính**), 11 GiB RAM (dùng 4,8, available 6,7),
disk trống 395 GB, Ubuntu 24.04, kernel 6.8, cgroup v2. Chung máy: compose `observability` (SigNoz), `sds` + self-hosted runner
repo khác – **không được làm hỏng**. k3s + Argo CD + ESO ≈ +1,2 GB → không chạy song song compose và k8s lâu (≈ 10 GB).

## Quyết định chờ chốt (trước task liên quan)
- [ ] **Repo GitOps** (trước K8S-7): đề xuất thư mục `prod/k8s/` trong `pro-ticket-workload` (cấu hình prod đã ở đó) – hay repo mới
  `unbutu-gitops`. Không để trong repo này: mỗi lần bump digest lại sinh commit trên `main` → CI.
- [ ] **Stateful trong k8s** (trước K8S-4): đề xuất Postgres/Redis/Redpanda thành StatefulSet + PVC `local-path` (học StatefulSet/PVC);
  phương án khác: tạm giữ ở compose (ít rủi ro dữ liệu, mạng pod ↔ container rối).

## Đang mở
- [ ] **K8S-1 · ADR-0010 + cài k3s** (hỏi người dùng trước khi cài): k3s `--disable traefik --disable servicelb`
  (servicelb publish ra `0.0.0.0` – cấm), API server chỉ nghe IP tailnet (`--bind-address 100.67.135.86`, `--tls-san`),
  `--write-kubeconfig-mode 600`; kubeconfig trên Mac qua tailnet. Kiểm: `kubectl get nodes` Ready, Docker/`prod`/`sds`/SigNoz
  vẫn chạy, `ss -ltnp` không có cổng mới trên `0.0.0.0`, ufw không đổi. Namespace: `prod`, `infra`, `argocd`, `external-secrets`.
- [ ] **K8S-2 · Helm chart chung `spring-service`** (`deploy/k8s/charts/`): Deployment + Service, probe `/actuator/health/{liveness,readiness}`,
  `resources` theo `mem_limit` hiện tại, `JAVA_TOOL_OPTIONS`/OTel agent, `SERVICE_NAME`, image **theo digest**, `envFrom` Secret của service;
  `values-<svc>.yaml` cho 8 service Spring + chart nhỏ cho `frontend`. Kiểm: `helm lint`, `helm template | kubeconform`.
- [ ] **K8S-3 · Secret bằng External Secrets Operator**: cài ESO (Helm), `ClusterSecretStore` AWS (IAM user chỉ đọc `unbutu-server`,
  key do admin tạo thẳng vào K8s Secret qua pipe – không in ra), `ExternalSecret` mỗi service đọc SSM `/unbutu/prod/<svc>/env-map`
  + Secrets Manager → K8s Secret cùng key như `env/<svc>.env` hiện tại. `pro-ticket-workload` không đổi (chỉ thêm quyền nếu thiếu).
  Thiếu key → ExternalSecret báo lỗi, pod không lên (giống `deploy.sh` dừng).
- [ ] **K8S-4 · Hạ tầng stateful** (namespace `infra`): Postgres 17 (StatefulSet + PVC, tái dùng `postgres/init/01-create-service-databases.sh`
  qua ConfigMap), Redis (`noeviction` như hiện tại), Redpanda (1 node, `--memory=1G`), kafka-ui (chỉ đọc). Service DNS giữ tên cũ
  (`postgres`, `redis`, `redpanda`) qua `ExternalName`/cùng namespace để không đổi env của service.
- [ ] **K8S-5 · Nối observability**: SigNoz vẫn ở compose `observability`. Pod gửi OTLP tới 1 **OTel Collector trong cluster**
  (`deploy/k8s/otel/`), collector này forward sang collector SigNoz mà không mở cổng ra LAN (bind `docker0`/`127.0.0.1` + hostNetwork,
  chọn khi làm). Kiểm: trace/log có `k8s.pod.name`, dashboard Service RED vẫn đủ panel.
- [ ] **K8S-6 · Đường vào**: `api-gateway` dùng `hostPort` + `hostIP: 127.0.0.1` (lúc thử `:18080`, cutover `:8080`); Funnel không đổi.
  Kiểm: `ss -ltnp` chỉ `127.0.0.1`, `curl --resolve` từ Internet tới `/api/catalog/ping` (sau cutover).
- [ ] **K8S-7 · Cài Argo CD** (Helm, bản tối giản: không dex, 1 replica, tắt notifications nếu không cần): UI chỉ tailnet qua
  `tailscale serve` (cổng mới – hỏi người dùng), đăng nhập admin, repo GitOps đọc bằng deploy key chỉ đọc. App-of-apps +
  AppProject `prod` (chỉ namespace `prod`/`infra`, chỉ repo GitOps). Sync policy ban đầu: **tay**.
- [ ] **K8S-8 · CI/CD sang GitOps**: `release.yml` giữ nguyên (build 1 lần, push GHCR, `images.env` digest). `deploy.yml`: sau **Approve**
  (environment `production`) → không SSH nữa, mà commit/PR cập nhật digest vào `values` prod ở repo GitOps (token hẹp: fine-grained PAT
  hoặc GitHub App chỉ repo đó) → Argo CD sync (bật auto-sync + self-heal khi đã tin). Rollback = `git revert` / Argo rollback.
  `ci.yml`: thêm `helm lint` + `helm template` + `kubeconform` cho `deploy/k8s/**`. Kiểm từ Internet qua Funnel như cũ.
- [ ] **K8S-9 · Chạy thử + cutover** (1 lần thật, không có staging → checklist rollback viết trước): dựng đủ trên `:18080` song song ngắn,
  smoke; cửa sổ bảo trì: xả outbox → stop service compose → `pg_dump` → restore vào Postgres k8s → Redis trống (inventory dựng lại từ
  sổ cái Postgres) → topic Redpanda tạo lại → đổi gateway sang `:8080` → smoke + load test `browse` so baseline.
  Compose chỉ `stop` (không xoá volume) giữ 1 tuần để rollback.
- [ ] **K8S-10 · Dọn dẹp + vận hành**: bỏ `deploy.sh`, `DEPLOY_SSH_KEY`, user `deploy`, ACL `tag:ci → :22` (tag:ci còn cần không?),
  `compose.app.yml` prod; CronJob backup Postgres (`pg_dump` → nơi lưu ngoài máy); runbook `docs/runbooks/k8s.md` (kubectl, Argo
  rollback, khôi phục PVC, k3s upgrade); cập nhật `ARCHITECTURE.md` (§2, §4.3, §4.6, §6.2, §12), README, CLAUDE.md (quy tắc cổng).

### Bài tập phụ (cluster B – k3d trên Mac, xen kẽ sau K8S-2)
- [ ] **K8S-LAB-1 · Nhiều node**: k3d 1 server + 2 agent, cài chart của app; `kubectl drain`, `PodDisruptionBudget`, anti-affinity, node chết.
- [ ] **K8S-LAB-2 · NetworkPolicy + RBAC**: chỉ gateway gọi được service; ServiceAccount/Role "dev chỉ xem log" (khớp G3 §7).
- [ ] **K8S-LAB-3 (tuỳ chọn) · EKS vài giờ**: Terraform dựng EKS + ALB + IRSA + EBS CSI, deploy chart, rồi `destroy`.

## Đã xong
