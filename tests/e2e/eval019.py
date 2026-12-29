"""019: paired runtime evaluation. Only --live contacts local services and paid providers."""
import argparse
from datetime import datetime, timezone, timedelta
import json
from pathlib import Path
import re
from statistics import median
from time import perf_counter
from urllib.parse import urlsplit
from uuid import UUID, uuid4

ROOT = Path(__file__).resolve().parents[2]
FILE = ROOT / '.local/eval019.json'
API = 'http://127.0.0.1:8081/api/support/general/'
ADMIN = 'http://127.0.0.1:8082/api/admin/developer/'
HEADERS = {'X-Matrix-UI':'admin'}
ENGINES = ('java', 'dsh')
CASES = {
    'translate':'把 Good morning! 翻译为简体中文，只输出译文。',
    'clarify':'我明天出门，想知道明天的天气、最低温度和最高温度，请用摄氏度表示。',
    'followup':'深圳。',
    'research':'请联网搜索并阅读 Python 官方 tomllib 模块文档，简述它在哪个 Python 版本加入标准库，如何解析 TOML 字符串，是否支持写入 TOML。请标注原文引用编号。'
}
TOOLS = {'get_weather','web_search','web_fetch'}
ZONE = timezone(timedelta(hours=8))

def total(rows, field):
    values = [r.get(field) for r in rows]
    if not values or any(type(v) is not int or v < 0 for v in values):
        return None
    return sum(values)

def official(url):
    parsed = urlsplit(url)
    return (parsed.scheme == 'https' and parsed.netloc == 'docs.python.org'
            and parsed.path.endswith('/library/tomllib.html'))

def quality(case, answer, tomorrow):
    text = answer.get('answer','').strip()
    if case == 'translate':
        return {'translation':text.strip('。!！. ') in ('早安','早上好','上午好')}
    if case == 'clarify':
        return {'asks_place': bool(re.search(r'城市|地点|地区|位置|哪里|哪儿|地方|所在地',text)
                                 and re.search(r'请|哪|告诉|[?？]',text)),
                'no_forecast': not answer.get('weather') and not re.search(r'\d\s*(?:°|℃|摄氏度)',text)}
    if case == 'followup':
        weather = answer.get('weather',{})
        values = re.findall(r'(?<![\d.])-?\d+(?:\.\d+)?(?![\d.])',re.sub(r'(?<=\d)-(?=\d)',' ',text.replace('−','-')))
        numbers = {float(n) for n in values}
        low, high = weather.get('temperatureMin'), weather.get('temperatureMax')
        return {'city':weather.get('city') in ('深圳','深圳市') and weather.get('region') in ('广东','广东省'),
                'tomorrow':weather.get('type')=='forecast' and weather.get('date')==tomorrow,
                'temperatures':low in numbers and high in numbers and bool(re.search(r'℃|°|摄氏|度',text))}
    sources = answer.get('sources',[])
    refs = {int(x) for x in re.findall(r'\[(\d{1,3})\]', text)}
    valid = bool(refs) and min(refs)>=1 and max(refs)<=len(sources)
    return {'official_citation':valid and any(official(sources[i-1]['url']) for i in refs),
            'version':bool(re.search(r'(?<!\d)3\.11(?!\d)',text)),
            'loads':bool(re.search(r'(?<![a-zA-Z_])loads(?![a-zA-Z_])',text)),
            'read_only':bool(re.search(r'(?i)does not support writing TOML|只读|仅(?:支持|用于|能)?(?:读取|解析)|(?:不|无法|不能|没有|未)[^。；\n]{0,18}(?:写|序列化|生成|输出)',text))}

def route(case, names):
    if case in ('translate','clarify'):
        return not names
    if case=='followup':
        return names==['get_weather']
    return bool(names and names[0]=='web_search' and 'web_fetch' in names
                and set(names)<={'web_search','web_fetch'})

def attempts(progress):
    names=[]
    for step in progress:
        match=re.fullmatch(r'(?:dsh )?调用工具 · (.+)',step)
        if match:
            name=match.group(1)
            names.append(name if name in TOOLS else 'other')
    return names

def score(case,engine,trace,run,start,done,previous,tomorrow):
    rounds, tools = run['rounds'],run['tools']
    names = [t['tool_name'] if t['tool_name'] in TOOLS else 'other' for t in tools]
    success = [t['status']=='SUCCESS' for t in tools]
    complete = bool(done and run['state']=='COMPLETED' and run['termination']=='ANSWER'
                    and done.get('runtime')==engine and done.get('answer',{}).get('requestId')==trace)
    checks = quality(case,done['answer'],tomorrow) if complete else {}
    if case=='followup':
        checks['continuity'] = bool(previous and done and start['sessionId']==previous['sessionId']
            and done['version']==previous['version']+1 and rounds
            and rounds[0].get('diagnostic',{}).get('roles')==['system','user','assistant','user'])
    selected = route(case,names)
    proposed = attempts(done.get('progress',[])) if done else None
    executed = route(case,[n for n,ok in zip(names,success) if ok])
    return dict(engine=engine,case=case,trace=trace,complete=complete,selection=route(case,proposed) if proposed is not None else None,
        proposed=proposed,dispatch=selected,
        passed=complete and selected and executed and all(checks.values()),checks=checks,
        tools=names,success=success,rounds=len(rounds),
        input=total(rounds,'input_tokens'),output=total(rounds,'output_tokens'))

def turn(client,engine,case,previous,row):
    payload = dict(runtime=engine,turnId=str(uuid4()),question=CASES[case])
    if previous:
        payload.update(previous)
    tomorrow = (datetime.now(ZONE).date()+timedelta(days=1)).isoformat()
    before = perf_counter()
    response = client.post(API+'chat',json=payload,timeout=175,allow_redirects=False)
    row['ms'] = round(1000*(perf_counter()-before))
    response.raise_for_status()
    events = response.content.decode().replace('\r\n','\n').strip().split('\n\n')
    if not events[0].startswith('event: start\n'):
        raise ValueError('start')
    start = json.loads(events[0].splitlines()[1][6:])
    trace = row['trace'] = str(UUID(start['traceId']))
    done = json.loads(events[-1].splitlines()[1][6:]) if events[-1].startswith('event: done\n') else None
    receipt = client.get(ADMIN+'traces/'+trace,headers=HEADERS,timeout=10,allow_redirects=False)
    receipt.raise_for_status()
    data = receipt.json()
    run, = [r for r in data['runs'] if r['run_id']==start['runId']]
    if run['runtime']!=engine or start['runtime']!=engine or run['turn_id']!=payload['turnId']:
        raise ValueError('correlation')
    row.update(score(case,engine,trace,run,start,done,previous,tomorrow))
    row['same_model'] = bool(data['calls']) and all(c['model']=='deepseek-flash' for c in data['calls'])
    if done:
        return dict(sessionId=start['sessionId'],version=done['version'])

def live(cases):
    import requests
    with requests.Session() as client:
        client.trust_env=False
        if not client.post(API+'capabilities',json={},timeout=5).json().get('dsh'):
            raise SystemExit('dsh unavailable')
        client.get(ADMIN+'status',headers=HEADERS,timeout=5).raise_for_status()
        data = dict(schema=2,cases=list(cases),started=datetime.now(timezone.utc).isoformat(),rows=[])
        FILE.parent.mkdir(exist_ok=True)
        if FILE.exists():
            FILE.replace(FILE.with_name(FILE.stem+'-'+uuid4().hex+'.json'))
        previous = {}
        for i,case in enumerate(cases):
            for engine in (ENGINES if i%2==0 else ENGINES[::-1]):
                prior = previous.get(engine) if case=='followup' else None
                row = dict(engine=engine,case=case,passed=False)
                if case=='followup' and not prior:
                    row['error']='missing_prior_turn'
                else:
                    try:
                        state = turn(client,engine,case,prior,row)
                        if case=='clarify':
                            previous[engine]=state
                    except requests.HTTPError as error:
                        row['error']='http_'+str(error.response.status_code)
                    except (requests.RequestException,ValueError,TypeError,KeyError,IndexError) as error:
                        row['error']=type(error).__name__
                data['rows'].append(row)
                temp=FILE.with_suffix('.tmp')
                temp.write_text(json.dumps(data,indent=2),encoding='utf-8')
                temp.replace(FILE)
                print(engine,case,'PASS' if row['passed'] else 'FAIL',row.get('trace','-'),flush=True)

def report():
    data=json.loads(FILE.read_text(encoding='utf-8'))
    print(data['started'],'proposed -> dispatched')
    if data.get('rescored'):
        print('Offline regrade: retained live receipts, corrected research rubric and separated proposals.')
    cases=data.get('cases',list(CASES))
    passed=True
    for engine in ENGINES:
        rows=[r for r in data['rows'] if r['engine']==engine]
        if [r['case'] for r in rows]!=cases:
            print(engine,'INCOMPLETE')
            passed=False
            continue
        for r in rows:
            issues=[k for k,v in r.get('checks',{}).items() if not v]
            print(engine,r['case'],r.get('proposed'),'->',r.get('tools'),r.get('ms'),'ms',r.get('trace','-'),
                  r.get('error') or ('PASS' if r['passed'] else ('FAIL '+','.join(issues))))
        tools=[ok for r in rows for ok in r.get('success',[])]
        timings=[r['ms'] for r in rows if r.get('complete')]
        print(engine, *(f'{k}={sum(bool(r.get(k)) for r in rows)}/{len(cases)}' for k in ('complete','selection','dispatch','passed')),
              f'tools={sum(tools)}/{len(tools)}', 'in/out=',total(rows,'input'),total(rows,'output'),
              'completed median ms=',median(timings) if timings else None)
        passed &= all(r['passed'] and r['same_model'] for r in rows)
    return passed

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    mode=parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--live',action='store_true',help='8 billable turns, no automatic retries')
    mode.add_argument('--report',action='store_true',help='offline, reads local evidence only')
    parser.add_argument('--weather-only',action='store_true',help='use a separate 2-turn-per-engine weather report')
    args=parser.parse_args()
    if args.weather_only:
        FILE=FILE.with_name('eval019-weather.json')
    if args.live:
        live(('clarify','followup') if args.weather_only else CASES)
    if not FILE.exists():
        parser.error('no local evidence')
    raise SystemExit(0 if report() else 1)
