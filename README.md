# ScalarDB AI Development Benchmark

## 目的
ScalarDB 3.20のPostgreSQL互換インターフェースがAI駆動開発の生産性、品質、既存エコシステムの活用に与える影響を検証する。

比較する3方式（いずれも ScalarDB Cluster 3.20.2 の同じノードを使う）:

| 方式 | 接続 | クライアント |
|---|---|---|
| A: Transaction API | gRPC | ScalarDB Cluster Java Client SDK |
| B: ScalarDB SQL | gRPC | ScalarDB JDBC / Spring Data JDBC for ScalarDB |
| C: PostgreSQL互換 | PostgreSQL ワイヤプロトコル | 標準の pgjdbc / Spring Data JDBC |

対象アプリは、注文DB（PostgreSQL）と在庫DB（MySQL）にまたがる簡易ECバックエンド。注文と在庫の更新を ScalarDB のトランザクションで原子的に行う。

## 状態

準備段階。共通要件・API契約・受け入れテスト・初期データ・空の雛形・計測スクリプトはそろっている。AI による試行はまだ実施していない（`results/` に実測値は無い）。スモークテストは環境のディスク不足で完了していない（下記）。

## 前提条件

- Java 21、Maven 3.9、Docker（Docker Compose v2）、Python 3、Claude Code CLI（`claude`）
- ディスクの空き 15GB 以上（Cluster イメージ約 1.6GB、雛形 A・B の jar が各 240MB、試行ごとのビルド成果物）
- インターネット接続（試用ライセンスの検証、Maven、公式資料の参照）
- ホスト側ポート 13306、15432、16053、16432、18080 が空いていること

## 開始方法

```bash
# 1. ライセンスキー（ローカル専用、コミットしない）
cp config/cluster-license.local.properties.example config/cluster-license.local.properties
#    https://scalardb.scalar-labs.com/ja-jp/docs/latest/scalar-licensing/trial/ の
#    「ScalarDB Enterprise Standard/Premium」の2行を貼り付ける（非本番の評価目的に限る）
cp .env.example .env

# 2. 基盤の起動とスキーマ適用、スモークテスト
scripts/smoke-test.sh            # 終了時に docker compose down する（KEEP_STACK=1 で残す）

# 3. 試行
scripts/up.sh
scripts/plan-trials.py --reps 5 --seed 20261215
scripts/run-trials.sh global.anthropic.claude-haiku-5-5 --time-budget-min 90   # 本検証は Haiku 5.5 に固定
scripts/down.sh
```

1回だけ試す場合は `scripts/run-trial.py --interface c --model <model-id>`。`--dry-run` で作業領域とプロンプトだけを用意して中身を確認できる。

## ディレクトリ

| パス | 内容 |
|---|---|
| `IMPLEMENTATION_PROMPT.md` | このプロジェクトの仕様 |
| `docs/feasibility.md` | 公式情報の調査結果（事実と出典、未確認事項、ブロッカー） |
| `docs/requirements.md` | 共通要件、整合性条件、受け入れテストの一覧 |
| `docs/architecture.md` | 構成図、DB設計、試行の流れ |
| `docs/experiment-plan.md` | 検証計画（実験条件、指標の定義、記録形式） |
| `docs/constraints-and-open-issues.md` | 制約と未解決事項 |
| `contract/` | REST API 契約（`api-contract.md`、`openapi.yaml`） |
| `schema/schema.json` | 物理スキーマ（Schema Loader 用） |
| `datasets/seed.json` | 架空の初期データ |
| `evaluation/` | 共通受け入れテスト（JUnit、HTTP）と評価ツール（初期データ投入、整合性検証） |
| `implementations/{a,b,c}-*/` | 空の雛形（ビルド定義、依存、接続設定、README） |
| `prompts/` | 共通要件と方式別の実験プロンプト |
| `scripts/` | 基盤の起動・リセット、受け入れテスト、試行ランナー、スモークテスト |
| `config/` | Cluster ノード設定（ライセンス無し）、クライアント設定、ライセンスの雛形 |
| `results/` | 実測結果（ヘッダとスキーマのみ）、スモークテストの記録 |
| `article/outline.md` | 記事の構成 |

## スクリプト

| スクリプト | 内容 |
|---|---|
| `scripts/up.sh` / `down.sh` | 基盤の起動（スキーマ適用まで）/ 停止 |
| `scripts/init-schema.sh` | Schema Loader でテーブル作成、PG互換IFのメタデータテーブル作成 |
| `scripts/reset-data.sh` | 業務テーブルを空にして初期データを投入（Transaction API） |
| `scripts/run-acceptance.sh <dir>` | ビルド → 初期データ → 起動 → 受け入れテスト → 整合性検証 |
| `scripts/verify-integrity.sh` | DB を直接読んで整合性（I1〜I6）を検証 |
| `scripts/psql.sh [ns]` | PG互換IFへ psql（コンテナ版）で接続 |
| `scripts/plan-trials.py` | 試行順のブロック乱択化 |
| `scripts/run-trial.py` | 1試行の実行と計測（`results/trials.csv` に1行追記） |
| `scripts/run-trials.sh <model>` | 計画の未実施分を順に実行 |
| `scripts/smoke-test.sh` | スモークテスト |

## スモークテスト結果（2026-12-15）

詳細は `results/smoke/README.md`。

- 確認できたこと: 評価モジュールのコンパイル、雛形3つのビルド、空の雛形 A に対する受け入れテストの実行（28件すべてが失敗として集計される）、試行ランナーの事前準備（`--dry-run`）と stream-json の集計。
- 確認できていないこと: Docker 上の基盤の起動、スキーマ適用、初期データ投入、PG互換IFへの接続。作業中にホストのディスクが満杯になり、Docker Desktop のエンジンが停止したため。

## 参考資料
- https://prtimes.jp/main/html/rd/p/000000083.000037795.html
- https://github.com/scalar-labs/scalardb
- https://github.com/scalar-labs/scalardb-samples
- https://github.com/scalar-labs/scalardb-postgres-frontend
- https://jp.konghq.com/blog/ai-driven-development-production

認証情報をコミットしない。架空データのみを使用する。記事の結論を先に決めない。

## 公開用のコピーを作る

```console
scripts/export-public.sh            # ../_public/<プロジェクト名>/ に出力
```

`.gitignore` の対象（ライセンスキー、`.env`、生成物など）を除いてコピーします。コピーの中では、ローカルの絶対パスとユーザー名を `<repo>`・`<workspace>`・`~`・`user` に置き換えます。ユーザー名やライセンス情報が残っていると失敗します。元のファイルは変更しません。公開（`git init` と push）は、この出力先で行ってください。
