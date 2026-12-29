"""Black-box knowledge lifecycle smoke for an isolated local matrix instance."""

import argparse
import os
import re
import sys
import uuid
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "evals"))

from http_client import Admin, CheckError, Client, Visitor


def require(condition, description):
    if not condition:
        raise CheckError(description)


def progress(description, response=None):
    request = f" (request {response.request_id})" if response else ""
    print(f"PASS {description}{request}", flush=True)


def markdown(marker, fact):
    return (
        "# 合成推送测试窗口\n\n"
        f"在本地隔离演练中，推送探针 `{marker}` 的合成验证窗口为 {fact} 分钟。"
        "该窗口用于标记测试请求到达后等待人工核对的分钟数，仅用于演练。\n"
    ).encode("utf-8")


def active_version(admin, document_id, expected):
    document = admin.request("GET", f"/api/admin/documents/{document_id}").data["document"]
    require(document.get("activeVersionId") == expected, "Unexpected active version")
    require(document["state"] == ("ACTIVE" if expected else "OFFLINE"), "Unexpected document state")


def get_case_hits(admin, marker, source_url, version=None):
    hits = []
    for mode in ("IDENTIFIER", "HYBRID", "VECTOR"):
        response = admin.search(f"推送探针 {marker} 的合成验证窗口", mode)
        matched = [item for item in response.data["items"] if item["sourceUrl"].split("#")[0] == source_url]
        if version:
            require(any(item["versionId"] == version and marker in item["content"] for item in matched),
                    f"{mode} missed the fixture version")
            require(all(item["versionId"] == version for item in matched),
                    f"{mode} returned a stale version")
        else:
            require(not matched, f"{mode} returned unavailable fixture evidence")
        hits.extend(matched)
    return hits


def check_chunk(platform, match, expected):
    response = platform.request("POST", "/api/v1/evidence/check", data={
        "items": [{"chunkId": match["chunkId"], "versionId": match["versionId"]}],
    })
    require(response.data["valid"] is expected, "Unexpected evidence replay verdict")


def check_refusal(visitor, question, session_id=None):
    response = visitor.ask(question, session_id, wait_for_limit=True)
    require(response.data["status"] == "INSUFFICIENT_EVIDENCE" and not response.data["citations"],
            "Expected insufficient evidence without citations")
    return response


def check_answer(visitor, question, fact, version, source, session_id=None):
    response = visitor.ask(question, session_id, wait_for_limit=True)
    answer = response.data
    require(answer["status"] == "ANSWERED"
            and re.search(rf"(?<!\d){fact}\s*分钟", answer["answer"]),
            "Expected the current fixture window in minutes")
    require(bool(answer["citations"]), "Answer did not cite current evidence")
    require(all(c["versionId"] == version and c["sourceUrl"].split("#")[0] == source
                for c in answer["citations"]), "Answer cited unexpected evidence")
    if session_id:
        require(answer["sessionId"] == session_id, "Agent switched sessions during follow-up")
    return response


def run(args, app_key):
    admin = Admin(args.admin_url)
    app = Client(args.app_url, {"Authorization": f"Bearer {app_key}"})
    visitor = Visitor(args.visitor_url)
    marker = "mx_smoke_" + uuid.uuid4().hex[:12]
    source = f"https://example.invalid/jpush-smoke/{marker}.md"
    fields = {"title": "合成推送测试窗口", "sourceUrl": source, "appliesTo": "v3"}
    question = f"推送探针 {marker} 的合成验证窗口是多少分钟？"
    original = markdown(marker, 37)
    updated = markdown(marker, 53)

    inventory = admin.request("GET", "/api/admin/documents?page=1&size=1").data
    for offset in range(0, inventory["total"], 100):
        page = admin.request("GET", f"/api/admin/documents?page={offset // 100 + 1}&size=100").data
        require(all(doc["state"] != "ACTIVE" for doc in page["items"]),
                "Use a separate smoke-test library with no active documents")
    pre = check_refusal(visitor, question)
    require(bool(visitor.cookies), "First response did not set the visitor cookie")
    progress("empty-library refusal", pre)

    denied = admin.upload("probe.md", original, expected=(403,),
                          headers={"Origin": "https://example.invalid"}, **fields)
    admin.upload("probe.md", b"GIF89a\x00\x01", expected=(400, 415), **fields)
    admin.upload("probe.txt", original, expected=(400, 415), **fields)
    admin.upload("probe.md", b"# Invalid\n\n" + b"x" * (2 * 1024 * 1024), expected=(413,), **fields)
    current = admin.request("GET", "/api/admin/documents?page=1&size=1").data
    require(current["total"] == inventory["total"], "Rejected uploads created a document")
    Client(args.app_url).request("POST", "/api/v1/evidence/check", data={"items": []}, expected=(401,))
    app.request("GET", "/api/admin/documents?page=1&size=1", expected=(403,))
    progress("cross-origin, malformed and oversized uploads rejected, app credential required", denied)

    document_id = None
    try:
        upload = admin.upload("probe.md", original, expected=(202,), **fields)
        document_id, job_id = upload.data["documentId"], upload.data["jobId"]
        version = admin.wait_job(job_id, timeout=args.job_timeout)["versionId"]
        active_version(admin, document_id, version)
        duplicate = admin.upload("probe.md", original, expected=(200,), **fields)
        require(duplicate.data["jobId"] == job_id, "Repeated upload created a job")
        admin.request("POST", f"/api/admin/jobs/{job_id}/retry", expected=(409,))
        detail = admin.request("GET", f"/api/admin/documents/{document_id}").data
        require(marker in detail["rawContent"], "Active raw Markdown missing")
        chunks = admin.request("GET", f"/api/admin/documents/{document_id}/chunks?page=1&size=100").data
        require(chunks["total"] == 1 and chunks["items"][0]["versionId"] == version
                and marker in chunks["items"][0]["embeddingText"], "Unexpected fixture chunk metadata")
        old_match = get_case_hits(admin, marker, source, version)[0]
        check_chunk(app, old_match, True)
        progress("published, deduplicated and searchable in three modes", upload)

        post = check_answer(visitor, question, 37, version, source, pre.data["sessionId"])
        session_id = post.data["sessionId"]
        other_visitor = Visitor(args.visitor_url)
        other_visitor.ask(question, session_id, expected=(403, 404), wait_for_limit=True)
        progress("visitor answer with active citations and session isolation", post)

        long_code = "line for the parser to reject\n" * 3000
        oversized_code_block = f"\n\n```text\n{long_code}```\n"
        broken = admin.upload("probe.md", original + oversized_code_block.encode("utf-8"),
                              expected=(202,), **fields)
        failed = admin.wait_job(broken.data["jobId"], timeout=args.job_timeout, expected="FAILED")
        require(failed.get("errorCode", "").startswith("CODE_BLOCK_TOO_LARGE"),
                "The intended fenced code parsing failure did not occur")
        active_version(admin, document_id, version)
        retry = admin.request("POST", f"/api/admin/jobs/{failed['jobId']}/retry", expected=(200, 202))
        admin.wait_job(retry.data["jobId"], timeout=args.job_timeout, expected="FAILED")
        active_version(admin, document_id, version)
        check_chunk(app, old_match, True)
        progress("failing update and retry preserve the previous active version", retry)

        update = admin.upload("probe.md", updated, expected=(202,), **fields)
        new_version = admin.wait_job(update.data["jobId"], timeout=args.job_timeout)["versionId"]
        require(new_version != version and update.data["documentId"] == document_id,
                "Valid update did not replace the version on the logical document")
        active_version(admin, document_id, new_version)
        get_case_hits(admin, marker, source, new_version)
        check_chunk(app, old_match, False)
        refreshed = check_answer(visitor, question, 53, new_version, source, session_id)
        progress("new version replaces old answers and evidence in the same session", refreshed)

        offline = admin.request("POST", f"/api/admin/documents/{document_id}/offline")
        active_version(admin, document_id, None)
        get_case_hits(admin, marker, source)
        check_refusal(visitor, question, session_id)
        check_refusal(Visitor(args.visitor_url), question)
        duplicate = admin.upload("probe.md", updated, expected=(200, 409), **fields)
        active_version(admin, document_id, None)
        progress("offline removes evidence for new and existing sessions; duplicate cannot restore", offline)

        reimport = admin.upload("probe.md", updated, expected=(202,), reimport="true", **fields)
        restored = admin.wait_job(reimport.data["jobId"], timeout=args.job_timeout)["versionId"]
        require(duplicate.data.get("jobId") != reimport.data["jobId"], "Reimport reused duplicate job")
        active_version(admin, document_id, restored)
        get_case_hits(admin, marker, source, restored)
        check_answer(visitor, question, 53, restored, source, session_id)
        progress("explicit reimport publishes searchable evidence", reimport)
    finally:
        if document_id:
            handling_failure = sys.exc_info()[0] is not None
            try:
                admin.request("POST", f"/api/admin/documents/{document_id}/offline")
                active_version(admin, document_id, None)
            except CheckError as error:
                if not handling_failure:
                    raise
                print(f"Fixture cleanup failed for document {document_id}: {error}", file=sys.stderr)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--admin-url", default="http://127.0.0.1:8082")
    parser.add_argument("--visitor-url", default="http://127.0.0.1:8081")
    parser.add_argument("--app-url", default="http://127.0.0.1:8080")
    parser.add_argument("--job-timeout", type=int, default=120)
    parser.add_argument("--app-key-env", default="PLATFORM_API_KEY")
    parser.add_argument("--run-kind", required=True, choices=["real", "mock"])
    args = parser.parse_args()
    app_key = os.getenv(args.app_key_env)
    if not app_key or args.job_timeout < 1:
        parser.error("Provide the platform app key through --app-key-env and a positive job timeout")
    print(f"Smoke run: {args.run_kind}", flush=True)
    try:
        run(args, app_key)
    except (CheckError, KeyError, TypeError, ValueError) as error:
        print(f"Smoke failed: {error}", file=sys.stderr)
        return 1
    print("Smoke passed; fixture left offline.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
