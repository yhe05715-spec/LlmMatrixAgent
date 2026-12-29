"""009 offline interaction test. Pass a directory of local exports to verify actual snapshots."""
import argparse
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parents[2]
ENTRY = ROOT / "docs/learning/index.html"


def check(browser, snapshot_dir):
    page = browser.new_page(viewport={"width": 1440, "height": 900})
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.goto(ENTRY.as_uri())
    expect(page.locator("h2")).to_have_text("一次 MA 问答")
    page.get_by_role("button", name="修复前", exact=True).click()
    page.get_by_role("button", name="复核证据与生成").click()
    expect(page.locator("article pre")).to_contain_text("INSUFFICIENT_EVIDENCE")
    page.get_by_role("button", name="修复后", exact=True).click()
    expect(page.locator("article pre")).to_contain_text("PUBLIC_CHAT")
    for path in page.evaluate("Object.values(sourceLinks)"):
        assert (ENTRY.parent / path).is_file(), path
    page.get_by_role("link", name="knowledge_chunk", exact=True).click()
    expect(page.get_by_role("cell", name="vector(1024)", exact=True)).to_be_visible()
    page.get_by_role("link", name="knowledge_document_version", exact=True).click()
    expect(page.locator("h3")).to_have_text("knowledge_document_version")
    page.get_by_role("searchbox").fill("turn_id")
    expect(page.locator(".model-picker button")).to_have_count(1)
    page.get_by_role("button", name="harness_run", exact=True).click()
    expect(page.locator("h3")).to_have_text("harness_run")
    assert page.evaluate("window.learningSchema.length") == 12

    page.get_by_role("link", name="文档入库", exact=True).click()
    page.get_by_role("button", name="更新失败", exact=True).click()
    page.get_by_role("button", name="原子发布").click()
    expect(page.locator("article pre")).to_contain_text("V1")
    page.get_by_role("link", name="本地诊断", exact=True).click()
    file_input = page.locator("input[type=file]")
    if snapshot_dir:
        for file, text in [("trace.json", "deepseek-flash"), ("job.json", "1024"),
                           ("missing.json", "这个编号没有模型调用记录。")]:
            file_input.set_input_files(snapshot_dir / file)
            expect(page.get_by_text(text, exact=True)).to_be_visible()
        file_input.set_input_files(snapshot_dir / "before.json")
        expect(page.get_by_role("heading", name="执行阶段")).to_be_visible()
        expect(page.get_by_text("INSUFFICIENT_EVIDENCE", exact=True)).to_be_visible()
    file_input.set_input_files({"name": "bad.json", "mimeType": "application/json", "buffer": b"{}"})
    expect(page.get_by_role("status")).to_contain_text("无法导入")
    page.set_viewport_size({"width": 390, "height": 800})
    page.get_by_role("link", name="数据模型", exact=True).click()
    expect(page.locator("h2")).to_have_text("数据模型")
    assert page.evaluate("document.documentElement.scrollWidth === innerWidth")
    assert not errors, errors


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--snapshot-dir", type=Path)
    args = parser.parse_args()
    with sync_playwright() as playwright:
        with playwright.chromium.launch(channel="msedge") as browser:
            check(browser, args.snapshot_dir)
    print("PASS 009 learning lab")
