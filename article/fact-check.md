# fact-check: article/draft.md の数値の出典

パスはプロジェクトのルート（`scalardb-ai-development-benchmark/`）からの相対パス。「派生」は出典の値から計算したもの（計算式を併記）。

## 実験条件

| 主張（draft.md） | 値 | 出典（ファイル / 列・行） |
|---|---|---|
| モデル | `global.anthropic.claude-haiku-5-5` | `results/trials.csv` 列 `model`（15行）、`summary.json` `model_requested` |
| Bedrock 経由 | provider bedrock | `results/trials/*/summary.json` `transcript.model_usage.*.provider` |
| effort 未指定 | None | `summary.json` `effort`（15試行とも None） |
| Claude Code のバージョン | 2.1.347 | `results/trials.csv` 列 `agent_version` |
| CLI のフラグ | `--safe-mode` `--strict-mcp-config` `--no-session-persistence` `bypassPermissions` | `summary.json` `command` |
| 許可ツール | `Bash,Read,Edit,Write,Glob,Grep,WebFetch,WebSearch,TodoWrite` | `summary.json` `allowed_tools`、`docs/experiment-plan.md` 実験条件 |
| WebSearch・TodoWrite が15試行で使えなかった | 15/15 | `results/analysis/transcript-analysis.md` Q2「WebSearch」、`docs/constraints-and-open-issues.md` T2 |
| 時間予算 60分 | 60 | `summary.json` `time_budget_min`、`results/trials/t01-c/prompt.md` 29行目 |
| ScalarDB Cluster 3.20.2、standalone、1ノード | - | `results/trials.csv` 列 `product_version`、`docs/experiment-plan.md` 構成、`docker-compose.yml` 43行目 |
| postgres:17 / mysql:8.4 | - | `docker-compose.yml` 9・25行目、`docs/constraints-and-open-issues.md` C9 |
| amd64 エミュレーション | - | `docs/constraints-and-open-issues.md` C1、`docs/feasibility.md` U7 |
| 各方式5回、計15回 | 5 / 15 | `results/trials.csv`、`results/figures/pilot-summary.csv` 列 `n` |
| ブロック乱択、シード 20261215 | 20261215 | `results/trial-plan.csv` 列 `seed`、`block` |
| 実施日 2026-12-15（t01〜t03）、2026-12-16（t04〜t15） | - | `summary.json` `started_at` |
| 基盤を3回に分けて起動 | 3 | `results/pilot-haiku-up.log`、`pilot-haiku-up2.log`、`pilot-haiku-up3.log` |
| 参考資料 4件ずつ | 4 | `prompts/a-*.md`、`b-*.md`、`c-*.md`「参考にしてよい公式資料」 |
| 受け入れテスト 28件、整合性テスト 17件 | 28 / 17 | `results/trials.csv` 列 `test_count`、`summary.json` `final_acceptance.integrity_tests.count` |
| 空の雛形で 0/28 | 0/28 ×3 | `results/smoke/smoke-test.log` 1329・1375・1421行 |
| 整合性条件 I1〜I6 | 6 | `docs/requirements.md` 4章 |
| 19.90 が 1990 に見える | - | `docs/constraints-and-open-issues.md` C4 |
| ホスト側ポート 16053 / 16432 | - | `docs/architecture.md` 1章 |

## 方式別のまとめ（6章の表）

| 主張 | A | B | C | 出典 |
|---|---|---|---|---|
| 最終テスト全件合格 | 5/5 | 5/5 | 5/5 | `results/figures/pilot-summary.csv` 列 `final_pass` |
| 整合性検証の合格 | 5/5 | 5/5 | 5/5 | `pilot-summary.csv` 列 `integrity_pass`、`trials.csv` 列 `integrity_pass` |
| 初回テストで全件合格 | 5/5 | 4/5 | 5/5 | `trials.csv` 列 `first_pass_count`（t10-b のみ 23） |
| 修正回数（再定義）中央値（範囲） | 0（0–0） | 0（0–1） | 0（0–0） | `results/analysis/transcript-metrics.csv` 列 `repair_count_redefined` |
| 実装時間（秒） | 225.1（190.6–243.1） | 206.3（167.9–225.4） | 204.9（183.2–291.5） | `pilot-summary.csv` 列 `elapsed_seconds_median/min/max` |
| 入力トークン | 721,655（602,316–1,075,260） | 742,060（384,595–810,227） | 490,787（399,589–720,198） | `pilot-summary.csv` 列 `input_tokens_*`、`transcript-analysis.md` 表1 |
| 出力トークン | 42,595（36,197–45,739） | 36,021（34,249–42,744） | 38,069（34,301–42,221） | 派生: `trials.csv` 列 `output_tokens` の方式別中央値・最小・最大 |
| コスト（USD） | 0.0427（0.0383–0.0512） | 0.0408（0.0285–0.0445） | 0.0389（0.0343–0.0445） | `transcript-analysis.md` 表1「コスト」、`transcript-metrics.csv` 列 `cost_usd` |
| API 呼び出し回数 | 17（14–19） | 17（10–19） | 11（10–14） | `transcript-analysis.md` 表1、`transcript-metrics.csv` 列 `turns` |
| コード行数 | 631（588–667） | 606（559–680） | 615（577–633） | `pilot-summary.csv` 列 `code_lines_*` |
| 直接依存 | 3 | 4 | 4 | `trials.csv` 列 `dependencies` |

## 試行別の表

| 列 | 出典 |
|---|---|
| 実装時間、入力トークン、出力トークン、初回合格、最終合格、コード行数 | `results/trials.csv` 列 `elapsed_seconds`、`input_tokens`、`output_tokens`、`first_pass_count`、`final_pass_count`、`code_lines`（各行） |
| 修正回数 | `transcript-metrics.csv` 列 `repair_count_redefined`、`transcript-analysis.md` Q6 の表 |
| 確認の再実行 | `transcript-metrics.csv` 列 `confirm_reruns`、`transcript-analysis.md` Q6 の表（t01-c・t05-c・t09-c・t14-c が 1） |
| API 呼び出し | `transcript-analysis.md` 表2 列「API呼び出し」、`transcript-metrics.csv` 列 `turns` |

## 6章の本文

| 主張 | 値 | 出典 |
|---|---|---|
| 最長の試行 | 291.5 秒（t14-c） | `trials.csv` t14-c 行 `elapsed_seconds` |
| 時間予算に届いた試行なし | 0/15 | `trials.csv` 列 `status`（全て completed）、`transcript-analysis.md` Q6 の 8 |
| t10-b 初回 23/28 | 23 | `trials.csv` t10-b 行 `first_pass_count` |
| C が A より 32% 少ない | 32% | `transcript-analysis.md` Q1「コストの差は小さい」。派生確認: 1 − 490,787/721,655 = 0.320 |
| t13-b 384,595 が C の5試行中4つより少ない | - | `transcript-analysis.md` Q1「方式の間の重なり」、`trials.csv` |
| t14-c 720,198 が A の中央値とほぼ同じ | 720,198 vs 721,655 | 同上 |
| コスト差 約9% | A 0.0427、C 0.0389 | `transcript-analysis.md` Q1「コストの差は小さい」。派生確認: 1 − 0.0389/0.0427 = 0.089 |
| キャッシュ読み取り 86.1〜92.4% | - | `transcript-analysis.md` Q1「キャッシュ」、`transcript-metrics.csv` 列 `cache_read_ratio`（0.861–0.924） |
| WebFetch の内部処理 7,687〜64,529 | - | `transcript-analysis.md` Q6 の 4、`transcript-metrics.csv` 列 `webfetch_side_input_tokens` |
| WebFetch 内部処理の中央値 A 46,161、B 49,779、C 29,663 | - | 同上 |
| r = 0.919（n = 15） | - | `transcript-analysis.md` Q1「ターン数で決まる」 |
| 平均文脈 約4.3万〜4.6万、C が最長 | 43,023 / 42,644 / 46,126 | `transcript-analysis.md` 表1「平均文脈」、Q1 |
| 探索段階の API 呼び出し中央値 A 9、B 5、C 3 | - | `transcript-analysis.md` 表1「探索ターン」 |
| 探索段階の入力 A 212,629、B 91,152、C 46,642 | - | `transcript-analysis.md` 表1「探索段階の入力」 |
| SDK の JAR を調べた試行 A 4/5、B 2/5、C 0/5 | - | `transcript-analysis.md` Q1「SDK 調査」 |
| t02-a の SDK 調査 31.0万、入力の29% | - | 同上 |
| C の 4/5 が cat でまとめ読み、t14-c は Read 9回で C 最多 | - | `transcript-analysis.md` Q1「要件の読み方」、表2 |
| t10-b の失敗5件のうち4件が再試行判定、1件が明細の順序 | 4 / 1 | `transcript-analysis.md` Q3「t10-b の初回の5件の失敗と修正」 |
| SQLSTATE 40000、ベンダーコード 401、DB-CORE-20013 | - | 同上 |
| Bash 2回でログを調査、Edit 3回 | 2 / 3 | 同上「修正の流れ」 |
| 46秒後の2回目で 28/28 | 46 | 同上、`constraints-and-open-issues.md` T1 |
| 素の JDBC、Spring Data・JdbcTemplate・@Transactional 0/15 | 0/15 | `transcript-analysis.md` Q5「JdbcTemplate と Spring Data」 |
| 再試行ループ 15/15、上限12回が 12/15 | - | `transcript-analysis.md` Q5「再試行の作り」 |
| 冪等性 order_requests + fingerprint 15/15 | - | `transcript-analysis.md` Q5「冪等性」 |
| FOR UPDATE 0/15 | - | `transcript-analysis.md` Q5「再試行の作り」 |
| A 5/5 が TransactionException 全般を再試行、C 5/5 が 40001、4/5 が 23505 | - | `transcript-analysis.md` Q5 の表 |
| C 5/5 が DB-CORE-10106 を資料で読み、読み取りを先に行う設計、実行時 0回 | - | `transcript-analysis.md` Q3「DB-CORE-10106」、Q2「資料の中身」 |
| 整合性違反 0件（15試行） | 0 | `results/trials/*/summary.json` `integrity_verifier.violations`（全て空配列） |

## 互換性の表

| 主張 | 出典 |
|---|---|
| psql 17、`\copy` の失敗、ROLLBACK TO SAVEPOINT | `results/compatibility.csv` psql 行、`results/compat/psql.log` |
| pgjdbc 42.7.8、40001、FOR UPDATE、10106 が SQLSTATE 42601 | `compatibility.csv` pgjdbc 行、`results/compat/pgjdbc.log` |
| Spring Data JDBC 3.5.5、Persistable、10106 | `compatibility.csv` Spring Data JDBC 行、`results/compat/spring-data-jdbc.log` |
| Hibernate ORM 6.6.33、JPQL・findAll の 10106 | `compatibility.csv` Spring Data JPA 行、`results/compat/spring-data-jpa.log` |
| MyBatis 3.5.19 | `compatibility.csv` MyBatis 行、`results/compat/mybatis.log` |
| psycopg 3.3.10 | `compatibility.csv` psycopg 行、`results/compat/psycopg.log` |
| node-postgres 8.23.1 | `compatibility.csv` node-postgres 行、`results/compat/node-pg.log` |
| pgAdmin 4 9.20、HTTP 500「Cannot compare [] with {}」 | `compatibility.csv` pgAdmin 行、`results/compat/pgadmin.log` 29–57行 |
| DBeaver 26 未検証 | `compatibility.csv` DBeaver 行、`results/compat/dbeaver.log` |
| Flyway 11.20.3、DB-CORE-10050、advisory lock 非対応 | `compatibility.csv` Flyway 行、`results/compat/flyway.log` |
| pg_dump 17.12 / 16.16、pg_is_in_recovery() | `compatibility.csv` pg_dump 行、`results/compat/pg_dump.log` |
| pg_restore・plain SQL の失敗、psql の終了コード0 | `compatibility.csv` pg_restore 行、`results/compat/pg_restore.log` |
| ScalarDB JDBC・Cluster Java Client SDK は本試行で合格、Spring Data JDBC for ScalarDB は未検証 | `compatibility.csv` 該当3行 |
| pgAdmin の公式記載（未テスト）とプレスリリースの例示 | `docs/feasibility.md` 1.2、`compatibility.csv` pgAdmin 行 列 `official_claim` |

## 7章・限界

| 主張 | 値 | 出典 |
|---|---|---|
| 修正が必要だったのは t10-b の1回 | 1/15 | `transcript-metrics.csv` 列 `repair_count_redefined` |
| A の難所 5/5、B のエラーコード 5/5、文法 3/5、C の 10106 5/5 | - | `transcript-analysis.md` Q4 見出し |
| B のドライバが返すコード 40000/401、2D000/301 | - | `transcript-analysis.md` Q3 解釈、Q4 |
| t15-a の Key のパッケージ誤り | - | `transcript-analysis.md` Q3「ビルド失敗」 |
| 旧定義の repair_count 合計 A 0、B 1、C 4、再定義 A 0、B 1、C 0 | - | `transcript-analysis.md` Q6 の観察、`trials.csv` 列 `repair_count` |
| 作業領域外の中身を読んだ 6/10、C 0/5、t06-b の自己申告 | - | `transcript-analysis.md` Q2 解釈・観察 |
| 計画は90分、プロンプトは60分、実時間 167.9〜291.5 秒 | - | `transcript-analysis.md` Q6 の 8、`docs/experiment-plan.md` 実験条件、`trials.csv` 列 `elapsed_seconds` |
| T1〜T5 | - | `docs/constraints-and-open-issues.md` 末尾の表 |
| C9（一時的に postgres:17-alpine / mysql:8.0） | - | `docs/constraints-and-open-issues.md` C9 |

## 公式情報（2章）

| 主張 | 出典 |
|---|---|
| 3.20.0 で PostgreSQL wire protocol support、`scalar.db.postgres.enabled` | `docs/feasibility.md` 1.1、[R1] [R2] |
| Apache License 2.0、2つの動かし方 | `docs/feasibility.md` 1.1、[R3] [R4] |
| Enterprise、ライセンスキーが必要 | `docs/feasibility.md` 1.1、[R1] [R5] |
| PostgreSQL 16 方言、非対応の機能、名前空間 | `docs/feasibility.md` 1.1、[R8] [R9] |
| 40001、複数DB | `docs/feasibility.md` 1.1、[R9] [R10] |
| FOR UPDATE、制約、DB-CORE-10106、SAVEPOINT | `docs/feasibility.md` 1.1、[R10] |
| SQL インターフェースは Enterprise Premium | `docs/feasibility.md` 2章、[R13] |
| Standard で使えるか未確認 | `docs/feasibility.md` U1、`docs/constraints-and-open-issues.md` O2 |
| 動作確認済みクライアントの一覧、pgAdmin・DataGrip 未テスト、Flyway・Liquibase 記載なし | `docs/feasibility.md` 1.2、[R11] |
| プレスリリースの例示（psql、pgAdmin、pgJDBC、Spring Data JDBC） | `docs/feasibility.md` 1.2、[R12] |

## 追跡できず落とした主張

- なし。執筆中に、Q4 の「5/5 試行が資料の要約から API 名を取れなかったと書いた」という言い方は、t04-a の記述（例外の継承関係）と一致しないため、「5/5 がこの点を挙げた」に弱めた。C の「名前空間修飾の INSERT/UPDATE を確かめられなかった」は全試行ではなく t01-c・t09-c だけなので、試行名を明記した。
- 「B と C の差はほぼドライバとエラーの返し方の差」（`transcript-analysis.md` Q5 解釈）は、本文の主張としては使っていない。
