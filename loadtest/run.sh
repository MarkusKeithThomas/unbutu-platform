#!/usr/bin/env bash
# Chạy load test k6 theo bậc + web dashboard trực tiếp (gọi qua `make loadtest …`, xem docs/runbooks/loadtest.md).
#
# k6 luôn chạy trên MÁY NÀY (Docker), không chạy trên server → không tranh CPU với hệ thống bị đo (CAP-3).
#   TARGET=prod  (mặc định) gọi https://unbutu.tail3c11f4.ts.net qua TAILNET (thẳng tới server, không qua relay Funnel).
#                Đường đi: Mac → tailscaled trên server (giải mã TLS) → api-gateway. Máy này phải bật Tailscale.
#   TARGET=local gọi stack local http://host.docker.internal:8080 (make up).
# Dashboard: http://localhost:5665, chỉ mở trên 127.0.0.1 trong lúc chạy.
#
# Ctrl+C = dừng test (k6 vẫn in bảng kết quả + lưu báo cáo). Mỗi lúc chỉ 1 lượt (container tên cố định k6-loadtest).
# Kết quả: loadtest/reports/<scenario>-<thời gian>.{html,json} (báo cáo HTML của dashboard + bảng bậc dạng JSON).
set -euo pipefail

readonly K6_IMAGE=grafana/k6:1.8.2
readonly PORT=5665
readonly PROD_HOST=unbutu.tail3c11f4.ts.net
cd "$(dirname "$0")/.."

SCENARIO=${SCENARIO:-browse}
TARGET=${TARGET:-prod}
NAME="$SCENARIO-$(date +%Y%m%d-%H%M%S)"

die() { echo "LỖI: $*" >&2; exit 1; }

# Kiểm tra đầu vào.
[[ $SCENARIO =~ ^[a-z0-9-]+$ && -f loadtest/k6/$SCENARIO.js ]] || die "không có kịch bản loadtest/k6/$SCENARIO.js"
[[ -z ${STEPS:-} || $STEPS =~ ^[0-9]+(,[0-9]+)*$ ]] || die "STEPS dạng 50,100,200"
[[ -z ${STEP_TIME:-} || $STEP_TIME =~ ^[0-9]+[sm]$ ]] || die "STEP_TIME dạng 30s hoặc 2m"
[[ -z ${P95_MS:-} || $P95_MS =~ ^[0-9]+$ ]] || die "P95_MS là số nguyên (ms)"
[[ -z ${MAX_ERR_PCT:-} || $MAX_ERR_PCT =~ ^[0-9]+(\.[0-9]+)?$ ]] || die "MAX_ERR_PCT là số"
[[ -z ${STOP_ON_FAIL:-} || $STOP_ON_FAIL =~ ^(true|false)$ ]] || die "STOP_ON_FAIL là true/false"
[[ -z ${MAX_RPS:-} || $MAX_RPS =~ ^[0-9]+$ ]] || die "MAX_RPS là số nguyên"

envs=(-e "SCENARIO=$SCENARIO" -e "OUT_NAME=$NAME"
      -e K6_WEB_DASHBOARD=true -e K6_WEB_DASHBOARD_HOST=0.0.0.0 -e "K6_WEB_DASHBOARD_PORT=$PORT"
      -e K6_WEB_DASHBOARD_PERIOD=2s -e "K6_WEB_DASHBOARD_EXPORT=/out/$NAME.html")
for v in STEPS STEP_TIME P95_MS MAX_ERR_PCT STOP_ON_FAIL MAX_RPS; do
    [[ -n ${!v:-} ]] && envs+=(-e "$v=${!v}")
done

mkdir -p loadtest/reports
echo ">> Kịch bản $SCENARIO · STEPS=${STEPS:-50,100,200} · STEP_TIME=${STEP_TIME:-30s} · TARGET=$TARGET"
echo ">> Dashboard trực tiếp: http://localhost:$PORT  (mở khi thấy dòng 'web dashboard'; Ctrl+C để dừng test)"

net=()
case $TARGET in
local) base=http://host.docker.internal:8080 ;;
prod)
    base=https://$PROD_HOST
    # Phải ra IP tailnet (100.64.0.0/10). Ra IP công khai = đang đi qua Funnel (relay, có giới hạn băng thông) → số đo sai.
    ip=$(dscacheutil -q host -a name "$PROD_HOST" | awk '/^ip_address/{print $2; exit}')
    [[ $ip =~ ^100\.(6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\. ]] || die "$PROD_HOST ra '${ip:-không có IP}', không phải IP tailnet – bật Tailscale trên máy này"
    net=(--add-host "$PROD_HOST:$ip")
    ;;
*) die "TARGET là prod hoặc local" ;;
esac
docker info >/dev/null 2>&1 || die "Docker chưa chạy (open -a Docker)"

tty=()
[[ -t 0 && -t 1 ]] && tty=(-it)     # không có terminal (chạy nền, script) → bỏ -it
# ${a[@]+...}: bash 3.2 của macOS báo lỗi với mảng rỗng khi set -u.
docker run --rm ${tty[@]+"${tty[@]}"} --name k6-loadtest -p "127.0.0.1:$PORT:$PORT" ${net[@]+"${net[@]}"} \
    -v "$PWD/loadtest/k6:/scripts:ro" -v "$PWD/loadtest/reports:/out" --user "$(id -u):$(id -g)" \
    "${envs[@]}" -e "BASE_URL=$base" "$K6_IMAGE" run "/scripts/$SCENARIO.js" || true

ls loadtest/reports/"$NAME".* 2>/dev/null | sed 's/^/>> Báo cáo: /' || true
