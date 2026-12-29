"""016 only. --live creates two billable synthetic turns. Pass two trace ids to replay."""
import json
import sys
import uuid
import requests

ADMIN = 'http://127.0.0.1:8082/api/admin/developer/'
HEADERS = {'X-Matrix-UI': 'admin'}

def live(runtime):
    response = requests.post('http://127.0.0.1:8081/api/support/general/chat', timeout=170, json={
        'runtime': runtime, 'turnId': str(uuid.uuid4()),
        'question': '只调用一次 get_weather 查询深圳明天的天气。如果没有取得数据只回复“无法查询”，禁止改用搜索或推测。'})
    response.raise_for_status()
    events = response.text.strip().split('\n\n')
    trace = json.loads(events[0].splitlines()[1][6:])['traceId']
    print(runtime, trace, events[-1].splitlines()[0], flush=True)
    return trace

def read(path):
    response = requests.get(ADMIN + path, headers=HEADERS, timeout=10)
    response.raise_for_status()
    return response.json()

if __name__ == '__main__':
    ids = [live(runtime) for runtime in ('java','dsh')] if sys.argv[1:] == ['--live'] else sys.argv[1:]
    assert len(ids) == 2
    assert requests.get(ADMIN+'recent',timeout=5).status_code == 403
    assert requests.get(ADMIN+'traces/'+str(uuid.uuid4()),headers=HEADERS,timeout=5).status_code == 404
    for header in ({'X-Forwarded-For':'192.0.2.1'}, {'Origin':'https://example.invalid'}):
        assert requests.get(ADMIN+'recent',headers={**HEADERS,**header},timeout=5).status_code == 403
    for port in (8080,8081):
        assert requests.get(ADMIN.replace('8082',str(port))+'recent',timeout=5).status_code in (401,403,404)
    print('admin access restrictions and missing trace PASS')
    for runtime, trace in zip(('java','dsh'), ids):
        data = read('traces/'+trace)
        assert not any(x in json.dumps(data,ensure_ascii=False) for x in ('深圳','只调用','无法查询','Authorization','reasoning_content'))
        run = data['runs'][0]
        assert run['runtime'] == runtime and run['termination'] == 'ANSWER'
        first, second = run['rounds']
        assert [first['round_no'],second['round_no']] == [1,2]
        assert first['diagnostic']['roles'] == ['system','user']
        assert second['diagnostic']['roles'] == ['system','user','assistant','tool']
        for item in run['rounds']:
            assert item['input_tokens'] > 0 and item['output_tokens'] > 0
        tool, = run['tools']
        assert tool['round_no'] == 1 and tool['diagnostic']['transport'] == 'MCP'
        steps = tool['diagnostic']['steps']
        assert [s['operation'] for s in steps] == ['initialize','tools/call']
        assert steps[-1]['status'] == tool['status']
        print(runtime, 'rounds, usage, redaction and MCP PASS',flush=True)

    from playwright.sync_api import sync_playwright, expect
    with sync_playwright() as pw:
        browser = pw.chromium.launch(channel='msedge')
        page = browser.new_page(viewport={'width':1440,'height':1000})
        page.set_default_timeout(9000)
        page.goto('http://127.0.0.1:5173/#/developer')
        page.locator('#diagnostic-id').fill(ids[0])
        page.locator('#diagnostic-id').press('Enter')
        page.get_by_label('对照执行').select_option(ids[1])
        panels = page.locator('article.loop')
        expect(panels).to_have_count(2)
        for panel in panels.all():
            expect(panel).to_contain_text('tools/call')
            panel.get_by_text('第 2 轮').click()
            expect(panel).to_contain_text('比上一轮 +2')
            expect(panel.locator('.roles')).to_contain_text('assistant')
        page.set_viewport_size({'width':390,'height':844})
        assert panels.first.bounding_box()['width'] <= 390
        page.set_viewport_size({'width':1440,'height':1000})
        for label,table in [('查看模型调用行','model_call_log'),('查看工具执行行','harness_tool_execution'),('查看运行记录行','harness_run')]:
            panels.first.get_by_text(label,exact=False).click()
            expect(page.get_by_label(table+' 数据',exact=True).locator('tbody tr')).to_have_count(1)
            page.get_by_text('返回执行详情',exact=False).click()
        print('comparison, context delta, narrow viewport and 3 row links PASS',flush=True)
        old = next((r for r in read('recent')['runs'] if r['app']=='general-assistant' and not read('traces/'+r['trace_id'])['runs'][0]['rounds'] and r['state']=='COMPLETED'),None)
        if old:
            page.locator('#diagnostic-id').fill(old['trace_id'])
            page.locator('#diagnostic-id').press('Enter')
            expect(panels.first).to_contain_text('逐轮上下文与用量未记录')
            print('legacy trace PASS')
        def incomplete(route):
            record = read('traces/'+ids[1])
            run = record['runs'][0]
            run.update(state='FAILED',termination='MODEL_LIMIT')
            run['rounds'][0]['input_tokens'] = None
            run['tools'][0]['diagnostic'].pop('steps')
            route.fulfill(json=record)
        page.route('**/developer/traces/'+ids[1], incomplete)
        page.locator('#diagnostic-id').fill(ids[1])
        page.locator('#diagnostic-id').press('Enter')
        for message in ('终止 MODEL_LIMIT','输入 未记录','总 Token 未记录完整','执行阶段未记录'):
            expect(panels.first).to_contain_text(message)
        print('fixture: missing usage, stages and failure termination PASS')
        browser.close()
