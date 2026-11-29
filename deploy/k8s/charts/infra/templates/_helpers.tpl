{{- define "infra.labels" -}}
app.kubernetes.io/part-of: unbutu-platform
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Service ExternalName trong namespace client: <name> → <name>.<ns hạ tầng>.svc.cluster.local */}}
{{- define "infra.clientAlias" -}}
---
apiVersion: v1
kind: Service
metadata:
  name: {{ .name }}
  namespace: {{ .root.Values.clientNamespace }}
  labels: {{- include "infra.labels" .root | nindent 4 }}
spec:
  type: ExternalName
  externalName: {{ .name }}.{{ .root.Release.Namespace }}.svc.cluster.local
{{- end -}}

{{/* Nhãn pod template: KHÔNG có helm.sh/chart – đổi version chart không được restart Postgres/Redis/Redpanda. */}}
{{- define "infra.podLabels" -}}
app.kubernetes.io/part-of: unbutu-platform
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end -}}
