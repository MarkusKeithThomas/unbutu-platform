# Chart `infra`

Postgres 17, Redis 7.4, Redpanda 25.2 cho prod trên k3s (K8S-4, ADR-0010) – cùng cấu hình compose cũ (trước K8S-9).
StatefulSet + PVC `local-path` (dữ liệu trên ổ máy `unbutu`), namespace `infra`. Service ExternalName `postgres`/`redis`/
`redpanda` trong namespace `prod` → service giữ nguyên URL như compose.

- `env:`/`secrets:` gốc = của Postgres: Argo nạp `pro-ticket-workload/prod/services/postgres/env.yaml` → ExternalSecret `postgres-env`.
- Script tạo DB: `files/01-create-service-databases.sh` = bản sao `deploy/postgres/init/` (CI kiểm giống nhau). Chỉ chạy khi volume trống
  → thêm service có DB sau này: tạo tay (`CREATE USER … ; CREATE DATABASE …`) như compose.
- Chạy non-root (uid image), drop ALL capabilities. Không publish cổng nào.
