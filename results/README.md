# 実測結果

ここには実測値だけを置く。架空の値や見込みの値を書かない。

| パス | 内容 | 書き手 |
|---|---|---|
| `trials.csv` | 1試行1行の集計（列は `docs/experiment-plan.md` の「結果の記録形式」） | `scripts/run-trial.py` |
| `trial-plan.csv` | 試行の実行順と乱数シード | `scripts/plan-trials.py` |
| `trials/<trial_id>/` | 試行ごとの詳細（下表） | `scripts/run-trial.py` |
| `compatibility.csv` | ツール・ライブラリの互換性（公式の記載と本検証での確認を分ける） | 手作業 |
| `smoke/` | スモークテストのログと、空の雛形に対する受け入れテストの結果 | `scripts/smoke-test.sh` |
| `schema/trial-summary.schema.json` | `trials/<id>/summary.json` の JSON Schema | - |

## trials/<trial_id>/ の中身

| ファイル | 内容 |
|---|---|
| `prompt.md` | AI に渡したプロンプト（時間予算を埋め込んだもの） |
| `transcript.jsonl` | `claude -p --output-format stream-json` の全イベント |
| `agent-stderr.log` | エージェントの標準エラー |
| `agent-acceptance-runs/` | AI が試行中に実行した受け入れテストの結果（実行ごと） |
| `acceptance-final/` | セッション後に実行した最終の受け入れテスト・整合性検証 |
| `summary.json` | 集計（CSV の行、トークン内訳、ツール呼び出し数、資料参照URL、LOC、依存一覧） |
| `workspace-src.tar.gz` | 最終の作業領域（`target/` を除く） |

ライセンスキーが含まれていた場合は `<REDACTED>` に置換してから保存する。

## 集計の注意

- タイムアウトや失敗試行も除外しない。
- 方式ごとに中央値・範囲・成功数を出す。平均だけで比較しない。
- `first_pass_count` が空欄なのは「AI が試行中に受け入れテストを一度も実行しなかった」ことを表す（0 とは区別する）。
