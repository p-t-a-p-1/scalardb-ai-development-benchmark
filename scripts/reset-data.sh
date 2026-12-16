#!/usr/bin/env bash
# 業務テーブルを空にし、datasets/seed.json を投入する（Transaction API 経由、全方式共通）。
source "$(dirname "$0")/lib/common.sh"
log "データをリセットして初期データを投入"
bench_tool bench.tools.SeedLoader "$BENCH_ROOT/datasets/seed.json" "$BENCH_ROOT/config/client/bench-tools.properties"
