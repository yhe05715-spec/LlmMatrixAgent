"""013 only. Check actual PostgreSQL relation metadata and exact record navigation."""
from pathlib import Path

import requests
from playwright.sync_api import expect, sync_playwright

ADMIN = "http://127.0.0.1:8082/api/admin/developer/"
ORIGIN = "http://127.0.0.1:5173"
HEADERS = {"X-Matrix-UI": "admin"}


def get(path, params=None):
    response = requests.get(ADMIN + path, headers=HEADERS, params=params, timeout=8)
    response.raise_for_status()
    return response.json()


def rows(name, **params):
    return get("schema/" + name + "/rows", params)["rows"]


def api_checks():
    schema = {table["name"]: table for table in get("schema")}
    active = next(key for key in schema["knowledge_document"]["keys"]
                  if key["sourceColumns"] == ["id", "active_version_id"])
    assert active["target"] == "knowledge_document_version"
    assert active["targetColumns"] == ["document_id", "id"]
    assert any(key["sourceColumns"] == ["tenant_key", "application_id"]
               and key["targetColumns"] == ["tenant_key", "id"]
               for key in schema["application_knowledge_base"]["keys"])
    chunk = rows("knowledge_chunk")[0]
    version = rows("knowledge_document_version", match="id:" + chunk["version_id"])[0]
    document = rows("knowledge_document", match="id:" + version["document_id"])[0]
    composite = rows("knowledge_document_version",
                     match=["document_id:" + document["id"], "id:" + version["id"]])
    assert [item["id"] for item in composite] == [version["id"]]
    response = requests.get(ADMIN + "schema/knowledge_document_version/rows", headers=HEADERS,
                            params={"match": "raw_content:secret"}, timeout=8)
    assert response.status_code == 400
    assert requests.get(ADMIN + "schema/knowledge_document_version/rows",
                        headers=HEADERS, params={"match": "id:not-a-uuid"}, timeout=8).status_code == 400
    return chunk, version, document


def browser_checks(chunk, version, document):
    with sync_playwright() as playwright, playwright.chromium.launch(channel="msedge") as browser:
        page = browser.new_page(viewport={"width": 1440, "height": 960})
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.goto(ORIGIN + "/#/developer")
        page.get_by_role("button", name="数据模型", exact=True).click()
        page.get_by_role("button", name="knowledge_document", exact=True).click()
        page.get_by_role("button", name="关系图", exact=True).click()
        graph = page.get_by_role("region", name="数据库关系图")
        assert graph.locator(".developer-graph-node").count() >= 14
        graph.get_by_role("button", name="聚焦当前表").click()
        expect(graph.get_by_role("button", name="聚焦当前表")).to_have_attribute("aria-pressed", "true")
        expect(graph.locator(".developer-graph-node")).not_to_have_count(14)
        graph.get_by_role("button", name="当前生效的文档版本 ID", exact=False).click()
        expect(graph.locator(".developer-note")).to_contain_text("knowledge_document (id, active_version_id)")
        expect(graph.locator(".developer-note")).to_contain_text("knowledge_document_version (document_id, id)")
        screenshot = Path(".local/relationships013.png")
        if screenshot.parent.is_dir():
            page.screenshot(path=screenshot)

        page.get_by_role("button", name="harness_run", exact=True).click()
        graph.get_by_role("button", name="业务关联", exact=False).click()
        expect(graph.locator(".developer-note")).to_contain_text("model_call_log (trace_id)")

        page.get_by_role("button", name="knowledge_chunk", exact=True).click()
        graph.get_by_role("button", name="查看表数据", exact=True).click()
        preview = page.get_by_role("table", name="knowledge_chunk 数据")
        row = preview.get_by_role("row").filter(has=page.get_by_text(chunk["id"], exact=True))
        row.get_by_role("button", name="查看第 1 条记录", exact=True).click()
        details = page.get_by_role("region", name="记录详情")
        details.get_by_role("button", name="查看关联文档版本", exact=True).click()
        expect(page.get_by_role("table", name="knowledge_document_version 数据")).to_be_visible()
        expect(details).to_contain_text(version["id"])
        expect(page.get_by_label("关联筛选")).to_contain_text("id = " + version["id"])
        details.get_by_role("button", name="查看关联逻辑文档", exact=True).click()
        expect(details).to_contain_text(document["id"])
        if document.get("active_version_id"):
            expect(details).to_contain_text(document["active_version_id"])
            details.get_by_role("button", name="查看关联文档版本", exact=True).click()
            expect(page.get_by_label("关联筛选")).to_contain_text("document_id = " + document["id"])
            expect(details).to_contain_text(document["active_version_id"])
        page.get_by_role("button", name="清除关联筛选").click()
        expect(page.get_by_label("关联筛选")).to_have_count(0)

        page.set_viewport_size({"width": 390, "height": 800})
        page.get_by_role("button", name="关系图", exact=True).click()
        expect(graph).to_be_visible()
        assert page.evaluate("document.documentElement.scrollWidth === innerWidth")
        assert not errors, errors


if __name__ == "__main__":
    browser_checks(*api_checks())
    print("PASS 013 physical/logical relationships, exact record navigation and mobile scroll")
