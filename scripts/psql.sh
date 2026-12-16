#!/usr/bin/env bash
# PG互換インターフェースへ psql（コンテナ版）で接続する。
# 使い方: scripts/psql.sh [namespace] [psql options...]   例: scripts/psql.sh inventory_db -c '\dt'
source "$(dirname "$0")/lib/common.sh"
db="${1:-order_db}"; shift || true
if [[ -t 0 ]]; then
  docker run --rm -it --network "$COMPOSE_NETWORK" "$PSQL_IMAGE" \
    psql "host=scalardb-cluster port=5432 dbname=${db} user=bench sslmode=disable" "$@"
else
  bench_psql "$db" "$@"
fi
