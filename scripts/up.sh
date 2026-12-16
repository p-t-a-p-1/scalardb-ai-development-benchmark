#!/usr/bin/env bash
# 共通基盤（PostgreSQL / MySQL / ScalarDB Cluster）を起動し、スキーマを適用する。
source "$(dirname "$0")/lib/common.sh"

if [[ ! -f "$LICENSE_FILE" ]]; then
  echo "[error] $LICENSE_FILE がありません。config/cluster-license.local.properties.example を参照してください。" >&2
  exit 1
fi
if grep -q '<PASTE_' "$LICENSE_FILE"; then
  echo "[error] $LICENSE_FILE にライセンスキーが貼り付けられていません。" >&2
  exit 1
fi

mkdir -p "$GENERATED_DIR"
chmod 700 "$GENERATED_DIR"
{
  sed -e "s|@BENCH_PG_PASSWORD@|${BENCH_PG_PASSWORD}|g" \
      -e "s|@BENCH_MYSQL_PASSWORD@|${BENCH_MYSQL_PASSWORD}|g" \
      "$BENCH_ROOT/config/scalardb-cluster-node.properties"
  echo
  echo "# --- license (from config/cluster-license.local.properties) ---"
  grep -E '^scalar\.db\.cluster\.node\.licensing\.' "$LICENSE_FILE"
} > "$GENERATED_DIR/scalardb-cluster-node.properties"
chmod 644 "$GENERATED_DIR/scalardb-cluster-node.properties"   # コンテナ内ユーザー(uid 201)が読めるようにする

log "docker compose up (project: $COMPOSE_PROJECT)"
compose up -d

log "ScalarDB Cluster の healthy を待機（amd64 エミュレーションのため数分かかることがある）"
for i in $(seq 1 90); do
  status="$(docker inspect -f '{{.State.Health.Status}}' "$(compose ps -q scalardb-cluster)" 2>/dev/null || echo unknown)"
  if [[ "$status" == "healthy" ]]; then log "scalardb-cluster: healthy"; break; fi
  if [[ "$status" == "unhealthy" ]]; then compose logs --tail 80 scalardb-cluster >&2; echo "[error] scalardb-cluster unhealthy" >&2; exit 1; fi
  sleep 5
done
[[ "$status" == "healthy" ]] || { compose logs --tail 80 scalardb-cluster >&2; echo "[error] timeout" >&2; exit 1; }

if [[ "${SKIP_SCHEMA:-0}" != "1" ]]; then
  "$BENCH_ROOT/scripts/init-schema.sh"
fi
log "起動完了: gRPC=localhost:16053, PG互換=localhost:16432, PostgreSQL=localhost:15432, MySQL=localhost:13306"
