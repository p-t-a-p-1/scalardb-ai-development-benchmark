#!/usr/bin/env bash
# DBの内容を Transaction API で直接読み、整合性を検証する（アプリのAPIを経由しない）。
# 使い方: scripts/verify-integrity.sh [出力JSONパス]
source "$(dirname "$0")/lib/common.sh"
out="${1:-$BENCH_ROOT/results/last-integrity.json}"
bench_tool bench.tools.IntegrityVerifier "$BENCH_ROOT/datasets/seed.json" "$BENCH_ROOT/config/client/bench-tools.properties" "$out"
