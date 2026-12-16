#!/usr/bin/env bash
# results/trial-plan.csv の未実施の試行を順に実行する。
# 使い方: scripts/run-trials.sh <model-id> [run-trial.py の追加オプション...]
#   例: scripts/run-trials.sh global.anthropic.claude-haiku-5-5 --time-budget-min 90
# 試行の合間に基盤を再起動はしない（データは各テスト実行前に reset される）。
source "$(dirname "$0")/lib/common.sh"
model="${1:?usage: run-trials.sh <model-id> [options]}"; shift
while true; do
  out="$(python3 "$BENCH_ROOT/scripts/run-trial.py" --plan-next --model "$model" "$@")" || exit $?
  echo "$out"
  grep -q "すべて実施済み" <<<"$out" && break
done
