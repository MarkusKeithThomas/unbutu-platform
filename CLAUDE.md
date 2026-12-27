# CLAUDE.md

Đọc **`HANDOFF.md`** trước (chỉ ghi việc cần làm ngay). Cuối mỗi phiên: **viết đè** `HANDOFF.md` – không nối thêm, không chép lại task đã xong. Chỉ mở **đúng mục cần** của `ARCHITECTURE.md` (~400 dòng) / `docs/setup-steps.md` / ADR khi việc đang làm đụng tới – không đọc hết để tiết kiệm token.
Task theo từng mảng: `docs/tasks/<mảng>.md` – **chỉ đọc mục "Đang mở"**, mục "Đã xong" là lưu trữ, không đọc lại.

## Tóm tắt nhanh
- Microservice Java Spring Boot, mỗi pod = 1 service, **k3s 1 node + Argo CD** trên 1 máy (`unbutu`, Ubuntu 24.04) từ 2026-11-29 (K8S-9, ADR-0010). Namespace `prod` (service), `infra` (Postgres/Redis/Redpanda/kafka-ui/otel). Kubeconfig Mac: `~/.kube/unbutu.yaml`.
- Public: UI trên Vercel `https://unbutu-tickethub.vercel.app` (chỉ gói Hobby miễn phí, tự deploy khi `frontend/` đổi trên `main` – `docs/tasks/frontend.md`) → rewrite `/api/*` → `https://unbutu.tail3c11f4.ts.net` (Tailscale Funnel) → `http://10.43.100.20:80` (Service ClusterIP cố định `api-gateway-public` trên k3s).
- Trạng thái + API đang có: `README.md`. Task theo mảng: `docs/tasks/`. Repo cấu hình prod `~/pro-ticket-workload`: AWS `038774852192`, `ap-southeast-1`.
- Truy cập server: `ssh unbutu` = **máy chủ đặt tại nhà** (laptop HP ProBook 450 G2, i5-5200U 2 nhân/4 luồng, 12 GB RAM) qua Tailscale, có passwordless sudo. CPU là giới hạn chính: `docs/tasks/capacity.md`. Dùng `ssh -o BatchMode=yes unbutu '...'` cho lệnh không tương tác.

## Quy tắc khi làm việc
- **Bắt đầu mỗi việc mới** (code hay tài liệu): `git checkout main && git pull --ff-only`, rồi tạo nhánh mới từ `main` (`feat/…`, `fix/…`, `docs/…`, `ci/…`) → PR → merge. Không làm tiếp trên nhánh của PR cũ (PR có thể đã merge/squash).
- PR chỉ sửa tài liệu (`*.md`, `docs/**`) hoặc config SigNoz/local không chạy CI/Release/Deploy (`paths-ignore` trong `ci.yml`), nên cứ tạo nhánh và merge thoải mái.
- `private-docs/`: ghi chép cá nhân, bị loại trong `.git/info/exclude` – **không commit/push**.
- Trên server: Funnel (public) chỉ → gateway qua ClusterIP cố định `10.43.100.20:80` – không hostPort, không cổng nào trên máy (ngoại lệ: SigNoz UI `127.0.0.1:3301` → `tailscale serve :8443` – ADR-0006; kafka-ui chỉ đọc `127.0.0.1:8091` → `:9443` – ADR-0008; Argo CD UI → `:10443` (ClusterIP `10.43.100.10`, ADR-0010); k3s API/kubelet chỉ IP tailnet; tất cả chỉ tailnet). Docker bỏ qua ufw – không bao giờ publish ra `0.0.0.0`. (Local: mỗi service mở port cố định trên `127.0.0.1` để debug hybrid.)
- API công khai dưới `/api/<domain>/**`; service gọi nhau bằng `http://<service-name>:8080`, URL từ biến môi trường.
- Log ra stdout dạng JSON ECS (prod), có `trace_id`/`span_id` (OTel Java agent) + `requestId` (`libs/platform-starter`; gateway: access log); service servlet mới phải phụ thuộc `libs:platform-starter`; gọi service khác chỉ qua `RestClient.Builder`/`WebClient.Builder` được inject (để propagate trace header).
- 2 môi trường: local (MacBook) và prod (server, qua CI/CD) – không có staging. Prod app chạy trên k3s (Funnel → ClusterIP `10.43.100.20` của Service `api-gateway-public`; gateway rollout không downtime); compose chỉ còn `observability` (SigNoz: ClickHouse + OTel Collector – `deploy/compose.observability.yml`, admin chạy tay theo `docs/runbooks/signoz.md`, ADR-0006).
- Cấu hình + secret prod (ADR-0004): biến của service khai báo trong repo private `~/pro-ticket-workload` (`prod/services/<svc>/env.yaml`, PR → plan, merge → apply); value chỉ ở AWS Secrets Manager. Không có `.env` gõ tay, không đưa value vào git/Terraform/log. Deploy prod: Approve job Deploy (trong `release.yml`) → commit digest vào `pro-ticket-workload/prod/k8s/apps/<svc>.yaml` (`helm.valuesObject`) → Argo CD rollout theo sync-wave → job chờ các service vừa deploy báo đúng SHA. Service không đổi code giữ nguyên bản cũ (`deploy/scripts/service-paths.sh`). Vận hành: `docs/runbooks/k8s.md`.
- `pro-ticket-workload/bootstrap/` chỉ admin apply từ Mac – Claude chuẩn bị `plan -out`, người dùng tự chạy `apply`.
- Thêm service mới: thêm folder `prod/services/<service>/env.yaml` ở `pro-ticket-workload` + `prod/k8s/values/<service>.yaml` + `prod/k8s/apps/<service>.yaml` (chart `spring-service`); thêm vào `deploy/compose.local.yml` (port cố định theo bảng trong README, `depends_on` chỉ hạ tầng), tạo `application-local.yml`, thêm database vào `SERVICE_DATABASES`, thêm `PORT_<service>` trong Makefile nếu chưa có.
- Làm việc với người dùng: từng bước nhỏ, giải thích mỗi bước, hỏi trước khi cài công cụ hoặc chọn hướng thiết kế.
- Không bật Tailscale SSH, không đổi ufw/Funnel/sleep config khi chưa hỏi người dùng.
- Khi hạ tầng hoặc quyết định thay đổi, cập nhật `ARCHITECTURE.md` (gồm mục "Quyết định").
- Xong một mục trong "Lộ trình senior" (§8): đánh dấu `[x]` + ngày, viết ADR `docs/adr/NNNN-<tên>.md`; sự cố/bài tập incident → `docs/postmortems/`, runbook → `docs/runbooks/`.

## Bẫy đã gặp – đừng lặp lại
- Đã báo người dùng merge PR thì **không push thêm vào nhánh đó** (#14 bị merge trước khi 2 commit sau vào kịp → mất HANDOFF). Thay đổi tiếp theo: nhánh mới từ `main`. Người dùng báo "đã merge/đã làm" → kiểm tra lại (`gh pr view`, query) trước khi làm bước sau.

- Auto mode chặn Claude **merge PR** / **`terraform apply` bootstrap** khi người dùng chưa nói rõ → `terraform plan -out=b.tfplan`, người dùng chạy `! terraform -chdir=bootstrap apply b.tfplan`. Luôn apply bootstrap **trước** khi merge PR phụ thuộc nó.
- Nhiều commit merge liên tiếp: concurrency `deploy-prod` chỉ giữ **1 deploy đang chờ duyệt** → Release cũ hiện `cancelled` là bình thường; Approve bản mới nhất.
- Trước khi Approve: xem Actions còn bản Deploy cũ đang chờ không → **Cancel bản cũ trước**, chỉ Approve 1 bản (2026-11-29: Approve 2 bản → bản cũ deploy đè).
- Không tự bấm Approve deploy (cổng duyệt của người dùng). Không chờ log dài bằng `gh run watch` – người dùng sẽ báo; kiểm tra bằng `gh run view --log-failed`.
- Lệnh tương tác (`aws configure`, `ssh-copy-id`) không chạy được qua `!` → bảo người dùng mở Terminal riêng.
- zsh: biến không tự tách từ (dùng mảng `R=(...)`, `"${R[@]}"`), `$s:l` là modifier, `echo ====` lỗi.
- Docker Desktop trên Mac hay tắt → Testcontainers fail cục bộ; để CI chạy integration test.
- Repo GitHub mới dùng **OIDC immutable subject**: `repo:<owner>@<id>/<repo>@<id>:…` (xem `gh api repos/<r>/actions/oidc/customization/sub`).
- Trong tailnet MagicDNS trả IP 100.x → kiểm tra public: `dig +short @1.1.1.1 <host>` + `curl --resolve`.
- Argo: app service auto-sync + selfHeal → `kubectl scale/edit` bị trả về git trong vài giây; muốn can thiệp tay: tắt `automated` ở `root` trước (root trả lại app con), xong `kubectl apply -f prod/k8s/root.yaml`. App `infra` sync tay.
- Compose prod cũ đã **xoá hẳn** (2026-11-29). Backup Postgres: CronJob `infra/pg-backup` 02:00 → S3 (key chỉ-ghi; khôi phục bằng quyền admin – runbook `k8s.md`).
- Tạo access key AWS bằng pipe → `create-secret`: chạy lại khi secret đã có sẽ **tạo thêm key thừa** (lệnh sau lỗi) → kiểm `aws iam list-access-keys`, xoá key không nằm trong secret.
- Digest nằm ở `apps/<svc>.yaml`, **không** ở `values/<svc>.yaml` (đặt ở values → app con tự sync ngay, mất thứ tự wave).
- Không `kubectl exec … java/jcmd` trong pod prod: JVM thứ hai (kèm OTel agent) vượt giới hạn RAM → pod **OOMKilled** (2026-12-26, catalog lỗi 43 giây). Xem cờ JVM: chạy image đó trên máy local, hoặc xem metrics JVM ở SigNoz.
- Không in value secret ra màn hình/log; key/secret đi thẳng qua pipe (AWS → ssh, ssh-keygen → `gh secret set`).
