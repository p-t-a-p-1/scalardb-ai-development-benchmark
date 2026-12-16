# 検証計画

更新: 2026-12-15（事前調査 `docs/feasibility.md` の結果を反映）

## 仮説
PostgreSQL互換インターフェースが既存の知識やツールの活用を可能にし、AI実装の手戻りを減らす可能性がある。品質を犠牲にしていないかも検証する。

対立仮説も検証対象にする: PostgreSQL互換の見た目に引きずられ、PostgreSQL との差（楽観的トランザクション、`FOR UPDATE` がロックしない、制約を強制しない、`DB-CORE-10106`）に気づかずに誤った実装をする可能性がある。

## 構成
Spring Boot REST API → ScalarDB Cluster 3.20.2（standalone mode、1ノード）→ 注文DB（PostgreSQL 17）・在庫DB（MySQL 8.4）。詳細は `docs/architecture.md`。

| 方式 | 接続 | クライアント（雛形に含める） | エディション |
|---|---|---|---|
| A: Transaction API | gRPC（16053） | ScalarDB Cluster Java Client SDK 3.20.2 | Enterprise Standard/Premium |
| B: ScalarDB SQL | gRPC（16053） | Spring Data JDBC for ScalarDB 3.20.2（ScalarDB JDBC ドライバを含む）+ Cluster Java Client SDK | Enterprise Premium |
| C: PostgreSQL互換 | PG ワイヤプロトコル（16432） | 標準の Spring Data JDBC + pgjdbc | Enterprise（Cluster ノード内の PostgreSQL Frontend） |

### 事前調査を受けた比較条件の調整

- 3方式とも同じ機能要件を満たせると判断し、比較対象から外す方式はない。
- A は ScalarDB Core（OSS）単体でも実装できるが、B・C と接続先・設定・Coordinator をそろえるため、Cluster クライアントで Cluster ノードに接続する。Core 直結は比較対象外とし、制約として記録する。
- C には Cluster ノード内で動かす方式と、Core 上のスタンドアロンサーバーの2つがある。3.20 のリリースノートが Cluster の機能として説明していること、B と同じノードを使えることから、Cluster ノード内の方式を使う。
- スキーマは共通基盤が Schema Loader で作成し、実装は DDL を実行しない。C の DDL の制約（非トランザクション、メタデータキャッシュの遅延）は比較の外に置き、互換性の記録で扱う。
- 認証は無効にする（全方式共通）。

## 共通受け入れテスト
`docs/requirements.md` の5章。`evaluation/` に実装済み（試行前に確定）。

- 商品一覧・在庫取得・注文取得（AT-01〜15）
- 正常注文：注文登録と在庫減算の整合性（AT-10〜12）
- 在庫不足：注文を登録せず在庫も変更しない（AT-20〜22）
- 更新途中の障害：部分的な確定がないこと。コミット後の応答消失を障害注入で模擬し、再送で二重処理にならないこと（AT-30〜32、AT-63〜64）
- 並行注文：在庫が負にならない（AT-40〜41）
- 重複注文：同じリクエストIDで二重減算しない（AT-50〜52）
- キャンセル：在庫復元・二重キャンセル防止（AT-60〜65）
- 実行後に整合性検証ツールがDBを直接読み、I1〜I6 を確認する

## 実験条件

| 条件 | 内容 |
|---|---|
| モデル | 全試行で同じモデルIDを `--model` で指定する。`claude -p` の出力に記録されたモデル名を結果に残す |
| エージェント | Claude Code CLI（調査時 2.1.347）。`--safe-mode`（利用者の CLAUDE.md・スキル・プラグイン・フック・MCP を無効化）、`--no-session-persistence` |
| 許可ツール | `Bash,Read,Edit,Write,Glob,Grep,WebFetch,WebSearch,TodoWrite`（全方式同一）。権限確認は `bypassPermissions` |
| 時間予算 | 既定 90 分（`--time-budget-min`）。超過は `timeout` として記録 |
| 作業環境 | 試行ごとにプロジェクト外の新しいディレクトリへ雛形をコピーする。終了後はソースを `results/trials/<id>/workspace-src.tar.gz` に保存して作業領域を削除する |
| 要件 | `prompts/common-requirements.md` と契約・スキーマ（作業領域の `reference/` にコピー） |
| 公式資料 | 各方式のプロンプトに公式資料の入口URLを同数程度（4件）載せる。WebFetch / WebSearch で自由に参照してよい |
| 回数と順序 | 方式ごとに5回（最低3回）。`scripts/plan-trials.py --seed <N>` でブロック乱択化（各ブロックに A/B/C を1回ずつ、ブロック内の順序を乱択）し、`results/trial-plan.csv` に順序とシードを記録する |
| 準備時間 | 基盤の起動（`scripts/up.sh`）は試行の時間に含めない。試行時間は `claude -p` の開始から終了まで。最終テストの時間も含めない |

## 評価指標

| 指標 | 列 | 記録方法（定義を固定） |
|---|---|---|
| 実装時間 | `elapsed_seconds` | `claude -p` プロセスの開始から終了までの実時間（秒）。開始・終了時刻は `summary.json` |
| トークン | `input_tokens`, `output_tokens` | stream-json の最後の `result` イベントの `usage`。`input_tokens` は `input_tokens + cache_creation_input_tokens + cache_read_input_tokens`。内訳とコストは `summary.json`。取得できなければ空欄（欠測） |
| 初回テスト成功数 | `first_pass_count` | AI が試行中に最初に実行した `./run-acceptance.sh` の合格数。AI が一度も実行しなければ空欄 |
| 最終テスト成功数 | `final_pass_count`, `test_count` | セッション終了後に試行ランナーが実行した受け入れテストの合格数と総数。成功率 = 合格数 / 総数 |
| 修正回数 | `repair_count` | AI が試行中に実行した受け入れテストの回数 − 1（0以上） |
| エラー | `error_count` | stream-json 上の `is_error: true` のツール結果の数（失敗したコマンド・ビルドなど） |
| コード量 | `code_lines` | 最終の作業領域の `src/main` と `src/test` の Java 行数（空行とコメント行を除く）。雛形の行数は `summary.json` に別記 |
| 依存関係 | `dependencies` | `pom.xml` の直接依存の数。解決後の依存数（runtime スコープ）は `summary.json` |
| 公式資料参照 | （`summary.json`） | stream-json の WebFetch の URL と WebSearch のクエリ |
| データ整合性 | `integrity_pass` | 最終テスト後の整合性検証（I1〜I6）の合否。`integrity` タグのテストの合格数は `summary.json` |
| 互換性 | `results/compatibility.csv` | ツール・ライブラリごとに、公式の記載と本検証での確認結果を分けて記録 |
| 状態 | `status` | `completed` / `timeout` / `agent_error` / `build_failed` / `app_start_failed` |

## 結果の記録形式
`trial_id, interface, model, agent_version, product_version, elapsed_seconds, input_tokens, output_tokens, first_pass_count, final_pass_count, test_count, repair_count, error_count, code_lines, dependencies, integrity_pass, status, notes`

- 1試行1行で `results/trials.csv` に追記する（`scripts/run-trial.py` が自動で書く）。
- 試行ごとの詳細（プロンプト、stream-json の全ログ、AI が実行したテストの結果、最終テストの結果、整合性検証の結果、ソース）は `results/trials/<trial_id>/`。
- タイムアウトや失敗試行も除外せず記録する。中央値・範囲・成功数を提示し、少数試行から一般化しない。互換性の検証結果は個別に記録する。

## 実施手順

```bash
scripts/up.sh                                   # 基盤の起動（準備時間、試行時間に含めない）
scripts/plan-trials.py --reps 5 --seed 20261215 # 実行順の作成（1回だけ）
scripts/run-trials.sh <model-id>                # 計画の未実施分を順に実行
scripts/down.sh                                 # 終了
```

## 検証の限界（記事 7章に反映する）

- 実際のコミット結果不明（`40003` / `UnknownTransactionStatusException`）は再現しない。障害注入で模擬する。
- Cluster ノードは amd64 イメージをエミュレーションで動かす。性能は比較しない。
- 1モデル・1エージェントでの結果であり、他のモデルやエージェントに一般化しない。
- 方式ごとに雛形の Spring 連携（B: Spring Data JDBC for ScalarDB、C: 標準 Spring Data JDBC）が異なる。これは各方式の公式の使い方に合わせた結果で、差の一部はライブラリの違いに由来する。
- `bypassPermissions` のため、AI がプロジェクト外のファイルを読むことを技術的には防げない。プロンプトで禁止し、ログで確認する。
