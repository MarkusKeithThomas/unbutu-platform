# Chart `spring-service`

Chart chung cho mọi service Spring Boot (K8S-2, ADR-0010). Mỗi service = 1 release cùng tên → Deployment + Service
`<svc>` (DNS `http://<svc>:8080`, giống compose). Giá trị prod: `pro-ticket-workload/prod/k8s/values/<svc>.yaml`;
Argo CD ghép chart (repo này) + values (repo private) bằng multi-source Application.

- Image **bắt buộc theo digest** (`image.digest: sha256:…`) – chart `fail` nếu thiếu/sai.
- Env: nạp thẳng `pro-ticket-workload/prod/services/<svc>/env.yaml` làm values – `env:` thành biến thường, `secrets:` thành
  `ExternalSecret` (ESO lấy value từ Secrets Manager → Secret `<svc>-env` → `envFrom`). Không cần SSM env-map trên k8s.
- An toàn: non-root (uid 10001), root fs chỉ đọc (`/tmp` emptyDir), drop ALL capabilities, không mount token ServiceAccount.
- Quan sát: `otel.tracesSampleRatio: "0.05"` = ghi trace 5% request; `logLevels: {<tên lớp>: WARN}` = đổi mức log. Mặc định trống = ghi hết.
- Probe Actuator: startup (≤ 300 s), liveness, readiness; preStop 5 s + graceful shutdown.

Thử render: `helm template catalog-service deploy/k8s/charts/spring-service -f <values>.yaml`.
