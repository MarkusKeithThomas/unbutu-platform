# Runbook – Cutover prod: Docker Compose → k3s (K8S-9, ADR-0010)

Chạy **1 lần thật** (không có staging). Downtime dự kiến 15–30′ (từ lúc stop gateway compose tới lúc gateway k8s
trả 200 qua Funnel). Funnel **không đổi**: vẫn → `127.0.0.1:8080`, chỉ đổi ai giữ cổng (container compose → hostPort k8s).

Lệnh `kubectl` chạy từ Mac (`export KUBECONFIG=~/.kube/unbutu.yaml`); lệnh `docker` chạy trên server (`ssh unbutu`).
Stop/start compose theo tên container (`docker stop prod-<svc>-1`) – container + volume giữ nguyên, `restart: unless-stopped` không tự bật lại sau reboot.

## Chuẩn bị (không downtime) – đã xong trước cửa sổ
- Chart `spring-service` 0.4.0 (uid đổi được – frontend 101), `infra` 0.2.1 (kafka-ui, pod template không nhãn chart).
- pro-ticket-workload #19: app + values 7 service (`replicas: 0`) → 7 ExternalSecret `SecretSynced`; kafka-ui k8s thử `:18091`.
- Nhánh cutover: pro-ticket-workload #20 (replicas 1, gateway `:8080`, kafka-ui `:8091`) – **chưa merge**.
- unbutu-platform #74 (draft): Deploy chỉ commit GitOps, bỏ SSH – merge **sau** cutover.
- Không có bản Deploy nào đang chờ duyệt (nếu có: Cancel – nó sẽ `compose up` lại mọi thứ).

## Các bước (cửa sổ bảo trì)
1. **Tắt tự sync** (root đang auto-sync + selfHeal sẽ trả app con về git):
   `kubectl -n argocd patch app root --type json -p '[{"op":"remove","path":"/spec/syncPolicy/automated"}]'`, rồi cùng lệnh cho
   `catalog-service`, `api-gateway`. Scale k8s về 0: `kubectl -n prod scale deploy catalog-service api-gateway --replicas 0`.
2. **Chặn traffic mới**: stop gateway + frontend + loadtest compose (`docker stop prod-api-gateway-1 prod-frontend-1 prod-loadtest-service-1`). Từ đây downtime.
3. **Xả việc dở**: chờ ~60 s; kiểm `outbox` chưa gửi = 0 ở `catalog_db`, `booking_db`, `payment_db` và lag 3 consumer group = 0.
   Rồi stop toàn bộ service còn lại: `docker stop prod-{booking,payment,inventory,notification,catalog,identity}-service-1 prod-kafka-ui-1`.
4. **Backup** (rollback dữ liệu): `pg_dumpall` compose → `/root/k8s-cutover/pg_dumpall.sql` (root 600) + `redis-cli SAVE`.
5. **Postgres**: mỗi DB trong `SERVICE_DATABASES`: `pg_dump -Fc` (compose) `| kubectl exec -i postgres-0 -- pg_restore --clean --if-exists --exit-on-error -d <db>_db`
   (giữ owner = user service, role đã có sẵn do script init). Kiểm: số dòng từng bảng 2 bên bằng nhau.
6. **Redis**: từ container compose `MIGRATE <ClusterIP redis k8s> 6379 "" 0 5000 COPY REPLACE KEYS …` (giữ TTL). Kiểm `DBSIZE` bằng nhau.
7. **Redpanda**: KHÔNG chuyển message (outbox đã xả, lag 0; trạng thái nằm ở Postgres/Redis). Topic do service tự tạo khi lên
   (`TopicBuilder`, 6 partition). Consumer group mới `earliest` trên topic rỗng → không xử lý lại gì.
8. **Stop hạ tầng compose**: `docker stop prod-postgres-1 prod-redis-1 prod-redpanda-1` (KHÔNG `down`, KHÔNG xoá volume – giữ 1 tuần để rollback).
9. **Merge pro-ticket-workload #20** → bật lại tự sync: `kubectl apply -f prod/k8s/root.yaml` (root trả `automated` cho app con) → Argo
   tạo pod 8 service + gateway `:8080` + kafka-ui `:8091`. Sync tay `infra` (kafka-ui đổi cổng).
10. **Kiểm**: mọi pod Ready; qua Funnel (`dig +short @1.1.1.1` + `curl --resolve`): `/`, `/api/catalog/ping`, `/api/catalog/events`;
    đăng nhập; kafka-ui `:9443`; SigNoz có trace/log từ pod. Gỡ bỏ downtime.
11. **Chặn compose bật lại**: merge unbutu-platform #74; trên server `sudo mv /opt/unbutu-platform/bin/deploy.sh{,.disabled-k8s}`.

## Rollback (trong 1 tuần, khi k8s hỏng không sửa nhanh được) – HẾT HIỆU LỰC
> 2026-11-29 (K8S-10): người dùng yêu cầu xoá compose cũ ngay → container/volume/`deploy.sh` đã xoá, không còn rollback về compose.
> Còn: snapshot `/root/k8s-cutover/pg_dumpall.sql` (root 600). Giữ phần dưới làm tài liệu học.
1. Tắt tự sync như bước 1; `kubectl -n prod scale deploy --all --replicas 0`; `kubectl -n infra scale deploy kafka-ui --replicas 0`
   (nhả cổng 8080/8091).
2. Server: `docker start prod-postgres-1 prod-redis-1 prod-redpanda-1` → chờ healthy → `docker start` các container `prod-*` còn lại → Funnel tự về compose `:8080`.
3. Dữ liệu ghi trên k8s sau cutover **không** tự về compose: nếu cần giữ, `pg_dump` từ k8s → restore ngược (như bước 5, đổi chiều).
4. `sudo mv /opt/unbutu-platform/bin/deploy.sh{.disabled-k8s,}`; revert #74 + pro-ticket-workload #20.

## Sau cutover
Xoá volume compose (`pgdata`, `redis-data`, `redpanda-data`) sau ≥ 1 tuần ổn định + có backup Postgres từ k8s (K8S-10).

## Kết quả lần chạy thật (2026-11-29)
- Downtime 14:13:58 → ~14:22 UTC (~9′). Postgres 7 DB khớp số dòng từng bảng (booking 17.643, payment 24.621…), owner giữ đúng;
  Redis 45/45 key (`DUMP` giống hệt); Redpanda k8s: topic do service tạo lại, group `Stable`.
- Gặp: booking lên trước payment → WARN `payment.result.v1=UNKNOWN_TOPIC_OR_PARTITION` ~1′ rồi tự hết (payment tạo topic). Vô hại.
- Sync `infra` lần đầu có kafka-ui làm restart Postgres/Redis/Redpanda (nhãn `helm.sh/chart` ở pod template) → sửa trước khi
  chuyển dữ liệu (#73).
- RAM sau cutover: available ~7,9 GiB lúc vừa stop compose (trước: ~4,2 GiB).
