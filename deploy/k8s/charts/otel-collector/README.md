# Chart `otel-collector`

Cầu nối telemetry k3s → SigNoz compose (K8S-5, ADR-0010). Trace/metrics OTLP của pod + log pod (`/var/log/pods`) +
kubeletstats → `otlphttp` → `127.0.0.1:14318` (SigNoz ingester publish **loopback**, `deploy/compose.observability.yml`).
SigNoz ingester vẫn làm phần nặng (spanmetrics, bỏ span `/actuator`, flatten log) – collector này chỉ gom + gắn nhãn k8s.

- `hostNetwork`: để tới loopback của máy. Cổng nhận (4317/4318, health 13133) chỉ nghe trên IP node (`status.hostIP` = IP
  tailnet); không mở 8888. Service `otel-collector` (ns `infra`) + ExternalName ở ns `prod`.
- Chạy uid 0 chỉ để đọc log pod (root 0640) – không capability, root fs chỉ đọc, hostPath chỉ đọc.
- Log pod: `service.name` = nhãn `app.kubernetes.io/name` của pod (k8sattributes), parse JSON ECS như ingester.
