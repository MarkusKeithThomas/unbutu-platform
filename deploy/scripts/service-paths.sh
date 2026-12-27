#!/usr/bin/env bash
# In các đường dẫn quyết định nội dung image của 1 service: code của nó + mọi libs nó dùng (kể cả gián tiếp) + phần build chung.
# Job Deploy so các đường dẫn này giữa bản đang chạy và commit mới: không đổi thì không deploy lại (CAP-11a – khởi động lại
# là mất phần JIT đã nóng). Thử: deploy/scripts/service-paths.sh booking-service
set -euo pipefail
cd "$(dirname "$0")/../.."
svc=${1:?thiếu tên service}
[[ -f services/$svc/build.gradle.kts ]] || { echo "không có services/$svc" >&2; exit 2; }

todo="services/$svc"
seen=" "
while [[ -n $todo ]]; do
  next=""
  for module in $todo; do
    [[ $seen == *" $module "* ]] && continue
    seen+="$module "
    next+=" $(sed -nE 's/.*project\(":libs:([a-z0-9-]+)"\).*/libs\/\1/p' "$module/build.gradle.kts" | tr '\n' ' ')"
  done
  todo=$(echo $next)
done

for module in $seen; do echo "$module"; done
printf '%s\n' buildSrc gradle settings.gradle.kts lombok.config deploy/docker/service.Dockerfile
if [[ $svc == loadtest-service ]]; then echo loadtest/k6; fi   # kịch bản k6 đóng vào jar
printf '%s\n' ':(exclude)services/*/src/test' ':(exclude)libs/*/src/test'
