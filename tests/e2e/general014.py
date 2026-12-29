import sys, requests, uuid, json, base64
from provider014 import png
from playwright.sync_api import sync_playwright

if sys.argv[1:]!=['--live']:sys.exit('Specify --live for billable synthetic checks.')
url='http://127.0.0.1:8081/api/support/general/'
s=requests.Session()
def post(op,**body):
    r=s.post(url+op,json=body,timeout=170)
    r.raise_for_status()
    if op!='chat':return r.json()
    events=[(e.splitlines()[0][7:],json.loads(e.splitlines()[1][6:])) for e in r.text.strip().split('\n\n')]
    print(events[-1][0],[e[1] for e in events if e[0]=='progress'],flush=True)
    assert events[-1][0]=='done'
    return events[0][1]['sessionId'],events[-1][1]['answer']
def chat(question,**kwargs):
    return post('chat',question=question,turnId=str(uuid.uuid4()),**kwargs)
with sync_playwright() as pw, pw.chromium.launch(channel='msedge') as browser:
    page=browser.new_page()
    page.goto('http://127.0.0.1:5174/#/general')
    page.locator('.general textarea').fill('请用中文仅回答图片的颜色')
    page.locator('.general input[type=file]').set_input_files(dict(name='sample.png',mimeType='image/png',buffer=base64.b64decode(png())))
    page.locator('.general img').wait_for()
    page.locator('.general .submit').click()
    page.locator('.general article details').wait_for(timeout=50000)
    assert '红' in page.locator('.general article').inner_text()
    page.reload()
    page.locator('.general article details').wait_for()
    assert '红' in page.locator('.general article').inner_text()
    page.locator('.general article button').click()
    page.locator('.general audio').wait_for(timeout=30000)
    print('Edge image, reload, TTS PASS',flush=True)
wav=post('speech',text='Hello world.')['audio']
assert 'hello' in post('speech',audio=wav)['text'].lower()
print('speech PASS',flush=True)
sid,weather=chat('请使用天气工具查询深圳明天的天气，不要联网搜索，没有数据就告知不可用。')
assert requests.post(url+'detail',json={'sessionId':sid}).status_code==404
print('session isolation PASS',flush=True)
sid,answer=chat('联网搜索 DeepSeek API 官方文档并用 web_fetch 阅读两篇原文，总结支持的功能，限100字。')
print('source count',len(answer['sources']),flush=True)
assert answer['sources']
