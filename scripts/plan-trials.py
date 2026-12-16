#!/usr/bin/env python3
"""試行の実行順を作る（ブロック乱択化）。

各ブロックに A/B/C を1回ずつ含め、ブロック内の順序を乱択する。順序と乱数シードを記録する。
使い方: scripts/plan-trials.py --reps 5 --seed 20261215
出力: results/trial-plan.csv（既にあれば --force が無い限り上書きしない）
"""
import argparse
import csv
import random
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PLAN = ROOT / "results" / "trial-plan.csv"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--reps", type=int, default=5, help="方式ごとの試行回数（3〜5以上）")
    ap.add_argument("--seed", type=int, required=True)
    ap.add_argument("--force", action="store_true")
    a = ap.parse_args()
    if PLAN.exists() and not a.force:
        sys.exit(f"{PLAN} が既にあります（上書きは --force）")
    rng = random.Random(a.seed)
    rows, idx = [], 1
    for block in range(1, a.reps + 1):
        order = ["a", "b", "c"]
        rng.shuffle(order)
        for iface in order:
            rows.append({"order_index": idx, "block": block, "interface": iface,
                         "trial_id": f"t{idx:02d}-{iface}", "seed": a.seed})
            idx += 1
    with PLAN.open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=["order_index", "block", "interface", "trial_id", "seed"])
        w.writeheader()
        w.writerows(rows)
    for r in rows:
        print(r["order_index"], r["trial_id"])
    return 0


if __name__ == "__main__":
    sys.exit(main())
