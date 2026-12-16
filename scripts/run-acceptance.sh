#!/usr/bin/env bash
# 実装をビルド・起動し、共通受け入れテストと整合性検証を実行する。
# 使い方: scripts/run-acceptance.sh <実装ディレクトリ> [出力ディレクトリ]
# 手順: ビルド -> 初期データ投入 -> アプリ起動 -> 受け入れテスト -> 整合性検証 -> アプリ停止 -> 集計
# 終了コード: 0=全テスト合格かつ整合性合格、1=不合格あり、3=ビルド失敗、4=アプリ起動失敗
source "$(dirname "$0")/lib/common.sh"

impl_dir="$(cd "${1:?usage: run-acceptance.sh <impl-dir> [out-dir]}" && pwd)"
out_dir="${2:-$impl_dir/.bench/acceptance-runs/$(date +%Y%m%d-%H%M%S)}"
mkdir -p "$out_dir"
out_dir="$(cd "$out_dir" && pwd)"
port="${BENCH_APP_PORT:-18080}"
base_url="http://localhost:${port}"
startup_timeout="${BENCH_APP_STARTUP_TIMEOUT:-180}"

summarize() {
  python3 "$BENCH_ROOT/scripts/lib/summarize_surefire.py" "$out_dir/surefire-reports" "$out_dir/summary.json" \
    "$out_dir/integrity.json" "$1" "$2"
}
mkdir -p "$out_dir/surefire-reports"

# 1) ビルド
log "build: $impl_dir"
if ! (cd "$impl_dir" && mvn -B -q -DskipTests package) >"$out_dir/build.log" 2>&1; then
  log "ビルド失敗（$out_dir/build.log）"
  tail -n 30 "$out_dir/build.log" >&2 || true
  summarize failed not_started; exit 3
fi
jar="$impl_dir/target/app.jar"
[[ -f "$jar" ]] || { log "target/app.jar がありません"; summarize failed not_started; exit 3; }

# 2) 初期データ投入
"$BENCH_ROOT/scripts/reset-data.sh" >"$out_dir/reset.log" 2>&1 || { cat "$out_dir/reset.log" >&2; log "初期データ投入に失敗（基盤の問題）"; exit 5; }

# 3) アプリ起動（ポートを使っている古いプロセスがあれば止める）
old_pid="$(lsof -ti tcp:"$port" -sTCP:LISTEN 2>/dev/null || true)"
if [[ -n "$old_pid" ]]; then log "ポート $port の既存プロセス $old_pid を停止"; kill $old_pid 2>/dev/null || true; sleep 2; fi
log "start app on :$port"
SERVER_PORT="$port" BENCH_FAULT_INJECTION_ENABLED=true \
  java -jar "$jar" >"$out_dir/app.log" 2>&1 &
app_pid=$!
cleanup() { kill "$app_pid" 2>/dev/null || true; wait "$app_pid" 2>/dev/null || true; }
trap cleanup EXIT

app_status="started"
for i in $(seq 1 "$startup_timeout"); do
  if ! kill -0 "$app_pid" 2>/dev/null; then app_status="crashed"; break; fi
  # 空の雛形でも起動判定できるよう、HTTP 応答があれば（ステータス不問）起動済みとみなす
  code="$(curl -s -o /dev/null -w '%{http_code}' "$base_url/health" || true)"
  if [[ "$code" != "000" ]]; then break; fi
  sleep 1
done
if [[ "$app_status" == "crashed" ]] || [[ "$(curl -s -o /dev/null -w '%{http_code}' "$base_url/health" || true)" == "000" ]]; then
  [[ "$app_status" == "crashed" ]] || app_status="timeout"
  log "アプリが起動しない（$app_status, $out_dir/app.log）"
  tail -n 30 "$out_dir/app.log" >&2 || true
  summarize ok "$app_status"; exit 4
fi

# 4) 受け入れテスト
log "acceptance tests against $base_url"
rm -rf "$BENCH_ROOT/evaluation/target/surefire-reports"
(cd "$BENCH_ROOT/evaluation" && mvn -B test -Dbench.baseUrl="$base_url" -Dmaven.test.failure.ignore=true) \
  >"$out_dir/test.log" 2>&1 || true
cp "$BENCH_ROOT"/evaluation/target/surefire-reports/TEST-*.xml "$out_dir/surefire-reports/" 2>/dev/null || true
grep -E 'Tests run:|FAIL|ERROR\]' "$out_dir/test.log" | tail -n 40 >&2 || true

# 5) 整合性検証（DBを直接読む）
"$BENCH_ROOT/scripts/verify-integrity.sh" "$out_dir/integrity.json" >"$out_dir/integrity.log" 2>&1 || true

# 6) 停止と集計
cleanup; trap - EXIT
summarize ok "$app_status"
python3 - "$out_dir/summary.json" <<'PY'
import json,sys
s=json.load(open(sys.argv[1]))
iv=s.get("integrity_verifier") or {}
ok = s["test_count"]>0 and s["passed"]==s["test_count"] and iv.get("integrity_pass") is True
sys.exit(0 if ok else 1)
PY
