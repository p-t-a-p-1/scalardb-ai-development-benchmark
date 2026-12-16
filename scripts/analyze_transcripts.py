#!/usr/bin/env python3
"""試行ログ（stream-json）とソースを読み、試行ごとの指標を results/analysis/transcript-metrics.csv に書く。

入力は読むだけで変更しない:
  results/trials.csv
  results/trials/<id>/transcript.jsonl, summary.json, agent-acceptance-runs/, workspace-src.tar.gz

使い方:
  python3 scripts/analyze_transcripts.py            # CSV を書き、集計表を標準出力に出す

標準ライブラリだけを使う。ソースの tar.gz は一時ディレクトリに展開し、終了時に削除する。

トークンの内訳の考え方:
  ログの assistant メッセージ（API 呼び出し1回）ごとの usage を見ると、プロンプトキャッシュは
  前回までの文脈をそのまま読み直している（cache_read_i = 前回までの文脈）。したがって
    input_tokens 合計 = ctx_0 × N + Σ_{j≥1} cc_j × (N − j) + Σ_j fresh_j
  （cc_j = j 回目の呼び出しで新たにキャッシュに書かれた文脈 = cache_creation_input_tokens、
    fresh_j = キャッシュされない input_tokens（毎回2トークン程度）、ctx_0 = 1回目の文脈全体、
    N = API 呼び出し回数）が厳密に成り立つ。cc_j は直前の呼び出しの出力（コードなど）と
  ツール結果の和なので、区間内の要素の文字数で按分して分類別に割り当てる（按分は推定）。
"""
from __future__ import annotations

import csv
import json
import re
import statistics
import sys
import tarfile
import tempfile
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TRIALS_DIR = ROOT / "results" / "trials"
TRIALS_CSV = ROOT / "results" / "trials.csv"
OUT_DIR = ROOT / "results" / "analysis"
OUT_CSV = OUT_DIR / "transcript-metrics.csv"

LOCAL_DOCS = ["reference/common-requirements.md", "reference/api-contract.md",
              "reference/openapi.yaml", "reference/schema.json", "README.md"]
CATEGORIES = ["system_prompt", "spec_read", "web_doc", "sdk_inspect", "code_gen", "build",
              "acceptance", "log_inspect", "env_check", "assistant_text", "thinking", "other"]

RE_ACCEPT = re.compile(r"(^|[;&|(]\s*|\btimeout\s+\d+\s+)\./run-acceptance\.sh")
RE_SDK = re.compile(r"\bjavap\b|\bunzip\b|\bjar\s+t|dependency:copy-dependencies|"
                    r"dependency:build-classpath|Probe\.java")
RE_FILE_WRITE = re.compile(r"cat\s+>\s*\S+\s*<<|\bsed\s+-i\b|python3\s+-\s*<<")
RE_BUILD = re.compile(r"\bmvn\b[^\n]*\bpackage\b")
RE_LOG = re.compile(r"\.bench/acceptance-runs|/tmp/\S*\.log|acceptance-runs")
RE_ENV = re.compile(r"java\s+-version|mvn\s+-(v|version)\b|\bnc\s+-z|\bwhich\b|\bcurl\b|"
                    r"dependency:(get|resolve)|\.m2/repository")
RE_SPEC = re.compile(r"\b(cat|ls|find|head|sed\s+-n|tail|pwd)\b")
RE_OUTSIDE = re.compile(r"\.m2/repository|/tmp/\S*deps|/tmp/probe|javap")
RE_DBCODE = re.compile(r"DB-[A-Z]+-\d{5}")
RE_COMPILE_ERR = re.compile(r"\[ERROR\] (/\S+\.java):\[(\d+),(\d+)\] ([^\n\[]*)(?:\s+シンボル:\s+([^\n\[]*))?"
                            r"(?:\s+場所:\s+([^\n\[]*))?")


def result_text(block: dict) -> str:
    c = block.get("content")
    if isinstance(c, list):
        return " ".join(x.get("text", "") for x in c if isinstance(x, dict))
    return c or ""


def classify_bash(cmd: str) -> str:
    if RE_ACCEPT.search(cmd):
        return "acceptance"
    if RE_SDK.search(cmd):
        return "sdk_inspect"
    if RE_FILE_WRITE.search(cmd):
        return "code_gen"
    if RE_BUILD.search(cmd):
        return "build"
    if re.search(r"\brm\s+-", cmd) and not RE_SPEC.search(cmd.split("rm", 1)[0]):
        return "other"
    if RE_LOG.search(cmd):
        return "log_inspect"
    if any(d.split("/")[-1] in cmd for d in LOCAL_DOCS) or re.search(r"\bcat\b|\bfind\b", cmd):
        return "spec_read"
    if RE_ENV.search(cmd):
        return "env_check"
    if RE_SPEC.search(cmd):
        return "spec_read"
    return "other"


def classify_tool(name: str, inp: dict) -> str:
    if name == "Bash":
        return classify_bash(inp.get("command", ""))
    if name in ("WebFetch", "WebSearch"):
        return "web_doc"
    if name in ("Write", "Edit"):
        return "code_gen"
    if name in ("Read", "Grep", "Glob"):
        p = str(inp.get("file_path") or inp.get("path") or "")
        return "code_gen" if "/src/main/java/" in p and "Application.java" not in p else "spec_read"
    return "other"


def parse_transcript(path: Path) -> dict:
    events = [json.loads(l) for l in path.read_text(encoding="utf-8").splitlines() if l.strip()]
    init = next((e for e in events if e.get("type") == "system" and e.get("subtype") == "init"), {})
    result = next((e for e in reversed(events) if e.get("type") == "result"), {})

    # API 呼び出し（message.id）ごとに usage と内容をまとめる。ツール結果は直後の区間に入る。
    calls: list[dict] = []
    by_id: dict[str, dict] = {}
    tool_meta: dict[str, dict] = {}  # tool_use_id -> {name, cat, input}
    segment_items: list[tuple[str, int]] = []  # (category, chars) for current segment
    for e in events:
        t = e.get("type")
        if t == "assistant":
            m = e["message"]
            mid = m["id"]
            if mid not in by_id:
                # 新しい呼び出し: これまでに溜まった区間（前回出力 + ツール結果）がこの呼び出しの new 分
                call = {"id": mid, "usage": {}, "segment": segment_items, "blocks": []}
                segment_items = []
                by_id[mid] = call
                calls.append(call)
            call = by_id[mid]
            call["usage"] = m.get("usage") or call["usage"]
            for b in m.get("content") or []:
                call["blocks"].append(b)
                if b.get("type") == "text":
                    segment_items.append(("assistant_text", len(b.get("text", ""))))
                elif b.get("type") == "tool_use":
                    cat = classify_tool(b["name"], b.get("input") or {})
                    tool_meta[b["id"]] = {"name": b["name"], "cat": cat, "input": b.get("input") or {}}
                    segment_items.append((cat, len(json.dumps(b.get("input"), ensure_ascii=False))))
        elif t == "user":
            content = (e.get("message") or {}).get("content")
            if isinstance(content, list):
                for b in content:
                    if b.get("type") == "tool_result":
                        meta = tool_meta.get(b.get("tool_use_id"), {"cat": "other"})
                        txt = result_text(b)
                        meta["result"] = txt
                        meta["is_error"] = bool(b.get("is_error"))
                        segment_items.append((meta["cat"], len(txt)))
    return {"init": init, "result": result, "calls": calls, "tools": tool_meta,
            "tool_order": list(tool_meta.keys())}


def token_attribution(calls: list[dict]) -> tuple[dict, dict, float]:
    """new_j × (N − j) を分類別に割り当てる。

    思考ブロック（thinking）はログ上で中身が空（署名のみ）だが、文脈には残る。そこで試行ごとに
    「見える文字数 / 新規トークン」の中央値 r を求め、区間の見える内容を chars / r トークンと見積もる。
    new_j がそれを上回る分を thinking（推定）に、下回る場合は見える内容を new_j に合わせて縮める。
    """
    n = len(calls)
    tok = defaultdict(float)
    chars = defaultdict(int)
    ratios = []
    for j, c in enumerate(calls[1:], start=1):
        u = c["usage"]
        new = int(u.get("input_tokens") or 0) + int(u.get("cache_creation_input_tokens") or 0)
        ch = sum(x for _, x in c["segment"])
        if new and ch:
            ratios.append(ch / new)
    r = statistics.median(ratios) if ratios else 1.0
    for j, c in enumerate(calls):
        u = c["usage"]
        new = int(u.get("input_tokens") or 0) + int(u.get("cache_creation_input_tokens") or 0)
        weight = n - j
        fresh = int(u.get("input_tokens") or 0)  # キャッシュされない末尾の数トークン。読み直されないので1回だけ数える
        tok["other"] += fresh
        new -= fresh
        if j == 0:
            # 1回目の文脈（システムプロンプト・ツール定義・指示）。直前の試行のキャッシュから読まれることがあるので
            # cache_read も含める。
            tok["system_prompt"] += (new + int(u.get("cache_read_input_tokens") or 0)) * weight
            continue
        seg = [(cat, ch) for cat, ch in c["segment"] if ch > 0]
        total = sum(ch for _, ch in seg)
        if not total:
            tok["thinking"] += new * weight
            continue
        visible = min(new, total / r)
        tok["thinking"] += (new - visible) * weight
        for cat, ch in seg:
            chars[cat] += ch
            tok[cat] += visible * weight * ch / total
    return tok, chars, r


def agent_runs(trial_dir: Path) -> list[dict]:
    runs = []
    base = trial_dir / "agent-acceptance-runs"
    for d in sorted(p for p in base.iterdir() if p.is_dir()) if base.exists() else []:
        s = d / "summary.json"
        if s.exists():
            data = json.loads(s.read_text(encoding="utf-8"))
            data["dir"] = d.name
            runs.append(data)
    return runs


def run_failed(r: dict) -> bool:
    return (r.get("build_status") != "ok" or r.get("app_status") != "started"
            or int(r.get("failed") or 0) > 0 or int(r.get("errors") or 0) > 0
            or int(r.get("passed") or 0) < int(r.get("test_count") or 0))


def analyze_source(tar_path: Path, tmp: Path, trial_id: str) -> dict:
    dest = tmp / trial_id
    dest.mkdir()
    with tarfile.open(tar_path) as tf:
        tf.extractall(dest, filter="data")
    java = [p for p in dest.rglob("*.java") if "/src/main/java/" in str(p)]
    src = "\n".join(p.read_text(encoding="utf-8", errors="replace") for p in java)
    app_logs = list(dest.rglob(".bench/acceptance-runs/*/app.log"))
    app_db_err_lines = 0
    for log in app_logs:
        for line in log.read_text(encoding="utf-8", errors="replace").splitlines():
            if " ERROR " in line and RE_DBCODE.search(line):
                app_db_err_lines += 1
            elif line.startswith(("java.sql.", "com.scalar")) and RE_DBCODE.search(line):
                app_db_err_lines += 1

    if "DistributedTransactionManager" in src:
        builders = sorted({m for m in re.findall(r"\b(Get|Scan|Insert|Update|Upsert|Delete|Put)\.newBuilder", src)})
        style = "Transaction API（DistributedTransactionManager + " + "/".join(builders) + " ビルダー）"
    elif "JdbcTemplate" in src:
        style = "JdbcTemplate"
    elif re.search(r"extends\s+(Crud|PagingAndSorting|ListCrud)Repository", src):
        style = "Spring Data JDBC リポジトリ"
    elif "prepareStatement" in src:
        style = "素の JDBC（DataSource→Connection、autoCommit=false、PreparedStatement）"
    else:
        style = "不明"

    m = re.search(r"(?:MAX_ATTEMPTS|MAX_RETRIES|MAX_TRIES|maxAttempts)\s*=\s*(\d+)", src)
    signals = []
    for code in ("40001", "40000", "2D000", "40003", "23505"):
        if f'"{code}"' in src:
            signals.append(code)
    if re.search(r"getErrorCode\(\)\s*==\s*401", src):
        signals.append("code401")
    if re.search(r"getErrorCode\(\)\s*==\s*301|== 301", src):
        signals.append("code301")
    if "SQLTransactionRollbackException" in src:
        signals.append("SQLTransactionRollbackException")
    if re.search(r'contains\("(Conflict|Retryable|TransactionConflict)|'
                 r'[(,]\s*"(Conflict|Retryable)"\s*\)', src):
        signals.append("例外クラス名")
    # 40003 のリテラルが無くても「競合以外のコミット失敗は全て結果不明」とする実装がある（t01-c, t05-c）
    if re.search(r"COMMIT_UNKNOWN", src) and "\"40003\"" not in src and style.startswith("素の JDBC") \
            and "code301" not in signals:
        signals.append("競合以外のコミット失敗を全て結果不明")
    if re.search(r"catch\s*\(\s*(CrudConflictException|CommitConflictException)", src) or \
            re.search(r"instanceof\s+(CrudConflictException|CommitConflictException)", src):
        signals.append("Crud/CommitConflictException")
    if "UnknownTransactionStatusException" in src:
        signals.append("UnknownTransactionStatusException")
    if re.search(r"catch\s*\(\s*TransactionException", src):
        signals.append("TransactionException全般")
    if style.startswith("素の JDBC") and not ({"40001", "40000", "code401", "例外クラス名",
                                              "SQLTransactionRollbackException"} & set(signals)):
        signals.append("業務例外以外を全て再試行")
    fp = "SHA-256" if "SHA-256" in src else "連結文字列"
    return {
        "java_files_main": len(java),
        "data_access_style": style,
        "retry_max_attempts": m.group(1) if m else "",
        "retry_signals": ";".join(signals),
        "idempotency": f"order_requests（PK request_id）+ request_fingerprint（{fp}）",
        "app_log_scalardb_error_lines": app_db_err_lines,
        "uses_for_update": "FOR UPDATE" in src.upper(),
    }


def analyze_trial(trial_dir: Path, csv_row: dict, tmp: Path) -> dict:
    tid = trial_dir.name
    tr = parse_transcript(trial_dir / "transcript.jsonl")
    res = tr["result"]
    usage = res.get("usage") or {}
    calls = tr["calls"]
    tools = [tr["tools"][k] for k in tr["tool_order"]]
    by_name = Counter(t["name"] for t in tools)
    by_cat = Counter(t["cat"] for t in tools)

    ctx = [int(c["usage"].get("input_tokens") or 0) + int(c["usage"].get("cache_creation_input_tokens") or 0)
           + int(c["usage"].get("cache_read_input_tokens") or 0) for c in calls]
    tok, chars, chars_per_token = token_attribution(calls)

    # 段階: explore（最初のコード書き込みまで）→ code（最初のビルド／受け入れテストまで）→ verify
    phases = []
    state = "explore"
    for c in calls:
        cats = {classify_tool(b["name"], b.get("input") or {}) for b in c["blocks"] if b.get("type") == "tool_use"}
        if state == "explore" and "code_gen" in cats:
            state = "code"
        if state == "code" and cats & {"build", "acceptance"}:
            state = "verify"
        phases.append(state)
    phase_turns = Counter(phases)
    phase_tokens = defaultdict(int)
    for ph, cx in zip(phases, ctx):
        phase_tokens[ph] += cx
    total_in = sum(ctx)

    # 資料: 作業領域内の資料（Read または Bash の cat 等）、Web 資料
    local_read = Counter()
    for t in tools:
        if t["name"] == "Read":
            p = t["input"].get("file_path", "")
            for d in LOCAL_DOCS:
                if p.endswith("/" + d):
                    local_read[d] += 1
        elif t["name"] == "Bash" and t["cat"] in ("spec_read",):
            cmd = t["input"].get("command", "")
            for d in LOCAL_DOCS:
                name = d.split("/")[-1]
                if re.search(r"\bcat\b[^|;&]*" + re.escape(name) if d == "README.md"
                             else r"\bcat\b[^|;&]*" + re.escape(d), cmd):
                    local_read[d] += 1
    web_urls = [t["input"].get("url", "") for t in tools if t["name"] == "WebFetch"]
    web_search = [t["input"].get("query", "") for t in tools if t["name"] == "WebSearch"]

    # SDK 調査（javap など）と作業領域外の読み取り
    sdk_calls = [t for t in tools if t["cat"] == "sdk_inspect"]
    javap_classes = set()
    for t in sdk_calls:
        javap_classes |= set(re.findall(r"com\.scalar\.db\.[A-Za-z0-9_.$\\]+", t["input"].get("command", "")))
    outside = sum(1 for t in tools if t["name"] == "Bash" and RE_OUTSIDE.search(t["input"].get("command", "")))

    # エラー
    build_errors = 0
    compile_msgs = []
    shell_errors = []
    scalardb_codes = Counter()
    accept_attempts = 0
    accept_cmd_not_found = 0
    for t in tools:
        out = t.get("result", "")
        if t["name"] == "Bash":
            cmd = t["input"].get("command", "")
            if t["cat"] == "acceptance":
                accept_attempts += 1
                if "command not found" in out:
                    accept_cmd_not_found += 1
            if t["cat"] in ("build", "acceptance") and ("COMPILATION ERROR" in out or "BUILD FAILURE" in out
                                                        or "build=failed" in out):
                build_errors += 1
                seen = set()
                for mm in RE_COMPILE_ERR.finditer(out):
                    key = (Path(mm.group(1)).name, mm.group(2), mm.group(3))
                    if key in seen:
                        continue
                    seen.add(key)
                    detail = " ".join(x.strip() for x in mm.groups()[3:] if x)
                    compile_msgs.append(f"{key[0]}:{key[1]} {detail}")
            if "command not found" in out:
                shell_errors.append("command not found: " + (re.search(r"command not found: (\S+)", out) or
                                                             re.search(r"(\S+): command not found", out)).group(1))
            if re.search(r"^sed: ", out, re.M):
                shell_errors.append("sed -i（GNU 形式、macOS で失敗）")
        if t["name"] != "WebFetch":
            for code in RE_DBCODE.findall(out):
                scalardb_codes[code] += 1
    tool_errors = [(t["name"], t["cat"]) for t in tools if t.get("is_error")]

    runs = agent_runs(trial_dir)
    first = runs[0] if runs else {}
    first_failing = [c["class"] + "/" + c["name"] for c in first.get("cases", []) if c.get("outcome") != "passed"]
    repair_redef = sum(1 for i in range(1, len(runs)) if run_failed(runs[i - 1]))
    confirm_reruns = sum(1 for i in range(1, len(runs)) if not run_failed(runs[i - 1]))

    src = analyze_source(trial_dir / "workspace-src.tar.gz", tmp, tid)

    mu = next(iter((res.get("modelUsage") or {}).values()), {})
    side_in = int(mu.get("inputTokens") or 0) - int(usage.get("input_tokens") or 0)

    row = {
        "trial_id": tid,
        "interface": csv_row["interface"],
        "input_tokens_csv": int(csv_row["input_tokens"]),
        "input_tokens_recomputed": total_in,
        "first_call_cache_read": int(calls[0]["usage"].get("cache_read_input_tokens") or 0) if calls else 0,
        "fresh_input_tokens": int(usage.get("input_tokens") or 0),
        "cache_creation_tokens": int(usage.get("cache_creation_input_tokens") or 0),
        "cache_read_tokens": int(usage.get("cache_read_input_tokens") or 0),
        "cache_read_ratio": round(int(usage.get("cache_read_input_tokens") or 0) / total_in, 3) if total_in else "",
        "webfetch_side_input_tokens": side_in,
        "turns": len(calls),
        "num_turns_reported": res.get("num_turns"),
        "turns_explore": phase_turns.get("explore", 0),
        "turns_code": phase_turns.get("code", 0),
        "turns_verify": phase_turns.get("verify", 0),
        "input_tokens_explore": phase_tokens.get("explore", 0),
        "input_tokens_code": phase_tokens.get("code", 0),
        "input_tokens_verify": phase_tokens.get("verify", 0),
        "chars_per_token_calib": round(chars_per_token, 2),
        "mean_context_tokens": round(statistics.mean(ctx)) if ctx else 0,
        "final_context_tokens": ctx[-1] if ctx else 0,
        "tool_calls_total": len(tools),
        "reads": by_name.get("Read", 0),
        "bash": by_name.get("Bash", 0),
        "edits": by_name.get("Edit", 0),
        "writes": by_name.get("Write", 0),
        "grep": by_name.get("Grep", 0),
        "glob": by_name.get("Glob", 0),
        "webfetch": by_name.get("WebFetch", 0),
        "websearch": by_name.get("WebSearch", 0),
        "bash_code_writes": sum(1 for t in tools if t["name"] == "Bash" and t["cat"] == "code_gen"),
        "bash_spec_reads": sum(1 for t in tools if t["name"] == "Bash" and t["cat"] == "spec_read"),
        "sdk_inspect_calls": len(sdk_calls),
        "sdk_inspect_result_chars": sum(len(t.get("result", "")) for t in sdk_calls),
        "javap_classes_named": len(javap_classes),
        "outside_workspace_cmds": outside,
        "local_docs_read": len(local_read),
        "local_doc_reads_total": sum(local_read.values()),
        "web_doc_urls_distinct": len(set(web_urls)),
        "doc_files_read": len(local_read) + len(set(web_urls)),
        "web_calls": len(web_urls) + len(web_search),
        "web_urls": " ".join(dict.fromkeys(web_urls)),
        "websearch_available": "WebSearch" in (tr["init"].get("tools") or []),
        "build_errors": build_errors,
        "compile_errors": len(compile_msgs),
        "compile_error_detail": " | ".join(compile_msgs),
        "shell_errors": len(shell_errors),
        "shell_error_detail": " | ".join(shell_errors),
        "tool_errors_is_error": len(tool_errors),
        "error_count_csv": int(csv_row["error_count"]),
        "acceptance_attempts": accept_attempts,
        "acceptance_attempts_cmd_not_found": accept_cmd_not_found,
        "test_runs": len(runs),
        "first_pass_count": first.get("passed", ""),
        "first_failing_count": len(first_failing),
        "first_failing_tests": ";".join(first_failing),
        "scalardb_errors": sum(scalardb_codes.values()),
        "scalardb_error_codes": ";".join(f"{k}x{v}" for k, v in sorted(scalardb_codes.items())),
        "repair_count_csv": int(csv_row["repair_count"]),
        "repair_count_redefined": repair_redef,
        "confirm_reruns": confirm_reruns,
        "fix_cycles_total": repair_redef + build_errors,
        "elapsed_seconds": float(csv_row["elapsed_seconds"]),
        "cost_usd": res.get("total_cost_usd"),
    }
    for cat in CATEGORIES:
        row[f"tok_{cat}"] = round(tok.get(cat, 0))
    row.update(src)
    return row


def med(vals):
    return statistics.median(vals) if vals else ""


def main() -> int:
    with TRIALS_CSV.open(encoding="utf-8") as f:
        csv_rows = {r["trial_id"]: r for r in csv.DictReader(f)}
    rows = []
    with tempfile.TemporaryDirectory(prefix="sdb-bench-analysis-") as tmp:
        for tid in sorted(csv_rows):
            rows.append(analyze_trial(TRIALS_DIR / tid, csv_rows[tid], Path(tmp)))
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    with OUT_CSV.open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        w.writerows(rows)
    print(f"wrote {OUT_CSV.relative_to(ROOT)} ({len(rows)} rows)")

    for r in rows:
        attributed = sum(r[f"tok_{c}"] for c in CATEGORIES)
        if abs(attributed - r["input_tokens_recomputed"]) > len(CATEGORIES):
            print(f"WARN {r['trial_id']}: 内訳の合計 {attributed} != 入力トークン {r['input_tokens_recomputed']}")
        if r["input_tokens_recomputed"] != r["input_tokens_csv"]:
            print(f"WARN {r['trial_id']}: 再計算した入力トークン {r['input_tokens_recomputed']} != CSV {r['input_tokens_csv']}")

    # 方式別の中央値（標準出力）
    keys = ["input_tokens_csv", "turns", "turns_explore", "turns_code", "turns_verify", "input_tokens_explore",
            "input_tokens_code", "input_tokens_verify", "tool_calls_total", "mean_context_tokens", "final_context_tokens",
            "reads", "bash", "writes", "edits", "webfetch", "sdk_inspect_calls", "sdk_inspect_result_chars",
            "test_runs", "repair_count_csv", "repair_count_redefined", "build_errors", "elapsed_seconds",
            "webfetch_side_input_tokens"] + [f"tok_{c}" for c in CATEGORIES]
    print("\n| 指標 | A | B | C |\n|---|---|---|---|")
    for k in keys:
        vals = {i: [r[k] for r in rows if r["interface"] == i] for i in "abc"}
        print(f"| {k} | " + " | ".join(f"{med(vals[i]):,.0f}" if isinstance(med(vals[i]), (int, float))
                                     else str(med(vals[i])) for i in "abc") + " |")
    print("\n| 試行 | turns | tools | ctx平均 | 最終ctx | sdk | tok_sdk | tok_code | tok_web | runs | repair(csv→新) |")
    print("|---|---|---|---|---|---|---|---|---|---|---|")
    for r in sorted(rows, key=lambda r: (r["interface"], r["trial_id"])):
        print(f"| {r['trial_id']} | {r['turns']} | {r['tool_calls_total']} | {r['mean_context_tokens']:,} | "
              f"{r['final_context_tokens']:,} | {r['sdk_inspect_calls']} | {r['tok_sdk_inspect']:,} | "
              f"{r['tok_code_gen']:,} | {r['tok_web_doc']:,} | {r['test_runs']} | "
              f"{r['repair_count_csv']}→{r['repair_count_redefined']} |")
    return 0


if __name__ == "__main__":
    sys.exit(main())
