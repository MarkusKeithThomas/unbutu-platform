{{- define "svc.name" -}}
{{- default .Release.Name .Values.nameOverride | trunc 63 | trimSuffix "-" -}}
{{- end -}}

{{- define "svc.selectorLabels" -}}
app.kubernetes.io/name: {{ include "svc.name" . }}
app.kubernetes.io/part-of: unbutu-platform
{{- end -}}

{{- define "svc.labels" -}}
{{ include "svc.selectorLabels" . }}
app.kubernetes.io/version: {{ .Values.appVersion | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Nhãn của pod template: KHÔNG có helm.sh/chart – đổi version chart không được làm restart pod. */}}
{{- define "svc.podLabels" -}}
{{ include "svc.selectorLabels" . }}
app.kubernetes.io/version: {{ .Values.appVersion | quote }}
{{- end -}}
