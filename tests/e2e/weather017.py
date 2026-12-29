"""017 local acceptance. --agent adds two billable cloud conversations."""
import json
import sys
import requests
from datetime import date,timedelta

def weather(day, city='深圳'):
    headers = {'Accept':'application/json, text/event-stream'}
    def rpc(method,params,req_id=None):
        payload = dict(jsonrpc='2.0',method=method,params=params)
        if req_id:
            payload['id']=req_id
        r=requests.post('http://127.0.0.1:8091/mcp',json=payload,headers=headers,timeout=20)
        r.raise_for_status()
        if 'Mcp-Session-Id' in r.headers:
            headers['Mcp-Session-Id']=r.headers['Mcp-Session-Id']
        if req_id:
            text=r.content.decode('utf-8')
            if 'text/event-stream' in r.headers.get('Content-Type',''):
                text=next(line[5:] for line in text.splitlines() if line.startswith('data:'))
            return json.loads(text)['result']
    hello=rpc('initialize',dict(protocolVersion='2025-06-18',capabilities={},clientInfo=dict(name='test017',version='1')),1)
    headers['MCP-Protocol-Version']=hello['protocolVersion']
    rpc('notifications/initialized',{})
    try:
        return rpc('tools/call',dict(name='get_weather',arguments=dict(city=city,date=day)),2)['structuredContent']
    finally:
        if 'Mcp-Session-Id' in headers:
            requests.delete('http://127.0.0.1:8091/mcp',headers=headers,timeout=5)

def check_mcp():
    current=weather('now')
    assert current.get('type')=='current',current.get('code')
    assert current['city']=='深圳' and current['region']=='广东'
    assert isinstance(current['temperature'],(int,float))
    print('MCP current PASS',current['observedAt'],flush=True)
    for i,day in enumerate(('today','tomorrow','day_after_tomorrow')):
        result=weather(day,'深圳,广东' if i==1 else '深圳')
        assert result.get('type')=='forecast',result.get('code')
        assert result['source']=='Open-Meteo' and result['geocodingSource']=='GeoNames'
        assert date.fromisoformat(result['date'])==date.fromisoformat(current['date'])+timedelta(days=i)
        assert result['temperatureMin']<=result['temperatureMax']
        print('MCP forecast PASS',result['date'],flush=True)
    assert weather('invalid')['code']=='INVALID_ARGUMENTS'

def check_agent():
    from playwright.sync_api import sync_playwright, expect
    with sync_playwright() as pw:
        browser=pw.chromium.launch(channel='msedge')
        page=browser.new_page()
        page.goto('http://127.0.0.1:5174/#/general')
        for engine,label in [('java','Java'),('dsh','DeepSeek Harness')]:
            page.get_by_role('button',name=label,exact=True).click()
            page.get_by_placeholder('输入问题，或粘贴图片…').fill('请用 get_weather 查询深圳明天的天气，给出最高最低温度和天气状况。仅使用天气工具。')
            with page.expect_response('**/api/support/general/chat',timeout=170000) as response:
                page.locator('button.submit:visible').click()
            blocks=response.value.body().decode().strip().split('\n\n')
            trace=json.loads(blocks[0].splitlines()[1][6:])['traceId']
            print(engine,trace,flush=True)
            assert blocks[-1].startswith('event: done')
            answer=json.loads(blocks[-1].splitlines()[1][6:])['answer']
            data=answer['weather']
            assert data['city']=='深圳' and data['source']=='Open-Meteo'
            assert all(str(data[k]).removesuffix('.0') in answer['answer'] for k in ('temperatureMin','temperatureMax'))
            card=page.locator('.weather').last
            for source in ('Open-Meteo','GeoNames',data['date']):
                expect(card).to_contain_text(source)
            receipt=requests.get('http://127.0.0.1:8082/api/admin/developer/traces/'+trace,headers={'X-Matrix-UI':'admin'},timeout=10).json()['runs'][0]
            assert receipt['runtime']==engine and receipt['termination']=='ANSWER'
            tool,=receipt['tools']
            assert tool['tool_name']=='get_weather' and tool['status']=='SUCCESS'
            assert [s['status'] for s in tool['diagnostic']['steps']]==['SUCCESS','SUCCESS']
            print(engine,'browser, source links, temperature and MCP trace PASS',flush=True)
        browser.close()

if __name__=='__main__':
    if '--agent' in sys.argv:
        check_agent()
    else:
        check_mcp()
