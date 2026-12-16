#!/usr/bin/env python3
"""Surefire の XML レポートを集計して summary.json を書く。

使い方: summarize_surefire.py <reports_dir> <out_json> [integrity_json] [build_status] [app_status]
"""
import glob
import json
import os
import sys
import html
import re

# テストクラスのうち @Tag("integrity") を付けたもの（データ整合性に関わるテスト）
# surefire の classname にはクラスの @DisplayName が入るため、表示名も含める
INTEGRITY_CLASSES = {
    "InsufficientStockTest", "FailureAtomicityTest", "ConcurrencyTest",
    "IdempotencyTest", "CancellationTest",
    "在庫不足", "処理途中の障害", "同時注文", "重複リクエスト", "キャンセル",
}


def main():
    reports_dir, out_json = sys.argv[1], sys.argv[2]
    integrity_json = sys.argv[3] if len(sys.argv) > 3 else ""
    build_status = sys.argv[4] if len(sys.argv) > 4 else "unknown"
    app_status = sys.argv[5] if len(sys.argv) > 5 else "unknown"
    cases = []
    # 環境によって pyexpat が使えないことがあるため、XML パーサを使わず正規表現で読む
    case_re = re.compile(r"<testcase\b([^>]*?)(/>|>(.*?)</testcase>)", re.S)
    attr_re = re.compile(r'(\w+)="([^"]*)"')
    for path in sorted(glob.glob(os.path.join(reports_dir, "TEST-*.xml"))):
        with open(path, encoding="utf-8") as f:
            text = f.read()
        for m in case_re.finditer(text):
            attrs = {k: html.unescape(v) for k, v in attr_re.findall(m.group(1))}
            body = m.group(3) or ""
            cls = attrs.get("classname", "").split(".")[-1]
            outcome, message = "passed", ""
            for tag, name in (("failure", "failed"), ("error", "error"), ("skipped", "skipped")):
                t = re.search(r"<" + tag + r"\b([^>]*)", body)
                if t:
                    outcome = name
                    message = html.unescape(dict(attr_re.findall(t.group(1))).get("message", ""))[:300]
                    break
            cases.append({
                "class": cls,
                "name": attrs.get("name", ""),
                "outcome": outcome,
                "time_s": float(attrs.get("time", "0") or 0),
                "message": message,
            })
    passed = sum(1 for c in cases if c["outcome"] == "passed")
    integ = [c for c in cases if c["class"] in INTEGRITY_CLASSES]
    integrity = None
    if integrity_json and os.path.exists(integrity_json):
        try:
            with open(integrity_json, encoding="utf-8") as f:
                integrity = json.load(f)
        except (OSError, json.JSONDecodeError):
            integrity = None
    summary = {
        "build_status": build_status,
        "app_status": app_status,
        "test_count": len(cases),
        "passed": passed,
        "failed": sum(1 for c in cases if c["outcome"] == "failed"),
        "errors": sum(1 for c in cases if c["outcome"] == "error"),
        "skipped": sum(1 for c in cases if c["outcome"] == "skipped"),
        "integrity_tests": {"count": len(integ), "passed": sum(1 for c in integ if c["outcome"] == "passed")},
        "integrity_verifier": integrity,
        "cases": cases,
    }
    with open(out_json, "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2)
    iv = "n/a" if integrity is None else str(integrity.get("integrity_pass"))
    print(f"[acceptance] build={build_status} app={app_status} passed={passed}/{len(cases)} "
          f"integrity_tests={summary['integrity_tests']['passed']}/{summary['integrity_tests']['count']} "
          f"integrity_verifier={iv}")


if __name__ == "__main__":
    main()
