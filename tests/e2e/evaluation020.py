"""020 only. Read existing evaluation files via local admin. Never start model calls."""
from copy import deepcopy
from statistics import median
import requests
from playwright.sync_api import sync_playwright, expect

URL='http://127.0.0.1:8082/api/admin/developer/evaluations'
HEADERS={'X-Matrix-UI':'admin'}

def check_api():
    for headers in ({}, {**HEADERS,'X-Forwarded-For':'192.0.2.1'}, {**HEADERS,'Origin':'https://example.invalid'}):
        assert requests.get(URL,headers=headers,timeout=5).status_code==403
    for port in ('8080','8081'):
        assert requests.get(URL.replace('8082',port),headers=HEADERS,timeout=5).status_code in (401,403,404)
    assert requests.post(URL,headers=HEADERS,timeout=5).status_code in (403,405)
    response=requests.get(URL,headers=HEADERS,timeout=5)
    response.raise_for_status()
    assert 'no-store' in response.headers['Cache-Control']
    data=response.json()
    assert requests.get(URL,headers=HEADERS,params={'path':'unused.json'},timeout=5).json()==data
    for report,task_count in zip(data['reports'],(4,2),strict=True):
        assert report['status']=='ready' and len(report['rows'])==2*task_count
        for row in report['rows']:
            assert set(row)<={'engine','case','trace','ms','complete','selection','dispatch','passed','checks',
                'proposed','tools','success','rounds','input','output','same_model','error'}
    print('API, fixed batches, access boundary and cache policy PASS',flush=True)
    return data

def check_ui(data):
    with sync_playwright() as pw, pw.chromium.launch(channel='msedge') as browser:
        page=browser.new_page(viewport={'width':1410,'height':1050})
        page.set_default_timeout(8000)
        requests_seen=[]
        page.on('request',lambda req:requests_seen.append((req.method,req.url)))
        page.goto('http://127.0.0.1:5173/#/developer')
        page.get_by_role('button',name='评测中心',exact=True).click()
        expect(page).to_have_url('http://127.0.0.1:5173/#/developer/evaluations')
        page.reload()
        center=page.locator('.evaluation')
        def button(name):
            return center.get_by_role('button',name=name,exact=True)
        for i,report in enumerate(data['reports']):
            button(('首轮基线','天气复测')[i]).click()
            expect(center).to_contain_text(str(len(report['rows']))+' 条记录')
            for index,engine in enumerate(('java','dsh')):
                subset=[r for r in report['rows'] if r['engine']==engine]
                card=center.locator('.pair').first.locator('article').nth(index)
                expect(card.locator('b')).to_have_text(f"{sum(r['passed'] for r in subset)} / {len(subset)}")
                expect(card).to_contain_text(f"{sum(bool(r.get('selection')) for r in subset)} / {len(subset)}")
                timings=[r['ms'] for r in subset if r.get('complete')]
                if timings:
                    label=f"{median(timings):,.1f}".removesuffix('.0')
                    expect(card).to_contain_text(label+' ms')
                if all(r.get('input') is not None for r in subset):
                    expect(card).to_contain_text(format(sum(r['input'] for r in subset),','))
            if i==0:
                page.screenshot(path='.local/evaluation020.png')
                center.get_by_text('联网查阅 Python 文档',exact=True).click()
                expect(center.locator('.detail').first).to_contain_text('引用官方原文')
                center.get_by_text('缺少城市时追问',exact=True).click()
            else:
                detail=center.locator('.detail').last
                row=next(r for r in report['rows'] if r['engine']=='dsh' and r['case']=='clarify')
                if not row.get('selection') and row['passed']:
                    expect(detail).to_contain_text('提议有误，任务通过')
                detail.get_by_role('button',name='查看 Trace').click()
                expect(page.locator('#diagnostic-id')).to_have_value(row['trace'])
                expect(page.locator('article.loop').first).to_contain_text('DeepSeek Harness')
                page.get_by_text('← 返回评测中心',exact=True).click()
                expect(button('天气复测')).to_have_attribute('aria-pressed','true')
                expect(center.locator('.task[aria-pressed=true]')).to_contain_text('缺少城市时追问')
        print('real scores, usage, checks and trace round trip PASS',flush=True)
        sample=deepcopy(data)
        page.route('**/developer/evaluations',lambda route:route.fulfill(json=sample))
        report=sample['reports'][1]
        def reload_report():
            with page.expect_response('**/developer/evaluations'):
                button('刷新报告').click()
        report['status']='partial'
        report['rows']=[{'case':'clarify','engine':'java','error':'failed','passed':False}]
        reload_report()
        expect(center).to_contain_text('报告尚不完整')
        expect(center).to_contain_text('请求异常')
        expect(center).to_contain_text('未记录')
        for state,copy in [('missing','暂无这批报告'),('invalid','无法解析这批报告')]:
            report['status']=state
            reload_report()
            expect(center).to_contain_text(copy)
        button('首轮基线').click()
        page.set_viewport_size({'width':390,'height':844})
        expect(center.locator('.detail').first).to_be_visible()
        assert center.evaluate('el=>el.scrollWidth<=el.clientWidth+1')
        page.route('**/developer/evaluations',lambda route:route.fulfill(status=503,body='unavailable'))
        reload_report()
        expect(center).to_contain_text('读取失败')
        expect(center.locator('.detail')).to_have_count(0)
        assert not any(method!='GET' or '/api/support/' in url for method,url in requests_seen if '/api/' in url)
        print('partial, unknown tokens, failed row, missing, invalid, refresh, 390px and read-only PASS')

if __name__=='__main__':
    check_ui(check_api())
