"""MA acceptance against local test services. Only public pages and frozen questions."""
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import time

import requests

HERE = Path(__file__).parent
CASES = HERE / "cases.tsv"
SOURCES = {
    "O": ("ma-overview", "MA 基础知识", "Product-Overview"),
    "J": ("ma-journey", "MA 自动化旅程", "console/Journey/create-Journey"),
    "D": ("ma-data", "MA 用户与事件", "console/data-management/event"),
    "C": ("ma-channel", "MA 消息触达", "console/basic-settings/engage-channel"),
}
PREFIX = "https://www.engagelab.com/zh_CN/docs/marketing-automation/"
ADMIN = "http://127.0.0.1:8082/api/admin/"
CHAT = "http://127.0.0.1:8081/api/support/chat"
session = requests.Session()
session.trust_env = False


def frozen():
    checksum = hashlib.sha256(CASES.read_bytes().replace(b"\r\n", b"\n")).hexdigest()
    if checksum != (HERE / "cases.sha256").read_text().strip():
        raise ValueError("Frozen MA cases changed")
    with CASES.open(encoding="utf-8", newline="") as stream:
        rows = list(csv.DictReader(stream, delimiter="\t"))
    assert len({r["id"] for r in rows}) == 40
    assert all(r["forbidden"] and (r["books"] == "-" or set(r["books"]) <= SOURCES.keys()) for r in rows)
    return rows


def request(path, data=None, method=None):
    admin = path != CHAT
    headers = {"Origin": ADMIN.split("/api")[0], "X-Matrix-UI": "admin"} if admin else {}
    for _ in range(3):
        r = session.request(method or ("POST" if data else "GET"), ADMIN + path if admin else CHAT,
                            json=data, headers=headers, timeout=190, allow_redirects=False)
        if r.status_code != 429:
            break
        time.sleep(min(61, int(r.headers.get("Retry-After", 60))) + 1)
    if r.status_code not in (200, 202):
        raise RuntimeError(f"{r.status_code} {path} {r.headers.get('X-Request-Id')} {r.json().get('code')}")
    return r.json()


def libraries(seed=False):
    existing = {b["code"]: b for b in request("bases")}
    ids = {}
    for key, (code, name, suffix) in SOURCES.items():
        if seed and code not in existing:
            existing[code] = request("bases", dict(code=code, name=name, description="EngageLab MA 公开文档"))
        base = existing[code]
        if base["status"] != "ENABLED":
            raise ValueError(f"Disabled library: {code}")
        ids[key] = base["id"]
        if seed:
            payload = dict(baseId=base["id"], url=PREFIX + suffix, reimport=False)
            job = request("imports/url", payload)
            if job["status"] == "FAILED":
                job = request(f"jobs/{job['jobId']}/retry?baseId={base['id']}", {}, "POST")
            for _ in range(300):
                if job["status"] in ("SUCCEEDED", "FAILED", "SUPERSEDED"):
                    break
                time.sleep(1)
                job = request(f"jobs/{job['jobId']}?baseId={base['id']}")
            if job["status"] != "SUCCEEDED":
                raise RuntimeError((code, job["status"], job.get("errorCode")))
            if request("imports/url", payload)["versionId"] != job["versionId"]:
                raise RuntimeError("Identical page produced a new version")
            print(code, job["versionId"], flush=True)
    app = next(a for a in request("applications") if a["code"] == "engagelab-ma")
    if seed and not app["baseIds"]:
        app = request("applications/" + app["id"] + "/bases",
                      dict(revision=app["revision"], baseIds=list(ids.values())), "PUT")
    if set(app["effectiveBaseIds"]) != set(ids.values()):
        raise RuntimeError("Expected exactly the four MA libraries; existing bindings left unchanged")
    return ids


def evaluate(row, ids, ask):
    start = time.monotonic()
    required = set(row["books"]) - {"-"}
    turns = []
    result = {"id": row["id"], "turns": turns}
    try:
        matches = request("retrieval-tests", dict(query=row["question"], mode="HYBRID",
                                                  topK=5, baseIds=list(ids.values())))["items"]
        sources = {PREFIX + v[2]: k for k, v in SOURCES.items()}
        result["hits"] = [dict(book=sources.get(m["sourceUrl"]), section=m["section"],
                               version=m["versionId"]) for m in matches]
        result["sourceCoverage"] = required <= {h["book"] for h in result["hits"]} if required else None
        if ask:
            payload = dict(agent="ma")
            for q in filter(None, [row["question"], row["followup"]]):
                answer = request(CHAT, dict(payload, question=q))
                payload["sessionId"] = answer["sessionId"]
                citations = answer.get("citations", [])
                turns.append(dict(status=answer["status"], requestId=answer["requestId"],
                                  books=[sources.get(c["sourceUrl"]) for c in citations],
                                  sections=[c["section"] for c in citations]))
    except Exception as exc:
        result["error"] = str(exc) if isinstance(exc, RuntimeError) else type(exc).__name__
    result["ms"] = round((time.monotonic()-start)*1000)
    return result


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("action", choices=["validate", "seed", "retrieve", "chat"])
    cli.add_argument("--output", type=Path)
    cli.add_argument("--ids", nargs="+")
    args = cli.parse_args()
    cli_isolated = os.environ.get("MATRIX_MA_ISOLATED") == "1"
    if cli_isolated:
        ADMIN = "http://127.0.0.1:18082/api/admin/"
        CHAT = "http://127.0.0.1:18081/api/support/chat"
    rows = frozen()
    if args.action == "validate":
        print(len(rows), "frozen MA cases")
    elif args.action == "seed":
        libraries(True)
    else:
        ids = libraries()
        if not args.output:
            cli.error("Provide a new --output file")
        with args.output.open("x", encoding="utf-8") as out:
            for row in rows:
                if args.ids and row["id"] not in args.ids:
                    continue
                result = evaluate(row, ids, args.action == "chat")
                print(json.dumps(result, ensure_ascii=False), file=out, flush=True)
                print(row["id"], result.get("sourceCoverage"), result.get("error", ""), flush=True)
