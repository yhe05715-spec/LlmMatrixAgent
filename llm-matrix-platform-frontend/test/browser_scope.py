"""Run against a local frontend with Python Playwright and Microsoft Edge installed."""

import argparse
from urllib.parse import parse_qs, urlparse

from playwright.sync_api import Route, expect, sync_playwright


JOURNEY = "10000000-0000-0000-0000-000000000001"
EVENTS = "10000000-0000-0000-0000-000000000002"
SOURCE = "https://example.invalid/ma-fixture"


def base(base_id, name, code):
    return dict(
        id=base_id, name=name, code=code, description="", status="ENABLED",
        revision=1, documentCount=1, applicationCount=0,
    )


def document(base_id, title):
    document_id = "20000000-0000-0000-0000-" + base_id[-12:]
    return dict(
        documentId=document_id, baseId=base_id, sourceUrl=SOURCE, title=title,
        state="ACTIVE", activeVersionId="version-1",
        latestJob=dict(jobId="job-1", documentId=document_id, versionId="version-1", status="SUCCEEDED"),
    )


def test_scope(url):
    delayed_documents = []
    delayed_search = []
    search_scopes = []
    paths = []
    journey = document(JOURNEY, "Journey document")
    events = document(EVENTS, "Events document")
    retrieval = dict(
        items=[dict(
            chunkId="chunk-1", versionId="version-1", baseId=EVENTS, baseName="Events",
            title="Fresh result", section="Fixture section", sourceUrl=SOURCE,
            content="Fixture evidence", rank=1, reason="HYBRID",
        )],
        stageMs={"vector": 5}, latencyMs=6,
    )

    def respond(route: Route):
        request = urlparse(route.request.url)
        path = request.path.removeprefix("/api/admin")
        base_id = parse_qs(request.query).get("baseId", [None])[0]
        paths.append((path, base_id))
        if path == "/bases":
            route.fulfill(json=[base(JOURNEY, "Journey", "ma-journey"), base(EVENTS, "Events", "ma-events")])
        elif path == "/documents" and base_id == JOURNEY:
            delayed_documents.append(route)
        elif path == "/documents" and base_id == EVENTS:
            route.fulfill(json={"items": [events], "total": 1})
        elif path == "/documents/" + events["documentId"] and base_id == EVENTS:
            route.fulfill(json={"document": events, "rawContent": "# Events source"})
        elif path == "/documents/" + journey["documentId"] and base_id == EVENTS:
            route.fulfill(status=404, json={"message": "Document is outside the selected base"})
        elif path == "/retrieval-tests":
            search_scopes.append(route.request.post_data_json["baseIds"])
            if len(search_scopes) == 1:
                delayed_search.append(route)
            else:
                route.fulfill(json=retrieval)
        else:
            route.fulfill(status=400, json={"message": "Missing or unexpected scope"})

    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel="msedge", headless=True)
        page = browser.new_page()
        page.set_default_timeout(8000)
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.route("**/api/admin/**", respond)
        page.goto(url)

        with page.expect_request(lambda request: "/documents?baseId=" + JOURNEY in request.url):
            page.get_by_role("link", name="进入 Journey").click()
        page.evaluate("(id) => location.hash = '/bases/' + id + '/documents'", EVENTS)
        expect(page.get_by_role("button", name="Events document")).to_be_visible()
        stale_document_url = delayed_documents[0].request.url
        with page.expect_event("requestfinished", predicate=lambda request: request.url == stale_document_url):
            delayed_documents[0].fulfill(json={"items": [journey], "total": 1})
        expect(page.get_by_role("button", name="Journey document")).to_have_count(0)
        page.get_by_role("button", name="Events document").click()
        expect(page.get_by_text("# Events source")).to_be_visible()

        page.evaluate("path => location.hash = path", f"/bases/{EVENTS}/documents/{journey['documentId']}")
        expect(page.get_by_role("alert")).to_contain_text("Document is outside the selected base")
        expect(page.get_by_text("# Events source")).to_have_count(0)

        page.get_by_role("navigation", name="工作区").get_by_role("link", name="检索测试").click()
        scope = page.get_by_role("group", name="检索范围")
        scope.get_by_role("checkbox", name="Journey").check()
        scope.get_by_role("checkbox", name="Events").check()
        page.get_by_label("测试问题").fill("Which event starts a journey?")
        with page.expect_request("**/retrieval-tests"):
            page.get_by_role("button", name="运行检索").click()
        scope.get_by_role("checkbox", name="Journey").uncheck()
        stale_hits = [{**item, "title": "Stale result"} for item in retrieval["items"]]
        stale_retrieval_url = delayed_search[0].request.url
        with page.expect_event("requestfinished", predicate=lambda request: request.url == stale_retrieval_url):
            delayed_search[0].fulfill(json={**retrieval, "items": stale_hits})
        expect(page.get_by_text("Stale result")).to_have_count(0)
        page.get_by_role("button", name="运行检索").click()
        expect(page.get_by_text("Fresh result")).to_be_visible()
        expect(page.get_by_text("Stale result")).to_have_count(0)

        assert ("/documents", JOURNEY) in paths and ("/documents", EVENTS) in paths
        assert search_scopes == [[JOURNEY, EVENTS], [EVENTS]]
        assert not errors, errors
        browser.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://127.0.0.1:5173/")
    test_scope(parser.parse_args().url)
    print("Admin browser scope checks passed with mocked responses.")
