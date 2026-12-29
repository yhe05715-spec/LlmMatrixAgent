"""003 only. Real visitor API and browser storage, deterministic SSE, no model calls."""
import json
import time
from uuid import UUID
from playwright.sync_api import sync_playwright, expect

ROOT = "http://127.0.0.1:5174"
VISITOR = ROOT + "/api/support/visitor"


def visitor(ctx):
    response = ctx.request.post(VISITOR, headers={"Origin": ROOT})
    assert response.status == 200 and response.headers["cache-control"] == "no-store"
    cookie = next(c for c in ctx.cookies() if c["name"] == "matrix_visitor")
    assert cookie["httpOnly"] and cookie["expires"] > time.time() + 29 * 86400
    value = response.json()["visitorId"]
    assert str(UUID(value)) == value and value != cookie["value"]
    return value


def run(browser):
    context = browser.new_context()
    page = context.new_page()
    page.set_default_timeout(5000)
    errors, calls = [], []
    page.on("pageerror", lambda e: errors.append(str(e)))

    def stream(route):
        data = route.request.post_data_json
        calls.append(data)
        if data["question"] == "expired":
            return route.fulfill(status=404, json={"message": "expired"})
        body = 'event: progress\ndata: {"stage":"accepted","message":"ok","elapsedMs":0}\n\n'
        body += 'event: delta\ndata: {"text":"partial"}\n\n'
        if data["question"] != "interrupt":
            answer = dict(sessionId=data.get("sessionId", "session-" + str(len(calls))),
                          requestId="trace-" + str(len(calls)), answer="reply " + data["question"],
                          status="ANSWERED", citations=[dict(chunkId="ch", versionId="v", title="Title",
                          section="Section", sourceUrl="https://www.engagelab.com/docs/marketing-automation/")])
            body += "event: done\ndata: " + json.dumps(answer) + "\n\n"
        route.fulfill(content_type="text/event-stream", body=body)

    page.route("**/api/support/chat/stream", stream)
    page.goto(ROOT)
    ma = page.locator(".ma-chat")
    page.locator(".side-agent").last.click()
    first = visitor(context)
    assert first == visitor(context) and first != visitor(browser.new_context())
    assert context.request.post(VISITOR, headers={"Origin": "https://example.org"}).status == 403

    def send(text):
        box = ma.locator("textarea")
        box.fill(text)
        box.press("Enter")
        ma.locator(".turn").last.locator(".answer-body:not(.stream-partial)").wait_for()

    send("first")
    page.reload()
    expect(ma.locator(".answer-body")).to_have_text("reply first")
    expect(ma.locator("a.citation")).to_have_count(1)
    expect(ma.locator(".chat-trace")).to_have_count(1)
    assert visitor(context) == first and len(calls) == 1
    send("follow")
    assert calls[-1]["sessionId"] == "session-1"
    ma.get_by_text("新会话").click()
    page.reload()
    expect(ma.locator(".welcome")).to_be_visible()
    send("second")
    assert "sessionId" not in calls[-1]
    history = ma.locator(".history-button")
    history.click()
    expect(ma.locator(".history-open")).to_have_count(2)
    ma.locator(".history-open").filter(has_text="first").click()
    expect(ma.locator(".turn")).to_have_count(2)
    page.locator(".side-agent").first.click()
    expect(page.locator(".main-chat:visible .turn")).to_have_count(0)
    page.locator(".side-agent").last.click()
    send("interrupt")
    expect(ma.locator(".retry-button")).to_be_visible()
    page.reload()
    expect(ma.locator(".turn")).to_have_count(2)
    send("expired")
    expect(ma.locator(".retry-button")).to_be_visible()
    page.reload()
    expect(ma.locator(".turn")).to_have_count(2)
    send("restart")
    assert "sessionId" not in calls[-1]
    page.goto(ROOT + "/embed/ma")
    page.set_viewport_size({"width": 360, "height": 670})
    expect(ma.locator(".turn")).to_have_count(3)
    history.click()
    page.on("dialog", lambda d: d.accept())
    ma.locator(".history-item.current button[aria-label=删除会话]").click()
    expect(ma.locator(".history-open")).to_have_count(1)
    page.reload()
    expect(ma.locator(".welcome")).to_be_visible()
    history.click()
    expect(ma.locator(".history-open")).to_have_count(1)
    context.clear_cookies()
    page.reload()
    history.click()
    expect(ma.locator(".history-open")).to_have_count(0)
    assert visitor(context) != first and not errors, errors
    print("003 PASS: identity, isolation, reload, resume, new, switch, interruption, expiry, embed, delete, rotation")


def storage_cases(browser):
    page = browser.new_page()
    page.set_default_timeout(5000)
    page.goto(ROOT + "/embed/ma")
    ma = page.locator(".ma-chat")
    ma.wait_for()
    page.evaluate("""() => {
      const base = Object.keys(localStorage).find(k => k.endsWith('.ready')).slice(0, -5) + 'ma.'
      localStorage.setItem(base + 'thread.bad', '{')
      localStorage.setItem(base + 'thread.old', JSON.stringify({
        id: 'old', updated: Date.now() - 31 * 86400000,
        turns: [{ question: 'old', progress: [], answer: {
          answer: 'obsolete', status: 'ANSWERED', requestId: 'test', citations: []
        }}]
      }))
      localStorage.setItem(base + 'current', 'old')
    }""")
    page.reload()
    expect(ma.locator(".welcome")).to_be_visible()
    assert page.evaluate("Object.keys(localStorage).every(k => !k.includes('.thread.'))")
    page.add_init_script("Object.defineProperty(window, 'localStorage', {get(){ throw Error('blocked') }})")
    page.reload()
    expect(ma.locator(".privacy-note")).to_contain_text("本地历史不可用")
    ma.locator("textarea").fill("test")
    expect(ma.locator("button.send")).to_be_enabled()
    print("003 PASS: corrupt, expired and blocked storage")


if __name__ == "__main__":
    with sync_playwright() as driver:
        browser = driver.chromium.launch(channel="msedge", headless=True)
        storage_cases(browser)
        run(browser)
