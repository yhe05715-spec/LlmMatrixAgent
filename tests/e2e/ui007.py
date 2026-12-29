"""007 browser checks with local frontend servers and deterministic API fixtures."""
import json
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

ADMIN = "http://127.0.0.1:5173"
AGENT = "http://127.0.0.1:5174"
SCREENSHOTS = Path(".local/ui007")
SOURCE = "https://www.engagelab.com/zh_CN/docs/marketing-automation/Product-Overview"


def admin_ui(page):
    fixtures = [
        dict(id="62bac8fb-71f3-4a96-bc7c-000000000001", code="jpush-public", name="极光推送", description="", status="ENABLED",
             revision=1, documentCount=10, applicationCount=1),
        dict(id="62bac8fb-71f3-4a96-bc7c-000000000002", code="ma", name="MA 智能营销", description="", status="ENABLED",
             revision=1, documentCount=0, applicationCount=1),
        dict(id="62bac8fb-71f3-4a96-bc7c-000000000003", code="ma-old", name="历史营销库", description="", status="DISABLED",
             revision=1, documentCount=1, applicationCount=0),
    ]
    page.route("**/bases", lambda route: route.fulfill(json=fixtures))
    page.goto(ADMIN)
    expect(page.get_by_role("table", name="知识库", exact=True)).to_be_visible()
    expect(page.locator(".catalog-detail h2")).to_have_text("极光推送")
    assert page.locator(".sidebar").evaluate("e => getComputedStyle(e).backgroundColor") == "rgb(16, 38, 64)"
    page.screenshot(path=SCREENSHOTS / "admin.png")
    page.get_by_role("button", name="空知识库 1").click()
    expect(page.locator("tbody tr")).to_have_count(1)
    expect(page.locator(".catalog-detail h2")).to_have_text("MA 智能营销")
    expect(page.locator(".catalog-detail").get_by_text("前往文档导入")).to_be_visible()
    page.get_by_role("button", name="全部 3").click()
    page.get_by_role("searchbox").fill("ma-old")
    expect(page.locator(".catalog-detail h2")).to_have_text("历史营销库")
    expect(page.locator(".catalog-detail").get_by_text("前往文档导入")).to_have_count(0)
    page.get_by_role("searchbox").fill("not-found")
    expect(page.locator(".catalog-detail")).to_have_count(0)
    page.get_by_role("button", name="清除筛选").click()
    page.get_by_role("combobox", name="按状态筛选").select_option("DISABLED")
    expect(page.locator("tbody tr")).to_have_count(1)
    page.get_by_role("link", name="设置 历史营销库").click()
    expect(page.locator(".base-tabs [aria-current=page]")).to_have_text("设置")
    page.goto(ADMIN)
    page.get_by_role("button", name="新建知识库").click()
    expect(page.get_by_role("dialog")).to_be_visible()
    page.keyboard.press("Escape")
    page.set_viewport_size({"width": 390, "height": 760})
    assert page.evaluate("document.documentElement.scrollWidth === innerWidth")
    expect(page.locator(".catalog-detail")).to_be_visible()


def chat_ui(page):
    ma_turns = []
    chat_calls = []
    progress = dict(stage="accepted", message="已接收", elapsedMs=0)
    page.route("**/api/support/visitor", lambda route: route.fulfill(
        json={"visitorId": "46301000-cf09-4d33-82b7-a75bae7092c1"}))

    def harness(route):
        data = route.request.post_data_json
        if data["action"] == "list":
            items = [dict(sessionId="ma-session", title=ma_turns[0]["question"],
                          updated=1760100000000, version=len(ma_turns), count=len(ma_turns))] if ma_turns else []
            route.fulfill(json={"items": items})
        elif data["action"] == "detail":
            assert data["sessionId"] == "ma-session"
            route.fulfill(json=dict(sessionId="ma-session", version=len(ma_turns), turns=ma_turns))
        else:
            route.fulfill(status=400)

    def stream(route):
        data = route.request.post_data_json
        chat_calls.append(data)
        answer = dict(answer="这是界面验证使用的引用回答。[1]", status="ANSWERED", requestId="ui007",
                      sessionId="ma-session" if data.get("agent") == "ma" else "jpush-session",
                      citations=[dict(chunkId="chunk", versionId="version", title="产品概述",
                                      section="概述", sourceUrl=SOURCE)])
        if data.get("agent") == "ma":
            answer.update(turnId=data["turnId"], version=len(ma_turns) + 1)
            ma_turns.append(dict(turnId=data["turnId"], question=data["question"], answer=answer, progress=[progress]))
        frames = [("progress", progress), ("delta", {"text": "正在生成"}), ("done", answer)]
        route.fulfill(content_type="text/event-stream", body="".join(
            f"event: {event}\ndata: {json.dumps(payload)}\n\n" for event, payload in frames))

    page.route("**/api/support/harness", harness)
    page.route("**/api/support/chat/stream", stream)
    page.goto(AGENT)
    recent = page.get_by_role("navigation", name="最近会话")
    chat = page.locator(".main-chat:visible")

    def send(question):
        box = chat.get_by_role("textbox", name="你的问题")
        box.fill(question)
        box.press("Enter")
        expect(chat.locator(".answer-body:not(.stream-partial)").last).to_contain_text("引用回答")

    send("极光推送怎么接入？")
    expect(recent.get_by_role("button", name="极光推送怎么接入？")).to_have_attribute("aria-current", "true")
    page.get_by_role("button", name="EngageLab MA 客服").click()
    expect(recent.get_by_role("button", name="极光推送怎么接入？")).to_have_count(0)
    send("MA 是什么？")
    page.reload()
    expect(recent.get_by_role("button", name="MA 是什么？")).to_have_attribute("aria-current", "true")
    expect(chat.locator("a.citation")).to_have_attribute("href", SOURCE)
    chat.locator(".chat-trace summary").click()
    expect(chat.locator(".trace-steps")).to_be_visible()
    assert len(chat_calls) == 2
    page.screenshot(path=SCREENSHOTS / "agent.png")
    page.get_by_role("button", name="新会话", exact=True).click()
    expect(chat.locator(".welcome")).to_be_visible()
    recent.get_by_role("button", name="MA 是什么？").click()
    expect(chat.locator(".opening-question")).to_have_text("MA 是什么？")
    page.set_viewport_size({"width": 390, "height": 760})
    expect(recent).not_to_be_visible()
    chat.get_by_role("button", name="历史会话").click()
    expect(chat.get_by_role("dialog")).to_be_visible()
    assert page.evaluate("document.documentElement.scrollWidth === innerWidth")
    page.goto(AGENT + "/embed/ma")
    expect(page.get_by_role("button", name="重置对话")).to_be_visible()
    assert len(chat_calls) == 2


if __name__ == "__main__":
    SCREENSHOTS.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel="msedge")
        for run in (admin_ui, chat_ui):
            page = browser.new_page(viewport={"width": 1440, "height": 900})
            errors = []
            page.on("pageerror", lambda error: errors.append(str(error)))
            run(page)
            assert not errors, errors
            page.close()
            print(f"PASS {run.__name__}")
