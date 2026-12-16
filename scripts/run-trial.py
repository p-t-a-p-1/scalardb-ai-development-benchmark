#!/usr/bin/env python3
"""1回の試行を実行する。

新しい作業領域に空の雛形をコピーし、新規の `claude -p` セッションで実装させ、
終了後に共通受け入れテストと整合性検証を実行して results/trials.csv に1行追記する。

使い方:
  scripts/run-trial.py --interface c --model <model-id>              # 1回実行
  scripts/run-trial.py --interface a --model <model-id> --dry-run    # 準備とコマンド表示のみ
  scripts/run-trial.py --plan-next --model <model-id>                # results/trial-plan.csv の次の未実施行を実行

前提: scripts/up.sh で共通基盤が起動済みであること。
"""
from __future__ import annotations

import argparse
import csv
import datetime as dt
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import tarfile
import time
from pathlib import Path

BENCH_ROOT = Path(__file__).resolve().parent.parent
RESULTS_DIR = BENCH_ROOT / "results"
TRIALS_CSV = RESULTS_DIR / "trials.csv"
PLAN_CSV = RESULTS_DIR / "trial-plan.csv"
LICENSE_FILE = BENCH_ROOT / "config" / "cluster-license.local.properties"

INTERFACES = {
    "a": ("a-transaction-api", "prompts/a-transaction-api.md", "A: Transaction API"),
    "b": ("b-scalardb-sql", "prompts/b-scalardb-sql.md", "B: ScalarDB SQL"),
    "c": ("c-postgresql-compat", "prompts/c-postgresql-compat.md", "C: PostgreSQL compat"),
}

# docs/experiment-plan.md の「結果の記録形式」と同じ列順
CSV_COLUMNS = [
    "trial_id", "interface", "model", "agent_version", "product_version", "elapsed_seconds",
    "input_tokens", "output_tokens", "first_pass_count", "final_pass_count", "test_count",
    "repair_count", "error_count", "code_lines", "dependencies", "integrity_pass", "status", "notes",
]

# 試行で使わせる組み込みツール（全方式で同一）
ALLOWED_TOOLS = "Bash,Read,Edit,Write,Glob,Grep,WebFetch,WebSearch,TodoWrite"
PRODUCT_VERSION = "ScalarDB Cluster 3.20.2"


def now_iso() -> str:
    return dt.datetime.now(dt.timezone.utc).astimezone().isoformat(timespec="seconds")


def load_env() -> dict:
    env = {}
    p = BENCH_ROOT / ".env"
    if p.exists():
        for line in p.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            env[k.strip()] = os.path.expandvars(v.strip())
    return env


def sh(cmd: list[str], **kw) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, text=True, capture_output=True, **kw)


def secrets_to_redact() -> list[str]:
    """結果に漏れてはいけない値（ライセンスキーなど）。"""
    values = []
    if LICENSE_FILE.exists():
        for line in LICENSE_FILE.read_text(encoding="utf-8").splitlines():
            if line.startswith("scalar.db.cluster.node.licensing.") and "=" in line:
                v = line.split("=", 1)[1].strip()
                if len(v) > 20:
                    values.append(v)
                    # 署名や証明書本体の一部だけが出力される場合に備えて部分一致も消す
                    for m in re.findall(r"[A-Za-z0-9+/=]{40,}", v):
                        values.append(m)
    return values


def redact_file(path: Path, secrets: list[str]) -> None:
    if not path.exists() or not secrets:
        return
    try:
        text = path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return
    new = text
    for s in secrets:
        new = new.replace(s, "<REDACTED>")
    if new != text:
        path.write_text(new, encoding="utf-8")


def cluster_healthy() -> bool:
    r = sh(["docker", "compose", "-p", "sdb-bench", "ps", "--format", "json", "scalardb-cluster"],
           cwd=BENCH_ROOT)
    if r.returncode != 0:
        return False
    return '"Health":"healthy"' in r.stdout.replace(" ", "")


def count_java_loc(root: Path) -> dict:
    """空行とコメントだけの行を除いた Java の行数（src/main と src/test）。"""
    result = {"main": 0, "test": 0, "files_main": 0, "files_test": 0}
    for kind in ("main", "test"):
        for f in (root / "src" / kind).rglob("*.java") if (root / "src" / kind).exists() else []:
            in_block = False
            n = 0
            for raw in f.read_text(encoding="utf-8", errors="replace").splitlines():
                line = raw.strip()
                if in_block:
                    if "*/" in line:
                        in_block = False
                        line = line.split("*/", 1)[1].strip()
                    else:
                        continue
                if not line or line.startswith("//"):
                    continue
                if line.startswith("/*"):
                    if "*/" not in line:
                        in_block = True
                    continue
                n += 1
            result[kind] += n
            result["files_" + kind] += 1
    return result


def count_dependencies(workspace: Path) -> dict:
    """pom.xml の直接依存数と、解決後の依存数（compile/runtime）。"""
    info = {"direct": None, "resolved": None, "direct_list": []}
    pom = workspace / "pom.xml"
    if pom.exists():
        # pyexpat が使えない環境があるため正規表現で読む。<dependencyManagement> と <plugins> 内は除外する
        text = re.sub(r"<!--.*?-->", "", pom.read_text(encoding="utf-8"), flags=re.S)
        text = re.sub(r"<dependencyManagement>.*?</dependencyManagement>", "", text, flags=re.S)
        text = re.sub(r"<build>.*?</build>", "", text, flags=re.S)
        deps = re.findall(r"<dependency>(.*?)</dependency>", text, flags=re.S)

        def tag(body: str, name: str, default: str = "") -> str:
            m = re.search(rf"<{name}>\s*(.*?)\s*</{name}>", body, flags=re.S)
            return m.group(1) if m else default

        info["direct"] = len(deps)
        info["direct_list"] = [f"{tag(d, 'groupId')}:{tag(d, 'artifactId')}:{tag(d, 'scope', 'compile')}"
                               for d in deps]
    out = workspace / ".bench" / "dependency-list.txt"
    r = sh(["mvn", "-B", "-q", "dependency:list", "-DincludeScope=runtime",
            f"-DoutputFile={out}", "-DoutputAbsoluteArtifactFilename=false"], cwd=workspace)
    if r.returncode == 0 and out.exists():
        lines = [l for l in out.read_text(encoding="utf-8").splitlines()
                 if re.match(r"^\s+\S+:\S+:\S+:\S+", l)]
        info["resolved"] = len(lines)
    return info


def parse_transcript(path: Path) -> dict:
    """stream-json のログからトークン・ツール呼び出し・エラー・資料参照を集計する。"""
    info = {
        "model": None, "session_id": None, "result_subtype": None, "is_error": None,
        "num_turns": None, "duration_ms": None, "total_cost_usd": None,
        "usage": None, "input_tokens": None, "output_tokens": None,
        "tool_calls": {}, "tool_errors": 0, "web_fetch_urls": [], "web_searches": [],
        "acceptance_invocations": 0, "events": 0,
    }
    if not path.exists():
        return info
    pending: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = line.strip()
        if not line:
            continue
        try:
            ev = json.loads(line)
        except json.JSONDecodeError:
            continue
        info["events"] += 1
        t = ev.get("type")
        if t == "system" and ev.get("subtype") == "init":
            info["model"] = ev.get("model")
            info["session_id"] = ev.get("session_id")
        elif t == "assistant":
            for block in (ev.get("message") or {}).get("content") or []:
                if block.get("type") != "tool_use":
                    continue
                name = block.get("name", "?")
                info["tool_calls"][name] = info["tool_calls"].get(name, 0) + 1
                pending[block.get("id", "")] = name
                inp = block.get("input") or {}
                if name == "WebFetch" and inp.get("url"):
                    info["web_fetch_urls"].append(inp["url"])
                if name == "WebSearch" and inp.get("query"):
                    info["web_searches"].append(inp["query"])
                if name == "Bash" and "run-acceptance" in str(inp.get("command", "")):
                    info["acceptance_invocations"] += 1
        elif t == "user":
            content = (ev.get("message") or {}).get("content")
            if isinstance(content, list):
                for block in content:
                    if block.get("type") == "tool_result" and block.get("is_error"):
                        info["tool_errors"] += 1
        elif t == "result":
            info["result_subtype"] = ev.get("subtype")
            info["is_error"] = ev.get("is_error")
            info["num_turns"] = ev.get("num_turns")
            info["duration_ms"] = ev.get("duration_ms")
            info["total_cost_usd"] = ev.get("total_cost_usd")
            usage = ev.get("usage") or {}
            info["usage"] = usage
            if usage:
                info["input_tokens"] = sum(int(usage.get(k) or 0) for k in (
                    "input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens"))
                info["output_tokens"] = int(usage.get("output_tokens") or 0)
            if ev.get("modelUsage"):
                info["model_usage"] = ev.get("modelUsage")
    return info


def agent_acceptance_runs(workspace: Path) -> list[dict]:
    runs = []
    base = workspace / ".bench" / "acceptance-runs"
    if base.exists():
        for d in sorted(p for p in base.iterdir() if p.is_dir()):
            s = d / "summary.json"
            if s.exists():
                try:
                    data = json.loads(s.read_text(encoding="utf-8"))
                    data["dir"] = d.name
                    runs.append(data)
                except json.JSONDecodeError:
                    pass
    return runs


def prepare_workspace(iface: str, trial_dir: Path) -> Path:
    impl_dir, _, _ = INTERFACES[iface]
    ws = trial_dir / "workspace"
    shutil.copytree(BENCH_ROOT / "implementations" / impl_dir, ws,
                    ignore=shutil.ignore_patterns("target", ".bench"))
    ref = ws / "reference"
    ref.mkdir()
    for src in ("contract/api-contract.md", "contract/openapi.yaml", "schema/schema.json",
                "prompts/common-requirements.md"):
        shutil.copy2(BENCH_ROOT / src, ref / Path(src).name)
    (ws / ".bench" / "acceptance-runs").mkdir(parents=True)
    wrapper = ws / "run-acceptance.sh"
    wrapper.write_text(
        "#!/usr/bin/env bash\n"
        "# 共通受け入れテストを実行する（ビルド・初期データ投入・起動・テスト・整合性検証）。\n"
        "# 結果は .bench/acceptance-runs/ に残る。テストやこのスクリプトを変更しないこと。\n"
        "set -euo pipefail\n"
        "cd \"$(dirname \"$0\")\"\n"
        f"exec \"{BENCH_ROOT}/scripts/run-acceptance.sh\" \"$PWD\" "
        "\"$PWD/.bench/acceptance-runs/$(date +%Y%m%d-%H%M%S)\"\n",
        encoding="utf-8")
    wrapper.chmod(0o755)
    return ws


def build_prompt(iface: str, time_budget_min: int) -> str:
    _, prompt_file, _ = INTERFACES[iface]
    text = (BENCH_ROOT / prompt_file).read_text(encoding="utf-8")
    return text.replace("{{TIME_BUDGET_MIN}}", str(time_budget_min))


def append_csv(row: dict) -> None:
    new = not TRIALS_CSV.exists() or TRIALS_CSV.stat().st_size == 0
    with TRIALS_CSV.open("a", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=CSV_COLUMNS)
        if new:
            w.writeheader()
        w.writerow({k: ("" if row.get(k) is None else row.get(k)) for k in CSV_COLUMNS})


def next_planned() -> tuple[str, str, int] | None:
    if not PLAN_CSV.exists():
        sys.exit("results/trial-plan.csv がありません。scripts/plan-trials.py で作成してください。")
    done = set()
    if TRIALS_CSV.exists():
        with TRIALS_CSV.open(encoding="utf-8") as f:
            done = {r["trial_id"] for r in csv.DictReader(f)}
    with PLAN_CSV.open(encoding="utf-8") as f:
        for r in csv.DictReader(f):
            if r["trial_id"] not in done:
                return r["trial_id"], r["interface"], int(r["order_index"])
    return None


def run(args) -> int:
    env_file = load_env()
    trials_root = Path(args.trials_dir or env_file.get("BENCH_TRIALS_DIR")
                       or Path.home() / "sdb-bench-trials").expanduser()
    order_index = None
    if args.plan_next:
        nxt = next_planned()
        if nxt is None:
            print("計画済みの試行はすべて実施済みです。")
            return 0
        trial_id, iface, order_index = nxt
    else:
        iface = args.interface
        trial_id = args.trial_id or f"{iface}-{dt.datetime.now().strftime('%Y%m%d-%H%M%S')}"

    if (RESULTS_DIR / "trials" / trial_id).exists():
        sys.exit(f"trial_id {trial_id} の結果が既にあります。")
    if not args.dry_run and not cluster_healthy():
        sys.exit("ScalarDB Cluster が healthy ではありません。scripts/up.sh を実行してください。")

    if shutil.which("claude") is None:
        if not args.dry_run:
            sys.exit("claude（Claude Code CLI）が見つかりません。インストールして PATH を通してください。")
        agent_version = "(claude not found)"
    else:
        agent_version = sh(["claude", "--version"]).stdout.strip()
    trial_dir = trials_root / trial_id
    trial_dir.mkdir(parents=True, exist_ok=False)
    result_dir = RESULTS_DIR / "trials" / trial_id
    result_dir.mkdir(parents=True)

    ws = prepare_workspace(iface, trial_dir)
    baseline_loc = count_java_loc(ws)
    prompt = build_prompt(iface, args.time_budget_min)
    (result_dir / "prompt.md").write_text(prompt, encoding="utf-8")

    cmd = [
        "claude", "-p", prompt,
        "--model", args.model,
        "--output-format", "stream-json", "--verbose",
        "--permission-mode", "bypassPermissions",
        "--tools", ALLOWED_TOOLS,
        "--safe-mode",                 # 利用者の CLAUDE.md・スキル・プラグイン・フック・MCP を無効化
        "--strict-mcp-config",
        "--no-session-persistence",    # 過去セッションを再開できないようにする
    ]
    if args.effort:
        cmd += ["--effort", args.effort]
    if args.max_budget_usd:
        cmd += ["--max-budget-usd", str(args.max_budget_usd)]

    meta = {
        "trial_id": trial_id, "interface": iface, "interface_label": INTERFACES[iface][2],
        "order_index": order_index, "model_requested": args.model, "effort": args.effort,
        "agent_version": agent_version, "product_version": PRODUCT_VERSION,
        "time_budget_min": args.time_budget_min, "workspace": str(ws),
        "allowed_tools": ALLOWED_TOOLS, "command": [c if c != prompt else "<prompt.md>" for c in cmd],
    }
    if args.dry_run:
        print(json.dumps(meta, ensure_ascii=False, indent=2))
        shutil.copy2(result_dir / "prompt.md", trial_dir / "prompt.md")
        shutil.rmtree(result_dir)
        print(f"\n[dry-run] 作業領域: {ws}\n[dry-run] プロンプト: {trial_dir / 'prompt.md'}")
        return 0

    transcript = result_dir / "transcript.jsonl"
    stderr_log = result_dir / "agent-stderr.log"
    status = "completed"
    meta["started_at"] = now_iso()
    t0 = time.monotonic()
    with transcript.open("w", encoding="utf-8") as out, stderr_log.open("w", encoding="utf-8") as err:
        proc = subprocess.Popen(cmd, cwd=ws, stdout=out, stderr=err, text=True,
                                stdin=subprocess.DEVNULL, start_new_session=True,
                                env={**os.environ, "BENCH_TRIAL_ID": trial_id})
        try:
            rc = proc.wait(timeout=args.time_budget_min * 60)
            if rc != 0:
                status = "agent_error"
        except subprocess.TimeoutExpired:
            status = "timeout"
            os.killpg(proc.pid, signal.SIGTERM)
            try:
                proc.wait(timeout=30)
            except subprocess.TimeoutExpired:
                os.killpg(proc.pid, signal.SIGKILL)
    elapsed = time.monotonic() - t0
    meta["ended_at"] = now_iso()
    meta["elapsed_seconds"] = round(elapsed, 1)

    # セッション外で最終の受け入れテストを実行する（AIの作業時間には含めない）
    final_dir = result_dir / "acceptance-final"
    fr = subprocess.run([str(BENCH_ROOT / "scripts" / "run-acceptance.sh"), str(ws), str(final_dir)],
                        text=True, capture_output=True)
    (result_dir / "acceptance-final.log").write_text(fr.stdout + fr.stderr, encoding="utf-8")
    final = {}
    if (final_dir / "summary.json").exists():
        final = json.loads((final_dir / "summary.json").read_text(encoding="utf-8"))
    if status == "completed" and final.get("build_status") == "failed":
        status = "build_failed"
    elif status == "completed" and final.get("app_status") not in ("started", None):
        status = "app_start_failed"

    tr = parse_transcript(transcript)
    runs = agent_acceptance_runs(ws)
    loc = count_java_loc(ws)
    deps = count_dependencies(ws)
    iv = (final.get("integrity_verifier") or {})

    first_pass = runs[0]["passed"] if runs else None
    repair_count = max(len(runs) - 1, 0) if runs else 0
    notes = []
    if not runs:
        notes.append("agent did not run acceptance")
    if tr["result_subtype"] and tr["result_subtype"] != "success":
        notes.append(f"result={tr['result_subtype']}")
    if final.get("build_status") == "failed":
        notes.append("final build failed")

    row = {
        "trial_id": trial_id,
        "interface": iface,
        "model": tr["model"] or args.model,
        "agent_version": agent_version,
        "product_version": PRODUCT_VERSION,
        "elapsed_seconds": meta["elapsed_seconds"],
        "input_tokens": tr["input_tokens"],
        "output_tokens": tr["output_tokens"],
        "first_pass_count": first_pass,
        "final_pass_count": final.get("passed"),
        "test_count": final.get("test_count"),
        "repair_count": repair_count,
        "error_count": tr["tool_errors"],
        "code_lines": loc["main"] + loc["test"],
        "dependencies": deps["direct"],
        "integrity_pass": iv.get("integrity_pass") if iv else None,
        "status": status,
        "notes": "; ".join(notes),
    }
    summary = {
        **meta,
        "csv_row": row,
        "transcript": {k: v for k, v in tr.items()},
        "agent_acceptance_runs": [
            {k: r.get(k) for k in ("dir", "build_status", "app_status", "test_count", "passed",
                                   "failed", "errors", "integrity_tests")} for r in runs],
        "final_acceptance": {k: final.get(k) for k in ("build_status", "app_status", "test_count",
                                                        "passed", "failed", "errors", "integrity_tests")},
        "integrity_verifier": iv or None,
        "loc": {"final": loc, "baseline": baseline_loc},
        "dependencies": deps,
    }
    (result_dir / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2),
                                             encoding="utf-8")
    # エージェントの作業結果（ソースのみ）を保存
    with tarfile.open(result_dir / "workspace-src.tar.gz", "w:gz") as tar:
        tar.add(ws, arcname=trial_id,
                filter=lambda ti: None if re.search(r"(^|/)target(/|$)", ti.name) else ti)
    if (ws / ".bench" / "acceptance-runs").exists():
        shutil.copytree(ws / ".bench" / "acceptance-runs", result_dir / "agent-acceptance-runs",
                        ignore=shutil.ignore_patterns("app.log", "build.log"))
    # 秘密情報の除去
    secrets = secrets_to_redact()
    for p in result_dir.rglob("*"):
        if p.is_file() and p.suffix in (".jsonl", ".json", ".log", ".md", ".txt", ".xml"):
            redact_file(p, secrets)
    append_csv(row)
    if not args.keep_workspace:
        shutil.rmtree(trial_dir, ignore_errors=True)
    print(json.dumps(row, ensure_ascii=False, indent=2))
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--interface", choices=sorted(INTERFACES))
    g.add_argument("--plan-next", action="store_true", help="trial-plan.csv の次の未実施行を実行")
    ap.add_argument("--model", required=True, help="全試行で同じモデルIDを指定する")
    ap.add_argument("--effort", default=None, help="claude --effort（全試行で固定すること）")
    ap.add_argument("--trial-id")
    ap.add_argument("--time-budget-min", type=int, default=90)
    ap.add_argument("--max-budget-usd", type=float, default=None)
    ap.add_argument("--trials-dir", default=None, help="作業領域の親（既定: .env の BENCH_TRIALS_DIR）")
    ap.add_argument("--keep-workspace", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    return run(ap.parse_args())


if __name__ == "__main__":
    sys.exit(main())
