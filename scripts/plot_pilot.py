#!/usr/bin/env python3
"""results/trials.csv から、方式別の入力トークン・実装時間・コード行数の図と表を作る。

  uv run --with matplotlib python scripts/plot_pilot.py [--model <model-id>]

出力: results/figures/pilot.{png,svg} と results/figures/pilot-summary.csv
- 指標ごとに別の図（目盛りを2本持つグラフにしない）。点は1回の試行、太い横線は中央値。
- 配色は dataviz の参照パレット1〜3番（青・オレンジ・アクア）。どの2色の組み合わせでも見分けられる。
  白地とのコントラストが 3:1 未満の色があるため、方式名を軸に直接書き、表も出力する。
"""
from __future__ import annotations

import argparse
import csv
import statistics as st
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402

plt.rcParams["font.family"] = ["Hiragino Sans", "Hiragino Kaku Gothic Pro", "sans-serif"]
ROOT = Path(__file__).resolve().parent.parent
IFACES = [("a", "A\nTx API", "#257de0"), ("b", "B\nSQL", "#f47230"),
          ("c", "C\nPG互換", "#00b894")]
METRICS = [("input_tokens", "入力トークン（万）", 1e4), ("elapsed_seconds", "実装時間（分）", 60),
           ("code_lines", "コード行数", 1)]
TEXT, TEXT2, GRID = "#191919", "#666666", "#e6e6e6"


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", help="この model の行だけ使う（省略時は全行）")
    a = ap.parse_args()
    rows = list(csv.DictReader((ROOT / "results/trials.csv").open(encoding="utf-8")))
    if a.model:
        rows = [r for r in rows if r["model"] == a.model]
    out = ROOT / "results/figures"
    out.mkdir(parents=True, exist_ok=True)

    summary = []
    for key, label, _ in IFACES:
        rs = [r for r in rows if r["interface"] == key]
        rec = {"interface": key, "n": len(rs),
               "final_pass": f"{sum(r['final_pass_count'] == r['test_count'] for r in rs)}/{len(rs)}",
               "integrity_pass": f"{sum(r['integrity_pass'] == 'True' for r in rs)}/{len(rs)}",
               "repair_median": st.median(int(r["repair_count"]) for r in rs) if rs else None}
        for m, _, _ in METRICS:
            vals = [float(r[m]) for r in rs if r[m] not in ("", "None")]
            rec[f"{m}_median"] = round(st.median(vals), 1) if vals else None
            rec[f"{m}_min"] = min(vals) if vals else None
            rec[f"{m}_max"] = max(vals) if vals else None
        summary.append(rec)
    with (out / "pilot-summary.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=list(summary[0]))
        w.writeheader()
        w.writerows(summary)

    fig, axes = plt.subplots(1, len(METRICS), figsize=(10, 3.4), dpi=200)
    for ax, (m, title, scale) in zip(axes, METRICS):
        for i, (key, label, color) in enumerate(IFACES):
            vals = [float(r[m]) / scale for r in rows if r["interface"] == key and r[m] not in ("", "None")]
            if not vals:
                continue
            xs = [i + (k - (len(vals) - 1) / 2) * 0.08 for k in range(len(vals))]  # 重なり回避の小さなずらし
            ax.scatter(xs, vals, s=64, color=color, edgecolor="white", linewidth=2, zorder=4)
            med = st.median(vals)
            ax.hlines(med, i - 0.28, i + 0.28, color=TEXT, linewidth=2, zorder=3)
            ax.text(i + 0.32, med, f"{med:.0f}" if med >= 10 else f"{med:.1f}", va="center",
                    fontsize=8.5, color=TEXT)
        ax.set_title(title, fontsize=10, color=TEXT, loc="left")
        ax.set_xticks(range(len(IFACES)), [l for _, l, _ in IFACES], fontsize=8.5, color=TEXT)
        ax.set_xlim(-0.5, len(IFACES) - 0.3)
        top = max((float(r[m]) / scale for r in rows if r[m] not in ("", "None")), default=1)
        ax.set_ylim(0, top * 1.15)
        ax.yaxis.grid(True, color=GRID, linewidth=0.8)
        ax.set_axisbelow(True)
        for s in ("top", "right", "left"):
            ax.spines[s].set_visible(False)
        ax.spines["bottom"].set_color(GRID)
        ax.tick_params(axis="y", colors=TEXT2, labelsize=8, length=0)
        ax.tick_params(axis="x", length=0)
    n = min(s["n"] for s in summary)
    model = (rows[0]["model"].split(".")[-1]) if rows else "-"
    passes = "、".join(f"{s['interface'].upper()} {s['final_pass']}" for s in summary)
    fig.text(0.01, 0.01, f"A: Transaction API、B: ScalarDB SQL、C: PostgreSQL互換。本試行（{model}、各方式 {n} 回）。点は1回の試行、横線は中央値。\n"
             f"受け入れテスト全件合格の試行数: {passes}。少数試行のため一般化しない。", fontsize=7.5, color=TEXT2)
    fig.tight_layout(rect=(0, 0.09, 1, 1))
    for ext in ("png", "svg"):
        fig.savefig(out / f"pilot.{ext}", facecolor="white")
    print(f"wrote {out}/pilot.png, .svg, pilot-summary.csv")


if __name__ == "__main__":
    main()
