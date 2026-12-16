# 制約と未解決事項

## 1. ライセンスと利用条件

- ScalarDB Cluster（A・B・C すべてが使う）は試用ライセンスで動かす。出典: https://scalardb.scalar-labs.com/ja-jp/docs/latest/scalar-licensing/trial/
  - 非本番環境での評価目的に限る。
  - ライセンス検証のため、Cluster コンテナはインターネットに接続できる必要がある。
  - 試用キーは定期的に更新される（調査時点の期限は 2027-01-30）。期限後は公式ページから取り直す。
  - 再配布・リバースエンジニアリング禁止。キーはリポジトリに含めない。
- キーの置き場所は `config/cluster-license.local.properties`（`.gitignore` 済み）。`scripts/up.sh` が `config/.generated/`（`.gitignore` 済み）に実効設定を生成する。雛形は `config/cluster-license.local.properties.example`。
- 試行ランナーは結果ファイルに含まれたキーの値を `<REDACTED>` に置換する。

## 2. 検証構成の制約

| # | 制約 | 理由・影響 |
|---|---|---|
| C1 | Cluster ノードのイメージ（3.20.2）は linux/amd64 のみ。arm64 Mac ではエミュレーションで動く | 起動が遅い。応答時間・スループットは比較しない |
| C2 | 認証は無効（`scalar.db.cluster.auth.enabled=false`） | 全方式で同条件にするため。C は認証有効時に TLS 必須となるが、本検証では扱わない |
| C3 | スキーマは共通基盤が Schema Loader で作成し、実装は DDL を実行しない | 3方式で同じ物理テーブルを使い、整合性検証を同じ方法で行うため。C の DDL 互換性（非トランザクション、メタデータキャッシュの遅延）は比較の対象外 |
| C4 | 型は TEXT / INT / BIGINT のみ | C の宣言型（`varchar(n)`、`numeric(p,s)`）はフロントエンドのメタデータに依存し、他の方式から見た値が変わる（例: `numeric(10,2)` の 19.90 が 1990 に見える）ため |
| C5 | A は Cluster クライアントを使う（Core 直結は使わない） | B・C と接続先をそろえるため。Core（OSS、ライセンス不要）での A は比較対象外 |
| C6 | C は Cluster ノード内の PostgreSQL Frontend を使う（スタンドアロン版は使わない） | リリースノートが Cluster の機能として説明していること、B と同じノードを使えることから |
| C7 | 分離レベルは既定の SNAPSHOT | 全方式で同じ。PG互換IFでは `read committed` と表示される |
| C8 | 雛形の Spring 連携が方式で異なる（B: Spring Data JDBC for ScalarDB、C: 標準 Spring Data JDBC） | 各方式の公式の使い方に合わせた。差の一部はライブラリの違いに由来する |
| C9 | バックエンドのイメージは postgres:17 と mysql:8.4（どちらも ScalarDB 3.20 のサポート対象） | 作業中にローカルのイメージが壊れたため（O1）、一時的に postgres:17-alpine / mysql:8.0 へ替えていた。2026-12-15 にディスクを空けてイメージを取り直したので、元に戻した。MySQL 8.0 は 2026年4月でサポートが終わっているため使わない |
| C10 | `bypassPermissions` で AI を動かす | 権限確認で止まらないようにするため。作業領域外の読み取りは技術的に防げない。プロンプトで禁止し、ログ（`transcript.jsonl`）で確認する |
| C11 | 雛形 A・B の `app.jar` は約 240MB、C は約 26MB | Cluster Java Client SDK の依存が大きい。試行ランナーは作業領域のソースだけを保存し、`target/` を削除する |

## 3. 受け入れテストで検証しないこと

- 実際のコミット結果不明（`UnknownTransactionStatusException`、SQLSTATE `40003`）。障害注入の `AFTER_COMMIT` で「コミット済みだがクライアントには失敗に見える」状況を模擬するに留める。
- DB やネットワークの実障害（コンテナ停止、遅延）。
- 性能（エミュレーション環境のため）。
- 認証・認可、暗号化、ABAC。

## 4. 未解決事項

| # | 内容 | 状態・次の手順 |
|---|---|---|
| O1 | （解消済み）作業中にホストのディスクが満杯になり、Docker Desktop が停止した。ローカルの postgres:17 / mysql:8.4 イメージも壊れた | 2026-12-15 にディスクを空けて Docker を再起動した。イメージを取り直し、`scripts/smoke-test.sh` を最後まで実行した（`results/smoke/smoke-test.log`）。PG互換IFへの psql 接続（`PostgreSQL 16.0 (ScalarDB frontend)`）、PostgreSQL と MySQL をまたぐ COMMIT と ROLLBACK、空の雛形3つに対する受け入れテスト（各 0/28）を確認した |
| O2 | PG互換IFが Enterprise Standard で使えるか | 公式の機能表に記載が無い。Scalar への確認が必要 |
| O3 | pgAdmin の互換性 | 公式は未テスト。記事で扱うなら手作業で確認し `results/compatibility.csv` に記録する |
| O4 | Spring Data JDBC for ScalarDB 3.20.2 と Spring Boot 3.5.7 の組み合わせで、雛形が起動するか | 雛形のビルドは成功。起動は Cluster が必要なため、スモークテストで確認する |
| O5 | 同時注文テスト（12並列）で、各方式の再試行が収束するか | 実装の再試行回数・待ち時間に依存する。エミュレーション環境で遅い場合は、試行前に参照用の判断材料が無い。試行の結果を見てテストを変えない（変える場合は全試行をやり直す） |
| O6 | 試行に使うモデルID・effort・時間予算 | 利用者が決める。全試行で固定し、`results/trials.csv` に残る |
| O7 | PG互換IF専用の docs サイトのページが無い | 公開されたら `docs/feasibility.md` の出典を更新する |

## 2026-12-16 の本試行（Haiku 5.5、各方式5回）の分析で分かった制約

詳細は `results/analysis/transcript-analysis.md`。15回の結果は、次の条件のまま残す（実験計画の「結果を見て条件を変えない」に従う）。

| ID | 内容 | 影響と扱い |
|---|---|---|
| T1 | 共通の契約（`contract/api-contract.md` 91行目）に、競合の例として「SQLでは SQLSTATE `40001` など」と書いた。これは C（PostgreSQL互換）の挙動で、B の ScalarDB SQL ドライバは実際には `40000`（コード401）を返した | t10-b の初回テストで失敗した5件のうち4件が、これに当たる。46秒で直して 28/28 になった。B にやや不利な条件だったことを、記事の「検証の限界」に書く。次に実験するときは、契約を方式に依存しない書き方にし、別の条件として扱う |
| T2 | WebSearch は許可していたが、この環境（Bedrock）では15回すべてで使えなかった。WebFetch は使えた | 全方式に同じ条件。記事の実験条件に書く |
| T3 | `input_tokens` に、WebFetch の内部で使ったトークン（0.8万〜6.5万）が入っていない | 記事では、上記を含まない値であることを注記する |
| T4 | `repair_count` は「AIがテストを実行した回数 − 1」なので、合格したあとの確認の再実行も数えてしまう | 記事では、再定義した値（直前の実行が不合格だった再実行の数）を使う。15回のうち該当するのは t10-b の1件だけ（`results/analysis/transcript-metrics.csv`） |
| T5 | `error_count` と `acceptance_invocations` は、記録から数え直した値と食い違う | 記事では使わない。または `transcript-metrics.csv` の値を使う |

