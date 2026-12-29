"""011 only. Inspect the active local developer center using real table previews."""
import requests
from playwright.sync_api import expect, sync_playwright

ADMIN = "http://127.0.0.1:8082/api/admin/developer/"
UI = "http://127.0.0.1:5173/#/developer"
HEADERS = {"X-Matrix-UI": "admin"}
HIDDEN = {"raw_content", "content", "embedding", "embedding_text", "payload", "owner_key",
          "secret_digest", "request_hash", "fingerprint", "memory", "details", "canonical_url"}


def api(path, params=None):
    return requests.get(ADMIN + path, headers=HEADERS, params=params, timeout=8)


def check_api():
    schema = api("schema")
    schema.raise_for_status()
    tables = schema.json()
    assert len(tables) == 14
    for table in tables:
        assert table["dataAvailable"], table["name"]
        response = api("schema/" + table["name"] + "/rows", {"size": 2})
        response.raise_for_status()
        assert response.headers["Cache-Control"] == "no-store"
        data = response.json()
        assert data["page"] == 1 and data["size"] == 2 and len(data["rows"]) <= 2
        assert HIDDEN.isdisjoint(column["name"] for column in data["columns"])
        for row in data["rows"]:
            assert HIDDEN.isdisjoint(row)
    path = "schema/knowledge_chunk/rows"
    first = api(path, {"size": 1}).json()
    second = api(path, {"size": 1, "page": 2}).json()
    assert first["hasNext"] and first["rows"][0]["id"] != second["rows"][0]["id"]
    assert first["rows"][0]["embedding_dimensions"] == 1024
    assert api(path, {"page": 0}).status_code == 400
    assert api(path, {"size": 51}).status_code == 400
    assert api("schema/pg_authid/rows").status_code == 404
    assert requests.get(ADMIN + path, timeout=8).status_code == 403


def check_browser():
    with sync_playwright() as playwright, playwright.chromium.launch(channel="msedge") as browser:
        page = browser.new_page(viewport={"width": 1440, "height": 900})
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.goto(UI)
        page.get_by_role("button", name="数据模型", exact=True).click()
        page.get_by_role("button", name="knowledge_chunk", exact=True).click()
        page.get_by_role("button", name="表数据", exact=True).click()
        expect(page.get_by_role("table", name="knowledge_chunk 数据")).to_be_visible()
        expect(page.get_by_role("columnheader", name="向量维度 embedding_dimensions", exact=True)).to_be_visible()
        expect(page.get_by_text("待补充中文说明", exact=True)).to_have_count(0)
        page.get_by_role("button", name="查看第 1 条记录", exact=True).click()
        expect(page.get_by_role("region", name="记录详情")).to_contain_text("向量维度")
        page.get_by_label("每页行数").select_option("10")
        expect(page.get_by_text("第 1 页 · 10 条")).to_be_visible()
        page.get_by_role("button", name="下一页").click()
        expect(page.get_by_text("第 2 页 · 10 条")).to_be_visible()
        page.get_by_role("button", name="上一页").click()
        expect(page.get_by_text("第 1 页 · 10 条")).to_be_visible()
        page.get_by_role("button", name="flyway_schema_history", exact=True).click()
        expect(page.get_by_role("table", name="flyway_schema_history 数据")).to_be_visible()
        page.get_by_role("button", name="表结构", exact=True).click()
        expect(page.get_by_role("heading", name="数据库约束")).to_be_visible()
        expect(page.get_by_role("cell", name="迁移执行序号", exact=True)).to_be_visible()
        page.get_by_role("searchbox").fill("向量化配置")
        expect(page.get_by_role("button", name="knowledge_base", exact=True)).to_be_visible()
        assert not errors, errors


if __name__ == "__main__":
    check_api()
    check_browser()
    print("PASS 011 all table previews, pagination, redaction and browser checks")
