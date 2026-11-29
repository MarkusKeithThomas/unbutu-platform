# Chart `spring-service`

Chart chung cho mọi service Spring Boot (K8S-2, ADR-0010). Mỗi service = 1 release cùng tên → Deployment + Service
`<svc>` (DNS `http://<svc>:8080`, giống compose). Giá trị prod: `pro-ticket-workload/prod/k8s/values/<svc>.yaml`;
Argo CD ghép chart (repo này) + values (repo private) bằng multi-source Application.

- Image **bắt buộc theo digest** (`image.digest: sha256:…`) – chart `fail` nếu thiếu/sai.
- Env: Secret `<svc>-env` (External Secrets sinh từ SSM env-map + Secrets Manager, K8S-3) + biến OTel/log của chart + `env:` thêm.
- An toàn: non-root (uid 10001), root fs chỉ đọc (`/tmp` emptyDir), drop ALL capabilities, không mount token ServiceAccount.
- Probe Actuator: startup (≤ 300 s), liveness, readiness; preStop 5 s + graceful shutdown.

Thử render: `helm template catalog-service deploy/k8s/charts/spring-service -f <values>.yaml`.
