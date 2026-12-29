"""Exercise the real local management UI, multi-library retrieval and two MA entrypoints."""
from playwright.sync_api import sync_playwright


def ask(page, root, text):
    box = root.get_by_role("textbox", name="你的问题")
    box.fill(text)
    with page.expect_response(lambda r: r.url.endswith("/api/support/chat/stream"), timeout=190000) as pending:
        box.press("Enter")
    response = pending.value
    assert response.headers["content-type"].startswith("text/event-stream")
    assert response.ok
    # Chromium does not retain the body of a live event stream. Verify rendered results.
    root.locator(".answer .request-id").last.wait_for(timeout=190000)
    links = root.locator(".answer a.citation")
    answer = {"answer": root.locator(".answer-body").last.inner_text(),
              "citations": [{"sourceUrl": link.get_attribute("href")} for link in links.all()]}
    root.locator(".chat-trace summary").last.click()
    root.locator(".trace-hits").last.wait_for()
    assert root.locator(".trace-query").count() > 0
    assert answer["citations"]
    for c in answer["citations"]:
        assert c["sourceUrl"].startswith("https://www.engagelab.com/zh_CN/docs/marketing-automation/")
    print(response.headers.get("x-request-id"), len(answer["citations"]), "MA references")
    return answer


if __name__ == "__main__":
    with sync_playwright() as driver:
        browser = driver.chromium.launch(channel="msedge", headless=True)
        page = browser.new_page(viewport={"width": 1366, "height": 840})
        errors = []
        page.on("pageerror", lambda e: errors.append(type(e).__name__))
        page.goto("http://127.0.0.1:5173/")
        page.get_by_text("ma-journey", exact=True).wait_for()
        page.goto("http://127.0.0.1:5173/#/retrieval")
        choices = page.locator('input[type="checkbox"]')
        choices.first.wait_for()
        for choice in choices.all():
            choice.set_checked("MA " in choice.locator("..").inner_text())
        page.locator("textarea").fill("如何创建自定义事件，如何创建用户旅程？")
        with page.expect_response(lambda r: r.url.endswith("/api/admin/retrieval-tests")) as pending:
            page.locator('button[type="submit"]').click()
        response = pending.value
        scope = response.request.post_data_json["baseIds"]
        assert response.ok and len(scope) == 4 and response.json()["items"]
        assert all(i["baseId"] in scope for i in response.json()["items"])
        print("Admin retrieval returned only selected libraries")
        page.goto("http://127.0.0.1:5174/")
        page.get_by_text("EngageLab MA 客服", exact=True).first.click()
        provider = ask(page, page, "要接入额外的第三方通道该找谁？")
        assert "商务" in provider["answer"] or "销售" in provider["answer"]
        assert any("engage-channel" in c["sourceUrl"] for c in provider["citations"])
        page.goto("http://127.0.0.1:5174/demo/ma")
        page.get_by_role("button", name="咨询 MA 客服").first.click()
        widget = page.frame_locator("iframe")
        result = ask(page, widget, "ma旅程怎么用？")
        assert any("create-Journey" in c["sourceUrl"] for c in result["citations"])
        assert not errors, errors
        browser.close()
