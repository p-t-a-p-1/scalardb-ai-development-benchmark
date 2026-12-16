#!/usr/bin/env bash
# 共通設定。各スクリプトから source する。
set -euo pipefail

BENCH_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
export BENCH_ROOT

if [[ ! -f "$BENCH_ROOT/.env" ]]; then
  cp "$BENCH_ROOT/.env.example" "$BENCH_ROOT/.env"
  echo "[info] .env が無いため .env.example から作成しました" >&2
fi
set -a
# shellcheck disable=SC1091
source "$BENCH_ROOT/.env"
set +a

SCALARDB_VERSION="3.20.2"
CLUSTER_IMAGE="ghcr.io/scalar-labs/scalardb-cluster-node-byol-premium:${SCALARDB_VERSION}"
SCHEMA_LOADER_IMAGE="ghcr.io/scalar-labs/scalardb-cluster-schema-loader:${SCALARDB_VERSION}"
PSQL_IMAGE="postgres:17-alpine"
COMPOSE_PROJECT="sdb-bench"
COMPOSE_NETWORK="${COMPOSE_PROJECT}_default"
export SCALARDB_VERSION CLUSTER_IMAGE SCHEMA_LOADER_IMAGE PSQL_IMAGE COMPOSE_PROJECT COMPOSE_NETWORK

LICENSE_FILE="$BENCH_ROOT/config/cluster-license.local.properties"
GENERATED_DIR="$BENCH_ROOT/config/.generated"

compose() {
  docker compose --project-directory "$BENCH_ROOT" -f "$BENCH_ROOT/docker-compose.yml" -p "$COMPOSE_PROJECT" "$@"
}

log() { printf '[%s] %s\n' "$(date '+%H:%M:%S')" "$*" >&2; }

# PG互換インターフェースに psql で接続する（コンテナ版 psql を使う）
bench_psql() {
  local db="$1"; shift
  docker run --rm -i --network "$COMPOSE_NETWORK" "$PSQL_IMAGE" \
    psql "host=scalardb-cluster port=5432 dbname=${db} user=bench sslmode=disable" "$@"
}

# evaluation モジュールの Java ツールを実行する（exec プラグインを使わず java -cp で起動）
bench_tool() {
  local main="$1"; shift
  local eval_dir="$BENCH_ROOT/evaluation"
  local cp_file="$eval_dir/target/classpath.txt"
  if [[ ! -f "$cp_file" || ! -d "$eval_dir/target/classes/bench/tools" || "$eval_dir/pom.xml" -nt "$cp_file" ]] \
     || [[ -n "$(find "$eval_dir/src/main" -newer "$cp_file" -type f 2>/dev/null | head -1)" ]]; then
    (cd "$eval_dir" && mvn -q -B compile dependency:build-classpath -Dmdep.outputFile=target/classpath.txt >&2)
  fi
  java -cp "$eval_dir/target/classes:$(cat "$cp_file")" "$main" "$@"
}
