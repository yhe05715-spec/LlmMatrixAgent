"""Only the 005 bare alias flow, including a delayed restore. No model call required."""
from playwright.sync_api import sync_playwright, expect

with sync_playwright() as pw:
    browser = pw.chromium.launch(channel='msedge', headless=True)
    page = browser.new_page()
    page.set_default_timeout(8000)
    blocked = []

    def pause_list(route):
        if route.request.post_data_json['action'] == 'list' and not blocked:
            blocked.append(route)
        else:
            route.continue_()

    page.route('**/api/support/harness',pause_list)
    page.goto('http://127.0.0.1:5174/embed/ma')
    box = page.locator('textarea')
    expect(box).to_be_disabled()
    expect(box).to_have_attribute('placeholder','正在恢复会话…')
    assert blocked
    blocked[0].continue_()
    box.fill('MA')
    box.press('Enter')
    expect(page.locator('.answer-body')).to_contain_text('产品用途')
    page.reload()
    expect(page.locator('.answer-body')).to_contain_text('产品用途')
    page.locator('.history-button').click()
    page.on('dialog',lambda d:d.accept())
    page.get_by_label('删除服务端会话').click()
    expect(page.locator('.history-open')).to_have_count(0)
    print('005 bare MA: delayed restore, clarification, reload and scoped cleanup passed')
