# ScalarDB AI Development Benchmark

同じ EC バックエンドを、AI コーディングエージェント（Claude Code）に ScalarDB 3.20 の3つのインターフェースで作らせ、作りやすさを比べる検証用リポジトリです。比べるのは A: Transaction API、B: ScalarDB SQL、C: PostgreSQL 互換インターフェースの3つです。3方式とも同じ ScalarDB Cluster ノード、同じテーブル、同じ受け入れテスト（28件）を使い、違いは「アプリから ScalarDB への接続のしかた」だけにしています。Haiku 5.5 で各方式5回、合計15回試行した結果が `results/` に入っています。

結果の要点（詳しくは [記事の下書き](article/draft.md) の6章）:

- 15回すべてが最終テスト 28/28 と整合性検証に合格した。合格率では3方式の差が出なかった（全員満点の天井効果）。
- 入力トークンの中央値は C が 490,787 で、A（721,655）より 32% 少ない。ただし範囲は重なり、コストの差は約9%に縮む。
- 実装時間の中央値は A 225 秒、B 206 秒、C 205 秒で、差は小さい。

![方式別の入力トークン、実装時間、コード行数（点は1試行、横線は中央値）](results/figures/pilot.png)

初めて読む人は「用語」から「クイックスタート」までを順に読んでください。それより後の章は、必要になったときに開けば足ります。

## 用語

| 用語 | 意味 |
|---|---|
| ScalarDB | 複数の異なるデータベース（ここでは PostgreSQL と MySQL）を束ね、それらにまたがるトランザクションを実行するミドルウェア。Scalar 社の製品 |
| ScalarDB Cluster | ScalarDB をサーバーとして動かす形態。アプリは gRPC などで Cluster に接続する。商用版（Enterprise）で、動かすにはライセンスキーが要る |
| Transaction API（方式A） | Java のメソッド（`Get`、`Insert`、`Update` など）でデータを1件ずつ操作する、ScalarDB 独自の API |
| ScalarDB SQL（方式B） | ScalarDB 独自の SQL 方言。専用の JDBC ドライバで使う |
| PostgreSQL 互換インターフェース（方式C） | ScalarDB 3.20 の新機能。Cluster が PostgreSQL のふりをして接続を受けるので、標準の PostgreSQL ドライバ（pgjdbc）や psql がそのまま使える。PostgreSQL と違う点もある（`docs/feasibility.md`） |
| Consensus Commit | ScalarDB が複数 DB にまたがるトランザクションを実現する仕組み。楽観的な方式なので、競合すると失敗し、アプリが最初からやり直す必要がある |
| 受け入れテスト | `evaluation/` にある共通の JUnit テスト28件。アプリを HTTP で叩き、在庫不足・障害・同時注文・二重送信のときに正しく振る舞うかを確かめる。どの方式にも同じテストを使う |
| 整合性検証 | テストの後で DB を直接読み、在庫の数が合っているかなど6つの条件（I1〜I6）を確かめるツール |
| 試行 | AI に空の雛形を渡して実装させ、最後に受け入れテストを流すまでの1回分。`t01-c` のような ID が付く（数字は実行順、末尾は方式） |
| Claude Code / `claude -p` | Anthropic の AI コーディングエージェントの CLI。`-p` を付けると、対話せずにプロンプトを1つ受け取って最後まで作業する。試行ごとに新しいセッションで動かす |

## 全体の仕組み

```mermaid
flowchart LR
  subgraph host["ホスト（Mac）"]
    agent["claude -p<br/>（試行ごとに新規セッション）"]
    app["AI が作ったアプリ<br/>Spring Boot :18080"]
    tests["受け入れテスト<br/>evaluation/"]
  end
  subgraph compose["Docker Compose（project: sdb-bench）"]
    cluster["ScalarDB Cluster 3.20.2<br/>gRPC :16053 / PG互換 :16432"]
    pg[("PostgreSQL 17<br/>order_db（注文）")]
    my[("MySQL 8.4<br/>inventory_db（在庫）")]
  end
  agent -->|雛形を編集・ビルド| app
  tests -->|HTTP| app
  app -->|"A・B: gRPC / C: PostgreSQL プロトコル"| cluster
  cluster --> pg
  cluster --> my
```

1回の試行は次の順に進みます（`scripts/run-trial.py`）。

1. 方式の雛形（`implementations/`）を、リポジトリの外の作業領域にコピーする
2. 方式別のプロンプト（`prompts/`）を `claude -p` に渡す。AI は作業中に受け入れテストを何度でも実行できる
3. セッションが終わったら、ランナーが最終の受け入れテストと整合性検証を実行する
4. 時間・トークン・テスト結果を `results/trials.csv` に1行追記し、ログとソースを `results/trials/<試行ID>/` に保存する

詳しい構成と DB 設計は `docs/architecture.md` にあります。

## 前提条件

確認した環境は macOS（Apple Silicon、arm64）です。Linux や Intel Mac では試していません（未確認）。

| もの | 版 | 用途 | 確認コマンド |
|---|---|---|---|
| Docker Desktop（Compose v2） | 確認した版: Docker 29.2.1、Compose v5.0.2 | 基盤（Cluster・PostgreSQL・MySQL） | `docker compose version` |
| Java | 21 以上 | 雛形と評価ツールのビルド・実行 | `java -version` |
| Maven | 3.9 以上 | 同上 | `mvn -v` |
| Python | 3.9 以上（確認は 3.14） | 試行ランナー、集計 | `python3 --version` |
| curl、lsof | macOS 標準 | 受け入れテストのスクリプト | |
| Claude Code CLI | 確認は 2.1.348（15試行は 2.1.347） | 試行のみ。スモークテストには不要 | `claude --version` |
| uv | 任意 | 図の作り直しのみ | `uv --version` |

ほかの条件:

- **CPU**: ScalarDB Cluster のイメージは linux/amd64 しか提供されていません。Apple Silicon ではエミュレーションで動くので、Docker Desktop の設定で「Use Rosetta for x86_64/amd64 emulation」を有効にしておくと速くなります。
- **Docker のメモリ**: コンテナの上限の合計は約 3.3GB（Cluster 2GB、MySQL 768MB、PostgreSQL 512MB）です。Docker Desktop には 4GB 以上を割り当ててください。これとは別に、ホスト側でアプリと Maven の JVM が動きます。
- **ディスク**: イメージだけで約 4.7GB（Cluster 1.56GB、Schema Loader 907MB、mysql:8.4 1.1GB、postgres:17 696MB、postgres:17-alpine 430MB）使います。雛形 A・B の `app.jar` は1つ約 240MB です。空きは 15GB 以上を勧めます。
- **ポート**: ホストの `127.0.0.1` の 13306、15432、16053、16432、18080 を使います。
- **ネットワーク**: Cluster は起動時にライセンスをインターネット経由で検証します。初回は Maven の依存とイメージのダウンロードもあります。

`scripts/setup-check.sh` を実行すると、上の条件をまとめて確かめられます（何も変更しません）。

```console
$ scripts/setup-check.sh
== 必須（スモークテスト）
  [OK]   Docker 29.2.1（エンジン: arm64）
  [OK]   Docker のメモリ: 約 14GB
  ...
== ライセンスと設定
  [NG]   config/cluster-license.local.properties が無い（README の「ライセンスキーを置く」を参照）
...
結果: NG の項目を直してください
```

## ライセンスキーを置く

ScalarDB Cluster は、ライセンスキーが無いと起動しません。この検証では、Scalar 社が公開している試用ライセンスを使いました。

1. 公式の試用ライセンスのページ <https://scalardb.scalar-labs.com/ja-jp/docs/latest/scalar-licensing/trial/> を開き、「ScalarDB Enterprise Standard/Premium」の2行（`license_key` と `license_check_cert_pem`）を確認する。
2. 雛形をコピーして、2行の値を貼り付ける。

   ```bash
   cp config/cluster-license.local.properties.example config/cluster-license.local.properties
   # エディタで <PASTE_...> の部分を置き換える
   ```

試用ライセンスは非本番環境での評価目的に限られ、再配布はできません。キーは定期的に更新されます（調査時点の期限は 2027-01-30）。期限が切れたら同じページから取り直してください。試用ライセンスが使えない場合は Scalar 社に問い合わせてください。

`config/cluster-license.local.properties` は `.gitignore` に入っているので、コミットされません。キーの値をドキュメント、プロンプト、Issue に貼らないでください。

## クイックスタート: スモークテストで基盤が動くことを確かめる

スモークテストは、基盤の起動からスキーマの作成、初期データの投入、PG 互換インターフェースへの接続、空の雛形3つへの受け入れテストまでを通しで実行し、最後に基盤を止めます。AI は使わないので、費用はかかりません。

```bash
git clone https://github.com/p-t-a-p-1/scalardb-ai-development-benchmark
cd scalardb-ai-development-benchmark
scripts/setup-check.sh            # 前提条件の確認
# ここで config/cluster-license.local.properties を置く（前の章）
scripts/setup-check.sh            # 「結果: OK」になるまで直す
scripts/smoke-test.sh
```

所要時間は、イメージと Maven の依存がそろった状態で 69〜92 秒でした（2026-12-16、Apple Silicon で2回）。初回はイメージ約 4.7GB と Maven の依存のダウンロードが加わります（初回の時間は計っていません）。

`.env` が無ければ、最初の実行で `.env.example` からコピーされます。中身はローカル専用の DB パスワードと、試行の作業領域の場所です。

成功すると、途中で次のような出力が出て、最後に `smoke test finished` で終わります。

```text
[15:28:22] scalardb-cluster: healthy
...
 PostgreSQL 16.0 (ScalarDB frontend)
...
  order_id  | status | p001_stock
------------+--------+------------
 smoke-0001 | PLACED |         49
...
(I2/I3/I4 違反は想定どおり: smoke 用の注文に明細とリクエスト記録が無いため)
...
[acceptance] build=ok app=started passed=0/28 integrity_tests=0/17 integrity_verifier=True
exit=1
...
smoke test finished
```

`passed=0/28` と `exit=1` は失敗ではありません。雛形は空なので、全件失敗するのが正しい結果です。整合性の違反（I2/I3/I4）も、スモークテストが明細の無い注文をわざと入れるために出ます。

注意点が2つあります。

- スモークテストは `results/smoke/` の記録を上書きします。リポジトリの記録を残したいときは `SMOKE_OUT_DIR=/tmp/sdb-smoke scripts/smoke-test.sh` のように別の場所を指定するか、実行後に `git restore results/smoke` で戻してください。
- 基盤を残して続けて作業したいときは `KEEP_STACK=1 scripts/smoke-test.sh` とし、終わったら `scripts/down.sh` で止めます（未実行）。

## 試行を実行する（費用がかかる）

試行は `claude -p` を呼ぶので、モデルの利用料がかかります。15回の実測では、1回あたり 0.028〜0.051 USD、合計 0.61 USD でした（Haiku 5.5、Bedrock、`claude` が報告した `total_cost_usd`）。モデルを変えると費用は大きく変わります。

### 実測の規模

| 項目 | 15試行の実測（Haiku 5.5） |
|---|---|
| 1回の AI のセッション | 168〜292 秒（約3〜5分） |
| 1回の所要時間（最終テスト込み） | 約3.5〜5分。15回でおよそ1時間 |
| 入力トークン | 1回あたり 38万〜108万（その 86〜92% はキャッシュの読み取り） |
| 出力トークン | 1回あたり 3.4万〜4.6万 |

時間の上限は 60 分に設定しましたが、どの試行も5分以内に終わりました。

### モデルと接続先の指定

モデルは `--model` で指定します。この値は `claude --model` にそのまま渡されます。15試行では Bedrock のモデル ID `global.anthropic.claude-haiku-5-5` を使いました。

`claude` の認証と接続先は、`claude` 自身の通常の設定で決まります。`scripts/run-trial.py` は、実行したシェルの環境変数をそのまま `claude` に引き継ぎ、`BENCH_TRIAL_ID` だけを足します。認証情報を `.env` から読むことはしません。ただし `scripts/run-trials.sh` は `.env` を読み込んで環境変数にしてから `run-trial.py` を呼ぶので、`run-trials.sh` を使う場合に限り `.env` に書いた変数も `claude` に届きます。試行には `--safe-mode` を付けています。`claude --help` によると、このモードでも認証とモデルの選択は通常どおり働きます。ただし `~/.claude/settings.json` の `env` に書いた接続設定がこのモードで効くかは確かめていないので、接続先はシェルの環境変数で指定するのが確実です。

Bedrock を使う場合（15試行と同じ条件。この方法で実行した）:

```bash
export CLAUDE_CODE_USE_BEDROCK=1
export AWS_REGION=ap-northeast-1      # 使うリージョン
# AWS の認証情報（AWS_PROFILE など）も用意しておく
MODEL=global.anthropic.claude-haiku-5-5
```

Anthropic API を使う場合（未実行）:

```bash
unset CLAUDE_CODE_USE_BEDROCK          # ~/.claude/settings.json の env に入っている場合も外しておく
export ANTHROPIC_API_KEY=...           # 値はコミットしない
MODEL=claude-haiku-5-5
```

モデルや接続先を変えた結果は、15試行の結果と同じ条件ではありません。`trials.csv` の `model` 列には、実際に使われたモデル名が記録されます。比べるときは、全試行で同じモデル・同じ接続先・同じ時間上限にそろえてください。

### 1回だけ試す

```bash
scripts/up.sh                                                         # 基盤の起動（未実行。スモークテストの中では実行した）
python3 scripts/run-trial.py --interface c --model "$MODEL" --time-budget-min 60 --dry-run   # 準備だけ。費用はかからない（実行した）
python3 scripts/run-trial.py --interface c --model "$MODEL" --time-budget-min 60             # 本番の1回（未実行）
scripts/down.sh                                                       # 停止（未実行）
```

`--dry-run` は作業領域とプロンプトを用意し、`claude` に渡すコマンドを表示するだけです。作業領域は `.env` の `BENCH_TRIALS_DIR`（既定は `~/sdb-bench-trials`）の下にでき、そのまま残ります。不要になったら消してください。

`--interface` を付けた1回は `a-20261216-153008` のような ID になり、`results/trials.csv` に追記されます。

### 計画どおり全部やり直す（未実行）

`results/` には15試行の結果と、その実行計画（`trial-plan.csv`）がすでに入っています。そのまま `run-trials.sh` を実行しても「計画済みの試行はすべて実施済みです。」と表示されて終わります。やり直すときは、既存の結果を退避してから計画を作り直します。

```bash
mkdir -p ../sdb-bench-prev
mv results/trials.csv results/trial-plan.csv results/trials ../sdb-bench-prev/
python3 scripts/plan-trials.py --reps 5 --seed 20261215     # 同じシードなら15試行と同じ順番になる（実行した）
scripts/up.sh
scripts/run-trials.sh "$MODEL" --time-budget-min 60         # 未実施の行を順に実行（未実行）
scripts/down.sh
```

15試行は `--time-budget-min 60` で実行しました。`run-trial.py` の既定値は 90 なので、同じ条件にしたいときは必ず指定してください。退避の後に `--plan-next --dry-run` で1件目が `t01-c` になること、計画が元のものと一致することは確認しました。

## 結果の見方

| パス | 内容 | 作るもの |
|---|---|---|
| `results/trials.csv` | 1試行1行の集計 | `scripts/run-trial.py` |
| `results/trial-plan.csv` | 試行の実行順と乱数シード | `scripts/plan-trials.py` |
| `results/trials/<試行ID>/` | プロンプト、`claude` の全ログ（`transcript.jsonl`）、AI が流したテストの結果、最終テストの結果、`summary.json`、AI が書いたソース（`workspace-src.tar.gz`） | `scripts/run-trial.py` |
| `results/analysis/` | ログを読み直して数え直した指標（`transcript-metrics.csv`）と、その分析（`transcript-analysis.md`） | `scripts/analyze_transcripts.py` |
| `results/figures/` | 図（`pilot.png`、`pilot.svg`）と方式別の集計表（`pilot-summary.csv`） | `scripts/plot_pilot.py` |
| `results/compatibility.csv`、`results/compat/` | psql、pgjdbc、Spring Data JPA、pg_dump などが PG 互換インターフェースで動くかの確認結果とログ | 手作業（`compat/` のスクリプト） |
| `results/smoke/` | スモークテストのログ | `scripts/smoke-test.sh` |

`trials.csv` の主な列:

| 列 | 意味 |
|---|---|
| `interface` | 方式（`a`、`b`、`c`） |
| `elapsed_seconds` | AI のセッションの長さ（秒）。最終テストの時間は含まない |
| `input_tokens` / `output_tokens` | トークン数。入力はキャッシュの読み書きを含む。WebFetch の内部で使った分は入っていない |
| `first_pass_count` | AI が最初に流したテストの合格数。空欄は「AI が一度もテストを流さなかった」 |
| `final_pass_count` / `test_count` | セッション後の最終テストの合格数 / 全件数（28） |
| `repair_count` | AI がテストを流した回数 − 1。合格後の確認も数えてしまうので、記事では `results/analysis/transcript-metrics.csv` の `repair_count_redefined` を使った |
| `error_count` | ツール呼び出しのエラー数。数え直した値と食い違うため、記事では使っていない |
| `code_lines` | 空行とコメントを除いた Java の行数 |
| `dependencies` | `pom.xml` の直接依存の数 |
| `integrity_pass` | 整合性検証（I1〜I6）の合否 |
| `status` | `completed`、`timeout`、`build_failed` など |

列の定義は `docs/experiment-plan.md`、`summary.json` の形式は `results/schema/trial-summary.schema.json` にあります。

図と分析は、`results/trials.csv` と `results/trials/` から作り直せます（どちらも実行した）。

```bash
uv run --with matplotlib python scripts/plot_pilot.py     # results/figures/ を書き直す
python3 scripts/analyze_transcripts.py                    # results/analysis/transcript-metrics.csv を書き直す
```

`plot_pilot.py` は日本語フォントに macOS のヒラギノを指定しています。ほかの OS では日本語が表示されないことがあります。

## ディレクトリ構成

| パス | 内容 |
|---|---|
| `IMPLEMENTATION_PROMPT.md` | このプロジェクトを作るときの仕様 |
| `docs/` | 公式情報の調査（`feasibility.md`）、要件（`requirements.md`）、構成（`architecture.md`）、検証計画（`experiment-plan.md`）、制約と未解決事項（`constraints-and-open-issues.md`） |
| `contract/` | REST API の契約（`api-contract.md`、`openapi.yaml`） |
| `schema/schema.json` | テーブル定義（Schema Loader 用） |
| `datasets/seed.json` | 架空の初期データ |
| `evaluation/` | 受け入れテスト（JUnit）と評価ツール（初期データ投入、整合性検証） |
| `implementations/{a,b,c}-*/` | AI に渡す空の雛形（ビルド定義、依存、接続設定） |
| `examples/{a,b,c}-*/` | AI が書いた実装の例（方式ごとに 1 試行、[`examples/README.md`](examples/README.md)） |
| `prompts/` | AI に渡すプロンプト（共通要件と方式別） |
| `config/` | Cluster ノードの設定、クライアントの設定、ライセンスの雛形 |
| `compat/` | ツール・ライブラリの互換性を確かめたスクリプト |
| `scripts/` | 下の表 |
| `results/` | 実測の結果（前の章） |
| `article/` | 記事の下書き（`draft.md`）、構成、事実確認の記録 |

| スクリプト | 内容 |
|---|---|
| `setup-check.sh` | 前提条件の確認 |
| `smoke-test.sh` | スモークテスト（基盤の起動から停止まで） |
| `up.sh` / `down.sh` | 基盤の起動（スキーマ作成まで）/ 停止。`down.sh -v` でデータも消す |
| `init-schema.sh` | Schema Loader でテーブルを作る（`up.sh` が呼ぶ） |
| `reset-data.sh` | 業務テーブルを空にして初期データを入れる |
| `run-acceptance.sh <実装のディレクトリ>` | ビルド、初期データ投入、起動、受け入れテスト、整合性検証 |
| `verify-integrity.sh` | 整合性検証だけを実行する |
| `psql.sh [名前空間]` | PG 互換インターフェースに psql で接続する（コンテナ版の psql を使う） |
| `plan-trials.py` / `run-trial.py` / `run-trials.sh` | 試行の計画 / 1回の実行 / 計画の残りを順に実行 |
| `plot_pilot.py` / `analyze_transcripts.py` | 図の作成 / ログの分析 |
| `export-public.sh` | 公開用のコピーを作る（作者用。秘密情報とローカルのパスを除く） |

## よくあるトラブル

### `exec format error` で PostgreSQL や MySQL が起動しない

作者の環境では、ディスクが満杯になった後にイメージの中身が壊れ、`exec /usr/local/bin/docker-entrypoint.sh: exec format error` が出ました（`results/smoke/README.md`）。ディスクを空け、`docker image rm postgres:17 mysql:8.4` で消してから取り直すと直りました。Linux の arm64 マシンで Cluster のイメージを動かした場合にも同じエラーが出る可能性があります（未確認）。その場合は amd64 のエミュレーション（QEMU / binfmt）を用意してください。

### ディスクが満杯になり Docker が止まる

作者の環境で実際に起きました。イメージの取得中に `input/output error` が出て、Docker Desktop のエンジンが止まりました。`docker system df` で使用量を見て、`docker system prune` などで空けてください。雛形 A・B の `app.jar` は1つ約 240MB あり、試行のたびに作業領域にできます。`run-trial.py` は終了時に作業領域を消しますが、`--dry-run` や `--keep-workspace` の作業領域は残ります。

### Cluster の起動が遅い、`timeout` で止まる

Apple Silicon では Cluster をエミュレーションで動かすので、起動に数分かかることがあります。`up.sh` は最大 7.5 分（5秒×90回）待ちます。Rosetta の設定を有効にし、ほかの重いコンテナを止めてください。

### ポートが使われている

`scripts/setup-check.sh` が使用中のポートを表示します。`lsof -nP -iTCP:16432 -sTCP:LISTEN` で、どのプロセスが使っているかを確かめられます。ポート 18080 については、`run-acceptance.sh` が実行のたびに、そのポートで待ち受けている既存のプロセスを止めます。18080 でほかのアプリを動かしているときは、`BENCH_APP_PORT` で別のポートを指定してください（未確認）。

### ライセンスのエラー

`up.sh` は、ライセンスファイルが無いときと `<PASTE_` が残っているときに止まります。キーの期限切れや貼り間違いで Cluster が `unhealthy` になった場合は、`up.sh` が Cluster のログの末尾80行を表示します（この場合の表示は未確認）。ライセンスの検証にはインターネット接続が要ります。

### Docker のメモリ不足

Cluster のコンテナには 2GB の上限を付けています。Docker Desktop に割り当てたメモリが少ないと、Cluster が起動しなかったり途中で落ちたりします。4GB 以上を割り当ててください（不足時の症状は未確認）。

### `claude` が見つからない

スモークテストには不要です。試行を実行するときに要ります。`run-trial.py --dry-run` は `claude` が無くても動きます。

## 検証の限界

- 方式ごとに5試行、モデルは Haiku 5.5、エージェントは Claude Code だけです。ほかのモデルや課題には一般化できません。
- 全試行が合格したので、合格率では方式を区別できませんでした。
- API 契約の記述に、B にやや不利な箇所がありました（T1）。
- Cluster をエミュレーションで動かしたので、性能は比べていません。

ほかの限界は `docs/constraints-and-open-issues.md` と記事の下書きの「検証の限界」にまとめてあります。

## 関連

- 記事の下書き: [article/draft.md](article/draft.md)
- ScalarDB: <https://github.com/scalar-labs/scalardb>
- ScalarDB PostgreSQL Frontend: <https://github.com/scalar-labs/scalardb-postgres-frontend>
- ScalarDB 3.20 のプレスリリース: <https://prtimes.jp/main/html/rd/p/000000083.000037795.html>

## ライセンス

このリポジトリのコードと文書は MIT License で公開しています（[LICENSE](LICENSE)）。ScalarDB Cluster のイメージと試用ライセンスは Scalar 社の利用条件に従います。データはすべて架空です。
