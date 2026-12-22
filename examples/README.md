# 実装例（AI が書いたコード）

試行で AI（Claude Haiku 5.5）が書いたコードのうち、方式ごとに 1 つずつを読みやすい形で置いています。どれも受け入れテスト 28/28 に合格したものです。2026-12-22 に、このフォルダのコードそのままで `scripts/run-acceptance.sh` を実行し、3 つとも 28/28 と整合性検証の合格を確かめています。

| 方式 | フォルダ | 元の試行 | 中心になるファイル |
|---|---|---|---|
| A: Transaction API | [`a-transaction-api/`](a-transaction-api/) | `t04-a` | `OrderService.java`、`TxRunner.java` |
| B: ScalarDB SQL | [`b-scalardb-sql/`](b-scalardb-sql/) | `t10-b` | `ShopService.java` |
| C: PostgreSQL 互換 | [`c-postgresql-compat/`](c-postgresql-compat/) | `t01-c` | `service/ShopService.java` |

## 選び方

方式ごとに 5 回の試行のうち、入力トークン数が中央値だった試行を選びました（`results/analysis/transcript-metrics.csv`）。いちばん良かったものではなく、典型的なものです。`t10-b` は最初の受け入れテストで 23/28 で、1 回の修正のあとで 28/28 になりました。

## 中身

- `src/`、`pom.xml`：試行の終わりの時点のコード（`results/trials/<試行ID>/workspace-src.tar.gz` から取り出したもの）
- `NOTES.md`：AI が作業の最後に書いたメモ（判断したこと、つまずいたこと）

試行ランナーがコピーした契約（`reference/`）、受け入れテストの実行記録（`.bench/`）、`run-acceptance.sh` は省いています。どれもリポジトリの別の場所にあります。

## 他の試行のコードを見る

```bash
mkdir -p /tmp/t02-a && tar xzf results/trials/t02-a/workspace-src.tar.gz -C /tmp/t02-a
```

## 動かして確かめる

README の「クイックスタート」で基盤を起動したあと、受け入れテストをこのフォルダに対して実行できます。

```bash
scripts/up.sh
scripts/run-acceptance.sh examples/a-transaction-api
```

結果は `examples/a-transaction-api/.bench/acceptance-runs/` に残ります（Git には入りません）。
