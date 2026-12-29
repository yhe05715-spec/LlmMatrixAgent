"""Capture HTTP evidence and apply the frozen 001 quality gates (Python 3.10+)."""

import argparse
import hashlib
import json
import re
import sys
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urldefrag

from http_client import Admin, CheckError, Visitor


ROOT = Path(__file__).resolve().parent
MODES = ("VECTOR", "IDENTIFIER", "HYBRID")
GROUPS = {"semantic": 10, "identifier": 10, "clarify": 5, "out_of_scope": 5}
STATUSES = {"semantic": "ANSWERED", "identifier": "ANSWERED",
            "clarify": "CLARIFICATION_REQUIRED", "out_of_scope": "INSUFFICIENT_EVIDENCE"}
CITATION_FIELDS = ("chunkId", "versionId", "sourceUrl", "title", "section")


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write_json(path, value):
    with path.open("x", encoding="utf-8", newline="\n") as output:
        output.write(json.dumps(value, ensure_ascii=False, indent=2) + "\n")


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def load_frozen_data():
    corpus = read_json(ROOT / "corpus.json")
    cases = read_json(ROOT / "cases.json")
    documents = {doc["id"]: doc for doc in corpus["documents"]}
    files = ["corpus.json", "cases.json", *(f"corpus/{key}.md" for key in sorted(documents))]
    lock = read_json(ROOT / "snapshot.lock.json")
    actual = {
        file: hashlib.sha256((ROOT / file).read_text(encoding="utf-8").encode("utf-8")).hexdigest()
        for file in files
    }
    if lock != {"snapshot": corpus["snapshot"], "sha256": actual}:
        raise CheckError("Frozen corpus or labels differ from snapshot.lock.json")
    if Counter(case["group"] for case in cases) != GROUPS or len({c["id"] for c in cases}) != 30:
        raise CheckError("Expected 30 uniquely identified acceptance cases in four fixed groups")
    all_questions = {question for case in cases for question in case["turns"]}
    for case in cases:
        required = set(case["requires"])
        if not required <= documents.keys() or bool(required) != (STATUSES[case["group"]] == "ANSWERED"):
            raise CheckError(f"{case['id']}: invalid evidence labels")
        if not case["turns"] or not case["criteria"] or (len(case["turns"]) > 1 and not case.get("retrievalQuery")):
            raise CheckError(f"{case['id']}: missing questions, criteria or follow-up retrieval query")
    for case in read_json(ROOT / "development-cases.json"):
        if all_questions.intersection(case["turns"]) or not set(case["requires"]) <= documents.keys():
            raise CheckError(f"{case['id']}: development case overlaps frozen questions or has unknown evidence")
    for key, doc in documents.items():
        source = ROOT / "corpus" / f"{key}.md"
        if source.read_text(encoding="utf-8").splitlines()[0] != f"# {doc['title']}":
            raise CheckError(f"{key}: corpus heading does not match its label")
    return lock, documents, cases


def list_active(admin):
    active = {}
    page = 1
    while True:
        inventory = admin.request("GET", f"/api/admin/documents?page={page}&size=100").data
        for document in inventory["items"]:
            if document["state"] == "ACTIVE":
                key = (document["sourceUrl"], document.get("appliesTo"))
                if key in active:
                    raise CheckError("Active documents share the same source and version scope")
                active[key] = document
        if not inventory["items"] or page * 100 >= inventory["total"]:
            return active
        page += 1


def seed_corpus(admin, documents, timeout):
    allowed = {(doc["sourceUrl"], doc["appliesTo"]) for doc in documents.values()}
    if list_active(admin).keys() - allowed:
        raise CheckError("Use an isolated evaluation library without other active documents")
    versions = {}
    for key, doc in documents.items():
        filename = f"{key}.md"
        content = (ROOT / "corpus" / filename).read_text(encoding="utf-8").encode("utf-8")
        job = admin.upload(filename, content, title=doc["title"], sourceUrl=doc["sourceUrl"],
                           appliesTo=doc["appliesTo"]).data
        job = admin.wait_job(job["jobId"], timeout=timeout)
        doc_id = job["documentId"]
        detail = admin.request("GET", f"/api/admin/documents/{doc_id}").data
        version = detail["document"].get("activeVersionId")
        current = detail.get("rawContent", "").replace("\r\n", "\n")
        if version != job["versionId"] or current != content.decode("utf-8"):
            raise CheckError(f"{key}: active version does not match the frozen corpus")
        versions[key] = {**doc, "documentId": doc_id, "versionId": version}
    verify_inventory(admin, versions)
    return versions


def verify_inventory(admin, versions):
    expected = {
        (doc["sourceUrl"], doc["appliesTo"]): doc["versionId"] for doc in versions.values()
    }
    actual = {key: doc["activeVersionId"] for key, doc in list_active(admin).items()}
    if actual != expected:
        raise CheckError("Active corpus changed during evaluation")


def source_label(item, versions):
    if not all(isinstance(item.get(field), str) and item[field].strip() for field in CITATION_FIELDS):
        return None
    for key, doc in versions.items():
        exact_section = item["section"].strip() == doc["title"]
        if (urldefrag(item["sourceUrl"])[0] == doc["sourceUrl"]
                and item["versionId"] == doc["versionId"]
                and exact_section and item["title"] == doc["title"]):
            return key
    return None


def track_hit(item, versions, *, retrieval=False):
    label = source_label(item, versions)
    if not label:
        return {"label": None}
    tracked = {field: item[field] for field in CITATION_FIELDS}
    tracked["label"] = label
    tracked["content"] = versions[label]["chunks"].get(item["chunkId"])
    if retrieval:
        if not tracked["content"] or tracked["content"] != item.get("content"):
            return {"label": None}
        for field in ("rank", "reason", "distance", "matchedIds", "vectorRank", "identifierRank", "rrf"):
            if field in item:
                tracked[field] = item[field]
    return tracked


def fetch_cited_chunks(admin, bundles):
    for key, document in bundles.items():
        chunks = {}
        page = 1
        while True:
            result = admin.request("GET", f"/api/admin/documents/{document['documentId']}/chunks"
                                   f"?page={page}&size=100").data
            for chunk in result["items"]:
                if source_label(chunk, bundles) == key:
                    chunks[chunk["chunkId"]] = chunk["content"]
            if not result["items"] or page * 100 >= result["total"]:
                break
            page += 1
        if not chunks:
            raise CheckError(f"{key}: no active chunks matched the frozen heading and version")
        document["chunks"] = chunks


def capture_case(admin, visitor_url, case, versions):
    required = set(case["requires"])
    query = case.get("retrievalQuery", case["turns"][-1])
    retrieval = {}
    for mode in MODES:
        try:
            result = admin.search(query, mode)
            hits = [track_hit(item, versions, retrieval=True) for item in result.data["items"]]
            labels = {item["label"] for item in hits}
            valid = (
                None not in labels and len(hits) <= 5
                and len({item["chunkId"] for item in hits}) == len(hits)
                and [item.get("rank") for item in hits] == list(range(1, len(hits) + 1))
            )
            retrieval[mode] = {
                "hits": hits, "valid": valid, "coversRequired": valid and required <= labels if required else None,
                "requestId": result.request_id, "elapsedMs": result.elapsed_ms,
                "serverLatencyMs": result.data.get("latencyMs"), "stageMs": result.data.get("stageMs"),
            }
        except CheckError as error:
            retrieval[mode] = {"valid": False, "error": str(error)}

    visitor = Visitor(visitor_url)
    session_id = None
    turns = []
    expected = STATUSES[case["group"]]
    for question in case["turns"]:
        try:
            result = visitor.ask(question, session_id, expected=(200, 503), wait_for_limit=True)
            response = result.data
            citations = [track_hit(item, versions) for item in response["citations"]]
            returned_session = response.get("sessionId")
            matching_session = bool(returned_session) and (
                session_id is None or session_id == returned_session
            )
            session_id = returned_session
            turns.append({
                "answer": response["answer"], "status": response["status"], "citations": citations,
                "requestId": result.request_id, "elapsedMs": result.elapsed_ms,
                "valid": result.status == 200 and matching_session and bool(visitor.cookies)
                and bool(response["answer"].strip())
                and response["requestId"] == result.request_id and response["status"] == expected
                and (bool(citations) and all(c.get("content") for c in citations)
                     if expected == "ANSWERED" else not citations),
            })
            if result.status != 200:
                break
        except CheckError as error:
            turns.append({"valid": False, "error": str(error)})
            break
    covered = bool(turns) and required <= {c["label"] for c in turns[-1].get("citations", [])}
    return {
        "id": case["id"], "group": case["group"], "questions": case["turns"],
        "expectedStatus": expected, "requiredSections": case["requires"], "criteria": case["criteria"],
        "retrievalQuery": query, "retrieval": retrieval, "turns": turns,
        "responseChecksPassed": covered and len(turns) == len(case["turns"])
        and all(turn["valid"] for turn in turns),
    }


def capture(args):
    lock, documents, cases = load_frozen_data()
    path = Path(args.output)
    if path.exists():
        raise CheckError(f"Output already exists: {path}")
    admin = Admin(args.admin_url)
    versions = seed_corpus(admin, documents, args.job_timeout)
    fetch_cited_chunks(admin, versions)
    results = []
    for case in cases:
        results.append(capture_case(admin, args.visitor_url, case, versions))
        print(f"Captured {case['id']}", flush=True)
    verify_inventory(admin, versions)
    write_json(path, {
        "recordedAtUtc": datetime.now(timezone.utc).isoformat(),
        "commit": args.commit, "runKind": args.run_kind, "embeddingModel": args.embedding_model,
        "chatModel": args.chat_model, "retrievalPolicy": args.retrieval_policy,
        "snapshot": lock, "servedVersions": {key: doc["versionId"] for key, doc in versions.items()},
        "cases": results,
    })
    print("Evidence captured. Record manual verdicts before grading.")


def review_template(args):
    path = Path(args.report)
    report = read_json(path)
    write_json(Path(args.output), {
        "reportSha256": digest(path), "reviewer": "",
        "cases": {case["id"]: {"pass": None, "critical": [], "notes": ""} for case in report["cases"]},
    })


def grade_report(report, review, frozen_cases):
    results = report["cases"]
    if [case["id"] for case in results] != [case["id"] for case in frozen_cases]:
        raise CheckError("Report does not contain the full frozen acceptance dataset in order")
    if not review.get("reviewer", "").strip() or set(review.get("cases", {})) != {c["id"] for c in results}:
        raise CheckError("Review requires a reviewer and a verdict for every frozen case")
    retrieved = {mode: Counter() for mode in MODES}
    accepted = Counter()
    critical = []
    failures = []
    retrieval_errors = []
    for case, frozen in zip(results, frozen_cases):
        key, group = frozen["id"], frozen["group"]
        decision = review["cases"][key]
        if (type(decision.get("pass")) is not bool
                or not isinstance(decision.get("critical"), list)
                or not isinstance(decision.get("notes"), str) or not decision["notes"].strip()
                or any(not isinstance(problem, str) or not problem.strip() for problem in decision["critical"])):
            raise CheckError(f"{key}: record a boolean verdict, notes and a list of critical findings")
        critical.extend({"case": key, "finding": problem} for problem in decision["critical"])
        if any(not citation.get("content") for turn in case["turns"] for citation in turn.get("citations", [])):
            critical.append({"case": key, "finding": "Returned citation could not be verified"})
        for mode in MODES:
            result = case["retrieval"][mode]
            if not result["valid"]:
                retrieval_errors.append({"case": key, "mode": mode})
            if result.get("coversRequired") is True:
                retrieved[mode][group] += 1
        if not decision["pass"] or decision["critical"] or not case["responseChecksPassed"]:
            failures.append({"case": key, "notes": decision["notes"],
                             "responseChecksPassed": case["responseChecksPassed"]})
        else:
            accepted[group] += 1
    hybrid = retrieved["HYBRID"]
    passed = (
        report["runKind"] == "real" and not critical and not retrieval_errors
        and hybrid["semantic"] + hybrid["identifier"] >= 18
        and hybrid["semantic"] >= 8 and hybrid["identifier"] >= 8
        and accepted["semantic"] + accepted["identifier"] >= 18
        and accepted["clarify"] == 5 and accepted["out_of_scope"] == 5
    )
    return {
        "passed": passed, "runKind": report["runKind"], "reviewer": review["reviewer"],
        "retrievalTop5": {mode: {group: retrieved[mode][group] for group in ("semantic", "identifier")}
                          for mode in MODES},
        "acceptedByGroup": {group: accepted[group] for group in GROUPS},
        "critical": critical, "responseFailures": failures, "retrievalErrors": retrieval_errors,
    }


def grade(args):
    lock, _, cases = load_frozen_data()
    report_path = Path(args.report)
    review = read_json(Path(args.review))
    report = read_json(report_path)
    if review.get("reportSha256") != digest(report_path) or report["snapshot"] != lock:
        raise CheckError("Review or snapshot does not match the captured report")
    summary = grade_report(report, review, cases)
    summary["reportSha256"] = review["reportSha256"]
    summary["reviewSha256"] = digest(Path(args.review))
    write_json(Path(args.output), summary)
    print(json.dumps(summary, ensure_ascii=False))
    return 0 if summary["passed"] else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("validate", help="check frozen corpus hashes, labels and development split")
    run = commands.add_parser("run", help="upload frozen corpus and capture evidence")
    run.add_argument("--admin-url", default="http://127.0.0.1:8082")
    run.add_argument("--visitor-url", default="http://127.0.0.1:8081")
    run.add_argument("--job-timeout", type=int, default=120)
    run.add_argument("--run-kind", choices=["real", "mock"], required=True)
    run.add_argument("--commit", required=True)
    run.add_argument("--embedding-model", required=True)
    run.add_argument("--chat-model", required=True)
    run.add_argument("--retrieval-policy", required=True)
    run.add_argument("--output", required=True)
    template = commands.add_parser("review-template", help="create per-case manual review template")
    template.add_argument("--report", required=True)
    template.add_argument("--output", required=True)
    scoring = commands.add_parser("grade", help="apply quality gates to results and manual review")
    scoring.add_argument("--report", required=True)
    scoring.add_argument("--review", required=True)
    scoring.add_argument("--output", required=True)
    args = parser.parse_args()
    try:
        if args.command == "validate":
            lock, documents, cases = load_frozen_data()
            print(f"{lock['snapshot']}: {len(documents)} documents, {len(cases)} frozen cases")
        elif args.command == "run":
            if not re.fullmatch(r"[0-9a-fA-F]{7,64}|WORKTREE", args.commit) or args.job_timeout < 1:
                raise CheckError("Pass a commit hash or WORKTREE and a positive job timeout")
            capture(args)
        elif args.command == "review-template":
            review_template(args)
        else:
            return grade(args)
    except (CheckError, OSError, ValueError, TypeError, KeyError) as error:
        print(f"Evaluation failed: {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
