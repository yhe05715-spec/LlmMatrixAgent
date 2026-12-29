"""015 only: local test environment, synthetic questions, real billable model."""
import json
import sys
import uuid
import requests
from playwright.sync_api import sync_playwright, expect

ROOT='http://127.0.0.1:8081/api/support/general/'
TRACE='http://127.0.0.1:8082/api/admin/developer/traces/'
client=requests.Session()

def post(op, runtime='dsh', expected=200, **payload):
    r=client.post(ROOT+op,json=dict(runtime=runtime,**payload),timeout=170)
    assert r.status_code==expected,(op,r.status_code)
    return r

def chat(text, **payload):
    r=post('chat',turnId=str(uuid.uuid4()),question=text,**payload)
    events=[(block.splitlines()[0][7:],json.loads(block.splitlines()[1][6:])) for block in r.text.strip().split('\n\n')]
    engine=payload.get('runtime','dsh')
    assert events[0][1]['runtime']==engine
    assert events[-1][0]=='done',events[-1][0]
    last=events[-1][1]
    assert last['runtime']==engine
    assert any('0.4.0-rc.1' in step for step in last['progress'])==(engine=='dsh')
    trace=requests.get(TRACE+events[0][1]['traceId'],headers={'X-Matrix-UI':'admin'},timeout=10).json()
    tools=trace['runs'][0]['tools']
    print(engine,'model calls',len(trace['calls']),'tools',[(t['tool_name'],t['status']) for t in tools],flush=True)
    assert trace['runs'][0]['state']=='COMPLETED'
    return events[0][1]['sessionId'],last['answer'],tools

def isolation():
    sid,answer,_=chat('请记住本轮测试代号是青松。只回复收到。')
    post('detail',runtime='java',expected=404,sessionId=sid)
    post('delete',runtime='java',expected=404,sessionId=sid)
    post('chat',runtime='java',expected=404,sessionId=sid,version=1,turnId=str(uuid.uuid4()),question='test')
    post('chat',runtime='unknown',expected=400)
    assert requests.post(ROOT+'detail',json=dict(sessionId=sid,runtime='dsh'),timeout=5).status_code==404
    _,answer,_=chat('只回复上一次我提供的代号。',sessionId=sid,version=1)
    assert '青松' in answer['answer']
    other,answer,_=chat('Translate hello into Chinese.',runtime='java')
    post('detail',expected=404,sessionId=other)
    assert len(post('detail',sessionId=sid).json()['turns'])==2
    print('isolation, multi-turn and Java control PASS',flush=True)

def weather():
    _,answer,tools=chat('只调用一次 get_weather 查询深圳明天的天气。如果没有取得数据只回复“无法查询”，禁止改用搜索或推测。')
    assert len(tools)==1 and tools[0]['tool_name']=='get_weather'
    if tools[0]['status']=='FAILED':
        assert 'weather' not in answer and '无法' in answer['answer']
        print('MCP safe failure PASS; no live forecast',flush=True)
    else:
        assert answer['weather']['city']
        print('MCP forecast PASS',flush=True)

def search():
    _,answer,tools=chat('请联网使用 web_search 搜索 DeepSeek API 官方文档，再调用 web_fetch 阅读其中一篇原文，简短总结，标明引用。')
    assert {'web_search','web_fetch'} <= {t['tool_name'] for t in tools if t['status']=='SUCCESS'}
    assert answer['sources'] and all(s['url'].startswith('https://') for s in answer['sources'])
    print('search and fetch PASS',flush=True)

def edge():
    with sync_playwright() as pw, pw.chromium.launch(channel='msedge') as browser:
        page=browser.new_page()
        page.goto('http://127.0.0.1:5174/#/general')
        java=page.get_by_role('button',name='Java',exact=True)
        dsh=page.get_by_role('button',name='DeepSeek Harness',exact=True)
        expect(java).to_have_attribute('aria-pressed','true')
        dsh.click()
        editor=page.locator('.general textarea')
        editor.fill('把 Good night 翻译为中文，仅输出译文。')
        page.locator('.general .submit').click()
        expect(page.locator('.general article')).to_contain_text('晚安',timeout=50000)
        page.reload()
        expect(dsh).to_have_attribute('aria-pressed','true')
        expect(page.locator('.general article')).to_contain_text('晚安')
        page.locator('.general summary').click()
        expect(page.locator('.general article')).to_contain_text('官方 DeepSeek Harness')
        page.set_viewport_size(dict(width=390,height=844))
        assert page.evaluate('document.body.scrollWidth')<=390
        java.click()
        expect(page.locator('.general article')).to_have_count(0)
        dsh.click()
        expect(page.locator('.general article')).to_contain_text('晚安')
        print('Edge switch, reload and mobile PASS',flush=True)

if __name__=='__main__':
    assert len(sys.argv)>=2 and sys.argv[1]=='--live'
    for name in sys.argv[2:] or ['isolation','weather','search','edge']:
        {'isolation':isolation,'weather':weather,'search':search,'edge':edge}[name]()
