"""004: browser loses done after server commit. Real local HTTP, no provider calls."""
from playwright.sync_api import sync_playwright, expect
from harness004 import ROOT


def run():
    with sync_playwright() as p:
        page = p.chromium.launch(channel='msedge', headless=True).new_page()
        page.set_default_timeout(9000)
        submitted = []

        def lose_done(route):
            response = route.fetch()
            assert response.status == 200 and b'event: done' in response.body()
            submitted.append(route.request.post_data_json['turnId'])
            route.fulfill(content_type='text/event-stream',body='event: delta\ndata: {"text":"partial"}\n\n')

        page.route('**/api/support/chat/stream', lose_done)
        page.goto(ROOT+'/embed/ma')
        page.locator('textarea').fill('那它要怎么配置？')
        page.locator('textarea').press('Enter')
        expect(page.locator('.answer-body')).to_contain_text('请说明')
        assert len(submitted)==1 and 'partial' not in page.locator('.turn').inner_text()
        page.locator('.history-button').click()
        page.on('dialog', lambda d: d.accept())
        page.get_by_label('删除服务端会话').click()
        expect(page.locator('.history-open')).to_have_count(0)
        print('004 PASS: dropped done recovered from server; one submission')


if __name__=='__main__':
    run()
