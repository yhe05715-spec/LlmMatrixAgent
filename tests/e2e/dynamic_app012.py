"""012 only. Local test DB, management UI, and the existing public platform APIs."""
import os
from uuid import uuid4

import requests
from playwright.sync_api import expect, sync_playwright

ADMIN = "http://127.0.0.1:8082/api/admin"
PLATFORM = "http://127.0.0.1:8080"
UI = "http://127.0.0.1:5173/#/applications"
MANAGEMENT = {"X-Matrix-UI": "admin", "Origin": "http://127.0.0.1:5173"}


def admin(method, path, payload=None, expected=200):
    response = requests.request(method, ADMIN + path, headers=MANAGEMENT, json=payload, timeout=10)
    assert response.status_code == expected, (path, response.status_code)
    return response


def call(path, key, body, expected=200):
    response = requests.post(PLATFORM + path, headers={"Authorization": "Bearer " + key}, json=body, timeout=60)
    assert response.status_code == expected, (path, response.status_code)
    return response.json()


def browser_create(code, name, base_name):
    with sync_playwright() as pw, pw.chromium.launch(channel="msedge") as browser:
        page = browser.new_page(viewport={"width": 1440, "height": 900})
        page.goto(UI)
        page.get_by_role("button", name="新建应用").click()
        page.get_by_label("应用名称").fill(name)
        page.get_by_label("应用编码").fill(code)
        page.get_by_role("button", name="创建应用", exact=True).click()
        expect(page.get_by_role("heading", name=name, exact=True)).to_be_visible()
        page.get_by_role("checkbox", name=base_name, exact=False).check()
        page.get_by_role("button", name="保存绑定", exact=True).click()
        expect(page.get_by_role("list", name="实际可用知识库")).to_contain_text(base_name)
        page.get_by_role("button", name="签发凭证", exact=True).click()
        page.get_by_label("凭证名称").fill("012 专项调用")
        page.get_by_role("dialog").get_by_role("button", name="确认", exact=True).click()
        key = page.get_by_label("新凭证明文").input_value()
        assert key.startswith("lma_")
        page.get_by_role("dialog").get_by_role("button", name="关闭", exact=True).click()
        expect(page.get_by_role("dialog", name="复制新凭证")).not_to_be_visible()
        return key


def run():
    bases = admin("GET", "/bases").json()
    granted = next(row for row in bases if row["code"] == "ma-journey" and row["status"] == "ENABLED")
    other = next(row for row in bases if row["code"] == "jpush-public")
    code = "access012-" + uuid4().hex[:10]
    name = "动态应用 012 " + code[-4:]
    try:
        key = browser_create(code, name, granted["name"])
        app = next(row for row in admin("GET", "/applications").json() if row["code"] == code)
        path = "/applications/" + app["id"]
        listing = admin("GET", path + "/credentials")
        assert listing.headers["Cache-Control"] == "no-store"
        assert key not in listing.text and "secret_digest" not in listing.text
        assert requests.get(ADMIN + path + "/credentials", timeout=8).status_code == 403
        credential_id = listing.json()[0]["id"]
        credential = path + "/credentials/" + credential_id
        query = {"query": "如何创建用户旅程并添加工作流组件", "baseIds": [granted["id"]]}
        result = call("/api/v1/retrievals", key, query)
        assert result["items"] and all(hit["baseId"] == granted["id"] for hit in result["items"])
        hit = result["items"][0]
        refs = {"items": [{"chunkId": hit["chunkId"], "versionId": hit["versionId"]}]}
        assert call("/api/v1/evidence/check", key, refs)["valid"]
        call("/api/v1/retrievals", key, {**query, "baseIds": [other["id"]]}, 403)
        call("/api/v1/harness", key, {}, 403)
        generation = {"model": "public-chat", "messages": [{"role": "user", "content": "请回复 OK。"}], "max_tokens": 16}
        call("/v1/chat/completions", key, {**generation, "model": "private-test"}, 403)
        assert call("/v1/chat/completions", key, generation)["choices"]
        for env in ("MATRIX_012_MA_KEY", "MATRIX_012_JPUSH_KEY"):
            if os.getenv(env):
                assert "valid" in call("/api/v1/evidence/check", os.environ[env], refs)
        other_app = next(row for row in admin("GET", "/applications").json() if row["code"] == "jpush-support")
        admin("POST", "/applications/" + other_app["id"] + "/credentials/" + credential_id + "/revoke", expected=404)
        returned = admin("POST", credential + "/rotate")
        assert returned.headers["Cache-Control"] == "no-store"
        rotated = returned.json()
        call("/api/v1/evidence/check", key, refs, 401)
        key = rotated["secret"]
        assert call("/api/v1/evidence/check", key, refs)["valid"]
        disabled = admin("PUT", path + "/status", {"enabled": False, "revision": app["revision"]}).json()
        call("/api/v1/evidence/check", key, refs, 401)
        admin("PUT", path + "/status", {"enabled": True, "revision": disabled["revision"]})
        assert call("/api/v1/evidence/check", key, refs)["valid"]
        admin("PUT", path + "/bases", {"revision": disabled["revision"] + 1, "baseIds": []})
        assert not call("/api/v1/evidence/check", key, refs)["valid"]
        admin("POST", path + "/credentials/" + rotated["credential"]["id"] + "/revoke")
        call("/api/v1/evidence/check", key, refs, 401)
        print("PASS 012 UI create + bind + issue, public generation, retrieval and evidence isolation, rotate, disable and revoke")
        return code
    finally:
        app = next((row for row in admin("GET", "/applications").json() if row["code"] == code), None)
        if app and app["enabled"]:
            admin("PUT", "/applications/" + app["id"] + "/status", {"enabled": False, "revision": app["revision"]})


if __name__ == "__main__":
    run()
