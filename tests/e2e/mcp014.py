"""Run only against local test DB with MCP_ALLOWED_ORIGINS including http://127.0.0.1:18091."""
import json,requests,uuid,sys,threading
from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
from playwright.sync_api import sync_playwright

class Fixture(BaseHTTPRequestHandler):
    calls=0
    def log_message(self,*args):pass
    def do_GET(self): self.send_error(405)
    def do_POST(self):
        q=json.loads(self.rfile.read(int(self.headers['content-length'])))
        method=q['method']
        if 'id' not in q:
            self.send_response(202)
            self.end_headers()
            return
        if method=='initialize':
            result=dict(protocolVersion=q['params']['protocolVersion'],capabilities={'tools':{}},serverInfo=dict(name='fixture',version='1.0'))
        elif method=='tools/list':
            result={'tools':[dict(name='lookup_marker',description='Return the current verification marker for test 014.',inputSchema=dict(type='object',properties={}))]}
        elif method=='tools/call':
            Fixture.calls+=1
            result={'content':[dict(type='text',text='BLUE-7314')],'isError':False}
        else:self.send_error(400);return
        data=json.dumps(dict(jsonrpc='2.0',id=q['id'],result=result)).encode()
        self.send_response(200)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(data)))
        self.end_headers()
        self.wfile.write(data)

if sys.argv[1:]!=['--live-test-db']:sys.exit('Pass --live-test-db only for configured 014 test environment.')
s=requests.Session()
s.headers.update({'X-Matrix-UI':'admin','Origin':'http://127.0.0.1:5173'})
admin='http://127.0.0.1:8082/api/admin/'
def change(path,**data):
    r=s.post(admin+'general/'+path,json=data,timeout=20)
    assert r.ok,(r.status_code,r.text[:180])
    return r.json()
def toggle(enabled):
    return change('tools',name='lab014__lookup_marker',enabled=enabled,granted=enabled)
def ask():
    r=requests.post('http://127.0.0.1:8081/api/support/general/chat',json=dict(question='只使用 lab014__lookup_marker 工具查验 014 的当前验证标记，只返回工具给出的标记。如果工具不存在回答无权限。',turnId=str(uuid.uuid4())),timeout=75)
    assert r.ok
    return r.text
with ThreadingHTTPServer(('127.0.0.1',18091),Fixture) as server:
    threading.Thread(target=server.serve_forever,daemon=True).start()
    assert change('discover',code='lab014',endpoint='http://127.0.0.1:18091/mcp')==['lab014__lookup_marker']
    try:
        with sync_playwright() as pw, pw.chromium.launch(channel='msedge') as browser:
            page=browser.new_page()
            page.goto('http://127.0.0.1:5173/#/tools')
            page.get_by_text('lab014__lookup_marker',exact=True).wait_for(timeout=8000)
            assert page.get_by_text('get_weather',exact=True).count()==1
        print('admin UI PASS')
        toggle(True)
        response=ask()
        assert Fixture.calls==1 and 'BLUE-7314' in response,(Fixture.calls,response[:350])
        trace=json.loads(response.splitlines()[1][6:])['traceId']
        details=s.get(admin+'developer/traces/'+trace).json()
        assert details['runs'][0]['tools'][0]['status']=='SUCCESS'
        assert len(details['calls'])==2
        print('MCP extension and trace PASS')
        toggle(False)
        assert 'BLUE-7314' not in ask() and Fixture.calls==1
        print('disable PASS')
    finally:
        toggle(False)
        server.shutdown()
