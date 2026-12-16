#!/usr/bin/env bash
# 前提条件を確認する。何も変更しない（.env も作らない）。
# 使い方: scripts/setup-check.sh
#   終了コード: 0=スモークテストに必要なものがそろっている、1=足りないものがある
# 試行（claude -p）にだけ必要なものは「試行用」として表示し、無くても失敗にしない。
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ng=0
ok()   { printf '  [OK]   %s\n' "$*"; }
bad()  { printf '  [NG]   %s\n' "$*"; ng=1; }
warn() { printf '  [注意] %s\n' "$*"; }

echo "== 必須（スモークテスト）"
if command -v docker >/dev/null 2>&1; then
  if docker info >/dev/null 2>&1; then
    ok "Docker $(docker version --format '{{.Server.Version}}' 2>/dev/null)（エンジン: $(docker version --format '{{.Server.Arch}}' 2>/dev/null)）"
    mem=$(docker info --format '{{.MemTotal}}' 2>/dev/null || echo 0)
    mem_gb=$((mem / 1024 / 1024 / 1024))
    if (( mem_gb < 4 )); then bad "Docker のメモリが ${mem_gb}GB。4GB 以上を割り当てる（コンテナの上限の合計は約 3.3GB）"
    else ok "Docker のメモリ: 約 ${mem_gb}GB"; fi
  else
    bad "Docker エンジンに接続できない（Docker Desktop を起動する）"
  fi
  if docker compose version >/dev/null 2>&1; then ok "$(docker compose version)"; else bad "docker compose（Compose v2）が無い"; fi
else
  bad "docker が無い"
fi

if command -v java >/dev/null 2>&1; then
  jv=$(java -version 2>&1 | head -1)
  major=$(sed -E 's/.*version "([0-9]+).*/\1/' <<<"$jv")
  if [[ "$major" =~ ^[0-9]+$ ]] && (( major >= 21 )); then ok "Java: $jv"; else bad "Java 21 以上が必要: $jv"; fi
else
  bad "java が無い（Java 21）"
fi
if command -v mvn >/dev/null 2>&1; then
  mv=$(mvn -v 2>/dev/null | head -1)
  if [[ "$mv" =~ Maven\ 3\.(9|[1-9][0-9]) ]]; then ok "$mv"; else bad "Maven 3.9 以上が必要: $mv"; fi
else
  bad "mvn が無い（Maven 3.9）"
fi
if command -v python3 >/dev/null 2>&1; then
  if python3 -c 'import sys; sys.exit(0 if sys.version_info >= (3, 9) else 1)'; then ok "$(python3 --version)"
  else bad "Python 3.9 以上が必要: $(python3 --version)"; fi
else
  bad "python3 が無い"
fi
for c in curl lsof; do
  if command -v "$c" >/dev/null 2>&1; then ok "$c"; else bad "$c が無い（scripts/run-acceptance.sh が使う）"; fi
done

echo "== ライセンスと設定"
lic="$ROOT/config/cluster-license.local.properties"
if [[ ! -f "$lic" ]]; then
  bad "config/cluster-license.local.properties が無い（README の「ライセンスキーを置く」を参照）"
elif grep -q '<PASTE_' "$lic"; then
  bad "config/cluster-license.local.properties にライセンスキーが貼り付けられていない"
else
  n=$(grep -cE '^scalar\.db\.cluster\.node\.licensing\.(license_key|license_check_cert_pem)=.+' "$lic")
  if [[ "$n" -eq 2 ]]; then ok "ライセンスファイル（2項目あり。値は表示しない）"
  else bad "ライセンスファイルに license_key と license_check_cert_pem の2行がそろっていない"; fi
fi
if [[ -f "$ROOT/.env" ]]; then ok ".env あり"; else warn ".env が無い（初回の scripts/up.sh が .env.example から作る）"; fi

echo "== ポート（127.0.0.1）"
for p in 13306 15432 16053 16432 18080; do
  if lsof -nP -iTCP:"$p" -sTCP:LISTEN >/dev/null 2>&1; then
    if docker compose -p sdb-bench ps --format '{{.Ports}}' 2>/dev/null | grep -q ":$p->"; then
      warn "$p はこのプロジェクトの基盤が使用中（起動済み）"
    else
      bad "$p が他のプロセスに使われている（lsof -nP -iTCP:$p -sTCP:LISTEN で確認）"
    fi
  else
    ok "$p 空き"
  fi
done

echo "== ディスク"
avail_kb=$(df -Pk "$ROOT" | awk 'NR==2 {print $4}')
avail_gb=$((avail_kb / 1024 / 1024))
if (( avail_gb < 15 )); then warn "空きが ${avail_gb}GB。15GB 以上を推奨（イメージ約 2.5GB、雛形のビルド成果物、Docker のディスク領域）"
else ok "空き ${avail_gb}GB"; fi

echo "== CPU アーキテクチャ"
arch=$(uname -m)
if [[ "$arch" == "arm64" || "$arch" == "aarch64" ]]; then
  warn "$arch: ScalarDB Cluster のイメージは linux/amd64 のみ。エミュレーションで動くため起動に数分かかる（Docker Desktop の Rosetta 設定を推奨）"
else
  ok "$arch"
fi

echo "== 試行用（無くてもスモークテストは動く）"
if command -v claude >/dev/null 2>&1; then ok "claude: $(claude --version 2>/dev/null)"; else warn "claude（Claude Code CLI）が無い。試行（scripts/run-trial.py）に必要"; fi
if command -v uv >/dev/null 2>&1; then ok "uv: $(uv --version)"; else warn "uv が無い。図の作り直し（scripts/plot_pilot.py）に使う"; fi
if [[ "${CLAUDE_CODE_USE_BEDROCK:-}" == "1" ]]; then ok "CLAUDE_CODE_USE_BEDROCK=1（Bedrock 経由。AWS_REGION=${AWS_REGION:-未設定}）"
elif [[ -n "${ANTHROPIC_API_KEY:-}" ]]; then ok "ANTHROPIC_API_KEY が設定されている（Anthropic API 経由）"
else warn "このシェルに CLAUDE_CODE_USE_BEDROCK も ANTHROPIC_API_KEY も無い（claude login 済み、または ~/.claude/settings.json の env で設定しているなら問題ない）"; fi

echo
if [[ $ng -eq 0 ]]; then echo "結果: OK（scripts/smoke-test.sh を実行できます）"; else echo "結果: NG の項目を直してください"; fi
exit $ng
