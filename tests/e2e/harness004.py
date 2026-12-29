"""004 integration against local test services. No provider credentials, no generation."""
from uuid import uuid4
import json
import requests
from playwright.sync_api import sync_playwright, expect

ROOT = 'http://127.0.0.1:5174'
API = ROOT + '/api/support/'


def client():
    s = requests.Session()
    s.post(API+'visitor', timeout=6).raise_for_status()
    return s


def manage(s, action, status=200, **fields):
    r = s.post(API+'harness', json=dict(action=action, agent='ma', **fields), timeout=8)
    assert r.status_code == status, (action, r.status_code)
    return r.json()


def submit(s, body, status=200):
    r = s.post(API+'chat/stream', json=body, timeout=12)
    assert r.status_code == status, (r.status_code, status)
    if status == 200:
        return json.loads([line[6:] for line in r.content.decode('utf8').splitlines() if line.startswith('data: ')][-1])


def api():
    owner, other = client(), client()
    turn = str(uuid4())
    data = dict(question='那它怎么设置？', agent='ma', version=0, turnId=turn)
    result = submit(owner, data)
    assert result['status'] == 'CLARIFICATION_REQUIRED'
    sid = result['sessionId']
    try:
        submit(owner, data, 409)
        submit(owner, dict(data, question='另一个问题'), 409)
        submit(owner, dict(data, sessionId=sid, turnId=str(uuid4())), 409)
        assert manage(owner, 'cancel', turnId=turn)['state'] == 'COMPLETED'
        assert not manage(other, 'list')['items']
        for action in ('status','cancel'):
            manage(other, action, 404, turnId=turn)
        for action in ('detail','delete'):
            manage(other, action, 404, sessionId=sid)
        submit(other, dict(data, version=1, sessionId=sid), 404)
        assert len(manage(owner,'detail',sessionId=sid)['turns']) == 1
        rejected = submit(owner, dict(data, turnId=str(uuid4()), question='test@example.org'))
        assert rejected['status'] == 'RESTRICTED' and len(manage(owner,'list')['items']) == 1
    finally:
        manage(owner, 'delete', sessionId=sid)
    manage(owner, 'status', 404, turnId=turn)
    submit(owner, data, 409)
    assert not manage(owner, 'list')['items']
    print('004 API PASS: idempotency, version, ownership, restricted input, deletion, replay')


def browser():
    with sync_playwright() as p:
        browser = p.chromium.launch(channel='msedge', headless=True)
        page = browser.new_page(viewport={'width':380,'height':720})
        page.set_default_timeout(8000)
        errors, calls = [], []
        page.on('pageerror', lambda e: errors.append(str(e)))
        page.on('request', lambda r: calls.append(r.url) if r.url.endswith('chat/stream') else None)
        page.goto(ROOT+'/embed/ma')
        box = page.locator('textarea')
        box.fill('那它怎么配置？')
        box.press('Enter')
        expect(page.locator('.answer-body')).to_contain_text('请说明')
        page.evaluate('localStorage.clear()')
        page.reload()
        expect(page.locator('.answer-body')).to_contain_text('请说明')
        expect(page.locator('.chat-trace')).to_have_count(1)
        assert len(calls) == 1
        page.get_by_text('重置对话').click()
        page.reload()
        expect(page.locator('.welcome')).to_be_visible()
        page.locator('.history-button').click()
        page.locator('.history-open').click()
        expect(page.locator('.answer-body')).to_contain_text('请说明')
        page.locator('.history-button').click()
        page.on('dialog', lambda d: d.accept())
        page.get_by_label('删除服务端会话').click()
        expect(page.locator('.history-open')).to_have_count(0)
        page.reload()
        expect(page.locator('.welcome')).to_be_visible()
        assert not errors, errors
        print('004 Edge PASS: server restore, no duplicate send, reset, open, delete')


if __name__ == '__main__':
    api()
    browser()
