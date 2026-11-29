# ADR-0010: Chuyển prod sang k3s 1 node + Argo CD (GitOps)

- Trạng thái: **Đề xuất** · 2026-11-29 – khi K8S-9 (cutover) xong → Chấp nhận, ADR-0001 → "Bị thay thế bởi ADR-0010".
- Task: `docs/tasks/kubernetes.md`.

## Bối cảnh
ADR-0001 chọn Docker Compose để tránh tốn công vận hành Kubernetes. Giờ mục tiêu đổi: **học Kubernetes + GitOps** trên hệ thống
đang chạy thật (dev/DevOps ở công ty dùng Kubernetes). Máy `unbutu`: 4 luồng CPU (giới hạn chính), 11 GiB RAM (~6,7 GiB trống),
dùng chung với SigNoz (compose) và `sds`. Quy ước của ADR-0001 (1 service = 1 container, gọi bằng tên, healthcheck, cấu hình qua env)
đã giữ để viết manifest mà không sửa code.

## Quyết định
- **k3s 1 node** (Kubernetes được CNCF chứng nhận, 1 binary, nhẹ): tắt Traefik + servicelb; API server chỉ trên IP tailnet.
  Không dùng kubeadm (tốn công dựng, không phải mục tiêu), không dùng EKS cho prod (≈ 70 USD/tháng control plane).
- **Helm chart chung** cho service Spring, values theo service; image luôn theo **digest**.
- **Argo CD** pull từ repo GitOps (vị trí: chờ chốt – đề xuất `pro-ticket-workload/prod/k8s/`).
- **CD**: giữ build một lần ở `release.yml` + Approve ở environment `production`; sau Approve, workflow commit digest vào repo GitOps
  thay vì SSH vào server (ADR-0005 bị thay khi K8S-10 xong). Rollback = revert commit / Argo rollback.
- **Secret**: External Secrets Operator đọc cùng nguồn ADR-0004 (SSM env-map + Secrets Manager) – value vẫn không vào git.
- **Đường vào**: `api-gateway` `hostPort` trên `127.0.0.1:8080`, Funnel giữ nguyên. Không cổng nào trên `0.0.0.0`.
- **Observability**: SigNoz vẫn ở compose; OTel Collector trong cluster forward sang.
- **Local** vẫn Docker Compose (`compose.local.yml`). Sân tập nhiều node: k3d trên Mac (không phải prod).

## Hệ quả
- (+) Học đúng công cụ dùng ở công ty (kubectl, Helm, Argo CD, ESO, StatefulSet); CD kiểu pull – runner không cần đường vào server.
- (+) Tự phục hồi pod, rolling update, rollback theo git.
- (−) Thêm ~1,2 GB RAM + ~5–10% CPU → số load test thấp hơn một chút; vẫn 1 node (máy chết = sập hết, như cũ).
- (−) Stateful trên `local-path` (dữ liệu ở ổ máy) → cần CronJob backup Postgres ra ngoài máy.
- (−) Không có staging → cutover chỉ có 1 lần thật, cần checklist rollback (giữ compose `stop` 1 tuần).
- Phần vận hành cluster nhiều node (drain, PDB, NetworkPolicy, RBAC) học trên k3d – `K8S-LAB-*`.
