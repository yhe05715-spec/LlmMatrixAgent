"""010 only. Local API and browser checks, using MA's built-in clarification to avoid model calls."""
import json
from uuid import uuid4

import requests
from playwright.sync_api import expect, sync_playwright

ADMIN = "http://127.0.0.1:8082/api/admin/developer/"
PLATFORM = "http://127.0.0.1:5173/"
AGENT = "http://127.0.0.1:5174"
HEADERS = {"X-Matrix-UI": "admin"}


def diagnostic(path):
    response = requests.get(ADMIN + path, headers=HEADERS, timeout=8)
    response.raise_for_status()
    assert response.headers["Cache-Control"] == "no-store"
    return response.json()


def boundaries():
    for headers in ({}, {**HEADERS, "Origin": "https://example.com"},
                    {**HEADERS, "X-Forwarded-For": "192.0.2.1"}):
        assert requests.get(ADMIN + "status", headers=headers, timeout=8).status_code == 403
    assert requests.get("http://127.0.0.1:8080/api/admin/developer/status",
                        headers=HEADERS, timeout=8).status_code in {401, 403}
    assert requests.get(ADMIN + f"traces/{uuid4()}", headers=HEADERS, timeout=8).status_code == 404
    assert diagnostic("status")["enabled"]
    assert any(table["name"] == "knowledge_ingestion_stage" for table in diagnostic("schema"))
    assert diagnostic("models")["days"] == 7


def browser_checks(answer):
    with sync_playwright() as p, p.chromium.launch(channel="msedge") as browser:
        page = browser.new_page(viewport={"width": 1440, "height": 900})
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.goto(PLATFORM)
        page.get_by_role("link", name="开发者中心", exact=True).click()
        page.get_by_label("关联号", exact=True).fill(answer["requestId"])
        page.get_by_role("button", name="查询", exact=True).click()
        expect(page.get_by_text("COMPLETED · CLARIFICATION_REQUIRED", exact=False)).to_be_visible()
        page.get_by_text("本轮记忆前后对比", exact=True).click()
        expect(page.locator("details[open] pre")).to_contain_text("productChoice")
        page.get_by_role("button", name="查看会话记忆").click()
        expect(page.get_by_role("heading", name="当前会话记忆")).to_be_visible()
        expect(page.locator("pre")).to_contain_text("productChoice")

        page.get_by_role("button", name="数据模型", exact=True).click()
        page.get_by_label("按表名或字段搜索").fill("recorded_at")
        page.get_by_role("button", name="knowledge_ingestion_stage", exact=True).click()
        expect(page.get_by_role("cell", name="recorded_at", exact=True)).to_be_visible()
        page.get_by_role("button", name="入库追踪", exact=True).click()
        expect(page.get_by_role("heading", name="最近任务")).to_be_visible()
        page.locator(".developer-records button").first.click()
        expect(page.get_by_role("heading", name="任务与文档版本")).to_be_visible()
        page.get_by_role("button", name="模型调用", exact=True).click()
        expect(page.get_by_role("heading", name="最近 7 天模型用量")).to_be_visible()
        if page.get_by_label("估算模型").locator("option").count() > 1:
            page.get_by_label("估算模型").select_option(index=1)
            page.get_by_label("每百万输入 Token 单价").fill("1")
            page.get_by_label("每百万输出 Token 单价").fill("2")
            expect(page.get_by_text("已记录用量估算", exact=False)).to_be_visible()
        assert not errors, errors


def check_run():
    with requests.Session() as client:
        client.headers["Origin"] = AGENT
        client.post(AGENT + "/api/support/visitor", timeout=8).raise_for_status()
        request = dict(agent="ma", question="MA", turnId=str(uuid4()), version=0)
        response = client.post(AGENT + "/api/support/chat/stream", json=request, timeout=20)
        response.raise_for_status()
        frames = response.text.split("\n\n")
        done = next(frame for frame in frames if frame.startswith("event:done\n") or frame.startswith("event: done\n"))
        answer = json.loads(done.split("data:", 1)[1])
        assert answer["status"] == "CLARIFICATION_REQUIRED", answer["status"]
        session_id = answer["sessionId"]
        try:
            trace = diagnostic("traces/" + answer["requestId"])
            assert not trace["calls"], "The clarification unexpectedly used a model"
            run = trace["runs"][0]
            assert run["memory_diff"]["before"]["slots"] == {}
            assert run["memory_diff"]["after"]["slots"]["productChoice"]["value"] == "MA"
            assert {"payload", "owner_key", "question"}.isdisjoint(run)
            session = diagnostic("sessions/" + session_id)
            assert session["session"]["slots"]["productChoice"]["value"] == "MA"
            detail = client.post(AGENT + "/api/support/harness",
                                 json=dict(action="detail", agent="ma", sessionId=session_id), timeout=9)
            detail.raise_for_status()
            assert "diagnosticMemory" not in detail.json()["turns"][0]
            browser_checks(answer)
        finally:
            client.post(AGENT + "/api/support/harness",
                        json=dict(action="delete", agent="ma", sessionId=session_id), timeout=9).raise_for_status()
        cleaned = diagnostic("traces/" + answer["requestId"])["runs"][0]
        assert cleaned["payload_retained"] is False and "memory_diff" not in cleaned


if __name__ == "__main__":
    boundaries()
    check_run()
    print("PASS 010 developer center API, browser and cleanup")
