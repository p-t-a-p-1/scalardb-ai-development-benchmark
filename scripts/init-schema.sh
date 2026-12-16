#!/usr/bin/env bash
# スキーマを適用する（冪等）。
# 1) ScalarDB Cluster Schema Loader で Coordinator テーブルと業務テーブルを作成
# 2) PG互換インターフェースのメタデータテーブルを作成（CREATE FRONTEND METADATA TABLES）
source "$(dirname "$0")/lib/common.sh"

log "Schema Loader でスキーマを適用（schema/schema.json）"
docker run --rm --platform linux/amd64 --network "$COMPOSE_NETWORK" \
  -v "$BENCH_ROOT/config/client/schema-loader.properties:/scalardb.properties:ro" \
  -v "$BENCH_ROOT/schema/schema.json:/schema.json:ro" \
  "$SCHEMA_LOADER_IMAGE" --config /scalardb.properties --schema-file /schema.json --coordinator \
  2>&1 | grep -vE '^\s*$' | tail -n 20 || true

log "PG互換インターフェースのメタデータテーブルを作成"
echo "CREATE FRONTEND METADATA TABLES;" | bench_psql order_db -v ON_ERROR_STOP=1
