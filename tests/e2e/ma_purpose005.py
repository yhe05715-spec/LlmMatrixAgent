"""005: one public MA generation after reloading a pending clarification."""
from playwright.sync_api import sync_playwright, expect

with sync_playwright() as pw:
    browser = pw.chromium.launch(channel="msedge", headless=True)
    page = browser.new_page()
    page.set_default_timeout(10000)
    page.goto("http://127.0.0.1:5174/embed/ma")
    composer = page.locator("textarea")
    composer.fill("MA")
    composer.press("Enter")
    expect(page.locator(".answer-body")).to_contain_text("产品用途")
    try:
        page.reload()
        expect(page.locator(".answer-body")).to_contain_text("产品用途")
        composer.fill("产品用途")
        composer.press("Enter")
        answer = page.locator(".turn").nth(1)
        answer.locator(".chat-trace summary").click()
        expect(answer.locator(".trace-query")).to_contain_text("Marketing Automation 营销自动化是什么？")
        expect(answer.locator(".answer-body:not(.stream-partial)")).to_contain_text("营销自动化",timeout=70000)
        assert answer.locator("a.citation").first.get_attribute("href").split("#")[0] == (
            "https://www.engagelab.com/zh_CN/docs/marketing-automation/Product-Overview")
        page.reload()
        expect(page.locator(".question")).to_have_text(["MA", "产品用途"])
        expect(page.locator(".answer-body").last).to_contain_text("营销自动化")
        print("005 PASS: MA clarification persisted, purpose query expanded, definition cited, original messages restored")
    finally:
        page.locator(".history-button").click()
        page.on("dialog",lambda d: d.accept())
        page.get_by_label("删除服务端会话").click()
        expect(page.locator(".history-open")).to_have_count(0)
