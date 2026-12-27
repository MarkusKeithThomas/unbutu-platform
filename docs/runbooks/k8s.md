# Runbook – Vận hành prod trên k3s + Argo CD (ADR-0010)

Từ Mac: `export KUBECONFIG=~/.kube/unbutu.yaml` (API k3s chỉ trên IP tailnet). Argo UI: `https://unbutu.tail3c11f4.ts.net:10443`.
GitOps: repo private `pro-ticket-workload/prod/k8s/` (`apps/` = Application + digest, `values/` = cấu hình k8s), chart ở
`deploy/k8s/charts/` (repo này). Biến/secret service: `pro-ticket-workload/prod/services/<svc>/env.yaml` (ADR-0004).

## Xem nhanh
```bash
kubectl get pods -A                                   # mọi pod
kubectl -n prod logs -f deploy/<svc>                  # log (JSON ECS); log cũ + trace: SigNoz :8443
kubectl -n argocd get app                             # Synced/Healthy từng app
kubectl -n argocd get app <app> -o jsonpath='{.status.sync.revisions}'   # đang chạy commit GitOps nào
curl -s https://unbutu.tail3c11f4.ts.net/actuator/info               # SHA gateway đang chạy
```

## Deploy / rollback
- Deploy: merge `main` → CI → Release → **Approve** (chỉ Approve 1 bản, Cancel bản cũ đang chờ) → commit `deploy(prod): …`
  ở pro-ticket-workload → Argo `root` rollout theo wave (hạ tầng → identity+catalog → inventory+payment → booking+notification →
  loadtest → gateway), ~8–9′ (đo 2026-11-29). Đó là khi đổi cả 8 service; service không đổi code thì giữ nguyên bản cũ. Job xanh khi các service vừa deploy báo đúng SHA (`/api/versions/<tên>`).
  Gateway: Funnel → ClusterIP cố định `10.43.100.20:80` (Service `api-gateway-public`) → rolling update không downtime.
- Rollback: PR `git revert <commit deploy(prod)>` ở pro-ticket-workload → merge → Argo áp lại digest cũ theo wave.
  Gấp: Argo UI → app → History and Rollback (tạm thời – phải tắt auto-sync app đó, nếu không selfHeal trả về git).
- Đổi cấu hình service: PR sửa `env.yaml` / `values/<svc>.yaml` → merge → Argo tự sync (app service, `infra`, ESO, otel đều auto).
  `infra` không prune: tài nguyên bỏ khỏi chart phải xoá tay.

## Can thiệp tay (sự cố)
Root + app con có **selfHeal** → `kubectl scale/edit` bị trả về git trong vài giây. Muốn giữ thay đổi tay:
```bash
kubectl -n argocd patch app root --type json -p '[{"op":"remove","path":"/spec/syncPolicy/automated"}]'
kubectl -n argocd patch app <app> --type json -p '[{"op":"remove","path":"/spec/syncPolicy/automated"}]'
# … xử lý … rồi bật lại (root trả automated cho app con):
kubectl apply -f ~/pro-ticket-workload/prod/k8s/root.yaml
```
Restart 1 service: `kubectl -n prod rollout restart deploy/<svc>` (không đổi git → Argo không trả về).

## Secret (External Secrets)
- Đổi value trên AWS Secrets Manager → Secret k8s cập nhật ≤ 1h; ngay: `kubectl -n prod annotate externalsecret <svc>-env force-sync=$(date +%s) --overwrite`
  rồi `rollout restart` (pod chỉ đọc env lúc khởi động).
- ESO đọc AWS bằng IAM user chỉ đọc `unbutu-server` (Secret `external-secrets/aws-unbutu-server`, tạo tay từ `/root/.aws`).

## Dữ liệu (PVC `local-path` trên ổ unbutu)
- Postgres: `kubectl -n infra exec -it postgres-0 -- psql -U postgres -d <svc>_db`. Dump tay:
  `kubectl -n infra exec postgres-0 -- pg_dump -U postgres -Fc <db> > <db>.dump`. Khôi phục: `pg_restore --clean --if-exists`
  (cách làm + kiểm số dòng: `docs/runbooks/k8s-cutover.md` bước 5).
- Redis: `kubectl -n infra exec -it redis-0 -- redis-cli`. Redpanda: `kubectl -n infra exec redpanda-0 -- rpk topic list`
  (kafka-ui chỉ đọc: `:9443`).
- PVC nằm ở `/var/lib/rancher/k3s/storage/pvc-*` trên server. Xoá StatefulSet **không** xoá PVC; xoá PVC = mất dữ liệu.

## Backup Postgres (CronJob `infra/pg-backup`, 02:00 giờ VN)
- Mỗi ngày: `pg_dump -Fc` từng DB + `globals.sql` (role, không hash mật khẩu) + `SHA256SUMS` →
  `s3://unbutu-pg-backup-038774852192/postgres/<UTC ts>/`. Giữ 30 ngày (lifecycle), versioning bật.
- Key trong cluster (user `backup/unbutu-pg-backup`, Secret `infra/pg-backup-aws` qua ESO) **chỉ PutObject** – không list/đọc/xoá
  (đã kiểm 2026-11-29). Hạ tầng: `pro-ticket-workload/bootstrap/pg-backup.tf` (admin apply).
- Kiểm: `kubectl -n infra get cronjob pg-backup; kubectl -n infra get jobs` (Job giữ 7 ngày) · log: `kubectl -n infra logs job/<job> -c dump|upload`.
  Chạy ngay: `kubectl -n infra create job pg-backup-tay-$(date +%H%M) --from=cronjob/pg-backup`.
- **Khôi phục** (quyền admin từ Mac – key trong cluster không đọc được):
  ```bash
  aws s3 ls s3://unbutu-pg-backup-038774852192/postgres/                     # chọn bản <ts>
  aws s3 cp --recursive s3://unbutu-pg-backup-038774852192/postgres/<ts>/ ./bk && cd bk && shasum -a 256 -c SHA256SUMS
  # DB đích: dừng service dùng DB đó (scale 0 – tắt auto-sync trước, mục "Can thiệp tay"), rồi:
  kubectl -n infra exec -i postgres-0 -- pg_restore -U postgres --clean --if-exists --exit-on-error -d <db> < <db>.dump
  # Postgres mới tinh (mất PVC): script init tạo lại role + DB; globals.sql chỉ cần khi thiếu role.
  ```
  Diễn tập 2026-11-29: restore 7 DB vào Postgres tạm (`kubectl run restore-drill --image=postgres:17-alpine`) → số dòng từng bảng
  khớp 100% với DB thật, owner đúng. Nên diễn tập lại mỗi quý. Mất key AWS (key rotation): tạo key mới → `put-secret-value`, xoá key cũ.

## Reboot máy
Mọi thứ tự lên (đã thử 2026-11-29): k3s chờ tailscaled có IP (drop-in `10-wait-tailscale.conf`), container SigNoz/`sds` `unless-stopped`,
Funnel/serve lưu trong tailscaled. Site public lỗi **~5′** (máy lên ~80 s + 9 JVM khởi động cùng lúc). Sau reboot kiểm:
`kubectl get pods -A` (không còn pod chưa Ready), `kubectl -n argocd get app`, Funnel `https://unbutu.tail3c11f4.ts.net/`.

## Argo CD / k3s
- Nâng cấp / đổi cấu hình Argo: `helm upgrade argocd argo/argo-cd -n argocd --version <v> -f ~/pro-ticket-workload/prod/k8s/argocd/values.yaml`.
- Mật khẩu admin Argo: đổi trên UI (User Info). Không có SSO.
- k3s: cấu hình + cài lại + bẫy MTU `cni0`: `deploy/k8s/k3s/README.md`. Nâng cấp: chạy lại script cài với `INSTALL_K3S_VERSION`
  (prod tắt ~1′), kiểm `kubectl get nodes` + mọi app Healthy.
