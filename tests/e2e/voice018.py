"""Only virtual media. --live uses billable cloud ASR, chat and TTS."""
import base64
import json
import pathlib
import sys
import tempfile
import requests
from playwright.sync_api import sync_playwright, expect

HOME = 'http://127.0.0.1:5174/#/general'
FLAGS = ['--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream']

def setup(browser):
    page=browser.new_page()
    page.set_default_timeout(10000)
    page.goto(HOME)
    page.get_by_text('＋ 新对话',exact=True).click()
    return page

def safety(pw):
    with pw.chromium.launch(channel='msedge',args=FLAGS) as browser:
        page=setup(browser)
        sent=[]
        def intercept(route):
            sent.append('speech')
            route.fulfill(json={'text':'late'})
        page.route('**/general/speech',intercept)
        page.evaluate("""() => {
            const devices = navigator.mediaDevices
            const get = devices.getUserMedia.bind(devices)
            devices.getUserMedia = async opts => {
                const stream = await get(opts)
                window.track = stream.getAudioTracks()[0]
                return stream
            }
        }""")
        mic=page.get_by_title('语音输入')
        draft=page.locator('.general textarea')
        draft.fill('draft')
        mic.click()
        expect(page.get_by_text('结束录音',exact=True)).to_be_visible()
        expect(page.get_by_text('＋ 新对话',exact=True)).to_be_disabled()
        expect(page.locator('.general select')).to_be_disabled()
        page.get_by_text('丢弃录音').click()
        assert page.evaluate('window.track.readyState')=='ended'
        expect(draft).to_have_value('draft')
        mic.click()
        expect(page.get_by_text('结束录音',exact=True)).to_be_visible()
        page.evaluate("""() => {
            const real = performance.now.bind(performance)
            performance.now = () => real()+61000
        }""")
        expect(page.get_by_text('上传识别',exact=True)).to_be_visible()
        assert page.evaluate('window.track.readyState')=='ended'
        page.get_by_text('丢弃录音').click()
        mic.click()
        expect(page.get_by_text('结束录音',exact=True)).to_be_visible()
        page.evaluate("window.dispatchEvent(new Event('pagehide'))")
        assert page.evaluate('window.track.readyState')=='ended'
        # Hold the permission response until the user cancels.
        page.evaluate("""() => {
            const devices=navigator.mediaDevices
            const get=devices.getUserMedia
            devices.getUserMedia=opts=>new Promise(done=>window.grant=()=>get(opts).then(done))
        }""")
        mic.click()
        page.locator('.voice-bar button').click()
        page.evaluate("window.grant()")
        page.wait_for_function("window.track.readyState==='ended'")
        expect(draft).to_have_value('draft')
        assert not sent
        print('discard, session lock, simulated 60s, pagehide, late permission: no upload PASS')
        page.reload()
        page.get_by_text('＋ 新对话',exact=True).click()
        page.evaluate("""() => {
            const original=window.fetch
            window.fetch=(url,opts)=>url.endsWith('/speech')
                ? new Promise(done=>window.releaseSpeech=()=>done(Response.json({text:'stale'})))
                : original(url,opts)
        }""")
        mic.click()
        expect(page.get_by_text('结束录音',exact=True)).to_be_visible()
        page.wait_for_timeout(1300)
        mic.click()
        page.wait_for_function('!!window.releaseSpeech')
        page.locator('.voice-bar button').click()
        page.get_by_text('＋ 新对话',exact=True).click()
        draft.fill('new session')
        page.evaluate('window.releaseSpeech()')
        page.wait_for_timeout(150)
        expect(draft).to_have_value('new session')
        print('late ASR response ignored PASS')
        page.route('**/general/list',lambda route:route.fulfill(json={'items':[{'sessionId':'demo','title':'synthetic'}]}))
        page.route('**/general/detail',lambda route:route.fulfill(json={'version':1,'turns':[{
            'question':'fixture','progress':[],'answer':{'requestId':'demo','answer':'example','sources':[]}}]}))
        page.reload()
        page.locator('.general article button').wait_for()
        page.evaluate("""() => {
            const original=window.fetch
            window.fetch=(url,opts)=>url.endsWith('/speech')
                ? new Promise(done=>window.releaseSpeech=()=>done(Response.json({audio:'AAAA'})))
                : original(url,opts)
        }""")
        page.locator('.general article button').click()
        page.wait_for_function('!!window.releaseSpeech')
        page.locator('.voice-bar button').click()
        page.get_by_text('＋ 新对话',exact=True).click()
        page.evaluate('window.releaseSpeech()')
        page.wait_for_timeout(150)
        expect(page.locator('.general audio')).to_have_count(0)
        print('late TTS response ignored PASS')
        page.reload()
        page.get_by_text('＋ 新对话',exact=True).click()
        mic.click()
        expect(page.get_by_text('结束录音',exact=True)).to_be_visible()
        page.wait_for_timeout(1200)
        page.evaluate("""() => {
            const real=performance.now.bind(performance)
            performance.now=()=>real()+61000
        }""")
        expect(page.get_by_text('上传识别',exact=True)).to_be_visible()
        assert not sent
        mic.click()
        expect(draft).to_have_value('late')
        assert sent==['speech']
        print('timeout confirmation sends exactly one mocked ASR request PASS')

def live(pw):
    with tempfile.TemporaryDirectory() as folder:
        r=requests.post('http://127.0.0.1:8081/api/support/general/speech',
            json={'text':'请用天气工具查询深圳明天的天气，告诉我最低温度和最高温度。'},timeout=45)
        r.raise_for_status()
        path=pathlib.Path(folder)/'voice.wav'
        path.write_bytes(base64.b64decode(r.json()['audio']))
        with pw.chromium.launch(channel='msedge',args=FLAGS+['--use-file-for-fake-audio-capture='+str(path)+'%noloop']) as browser:
            page=setup(browser)
            page.set_default_timeout(50000)
            mic=page.get_by_title('语音输入')
            mic.click()
            expect(page.get_by_text('结束录音',exact=True)).to_be_visible()
            page.wait_for_timeout(8500)
            mic.click()
            page.wait_for_function("document.querySelector('.general textarea').value.includes('深圳')")
            draft=page.locator('.general textarea')
            assert '天气' in draft.input_value()
            expect(page.locator('.general article')).to_have_count(0)
            draft.fill(draft.input_value()+' 请简短回答。')
            with page.expect_response('**/general/chat') as response:
                page.locator('.general .submit').click()
            blocks=response.value.body().decode().strip().split('\n\n')
            trace=json.loads(blocks[0].splitlines()[1][6:])['traceId']
            print('cloud ASR and edited draft PASS',trace,flush=True)
            answer=json.loads(blocks[-1].splitlines()[1][6:])
            assert '请简短回答' in answer['question']
            assert answer['answer']['weather']['source']=='Open-Meteo'
            receipt=requests.get('http://127.0.0.1:8082/api/admin/developer/traces/'+trace,headers={'X-Matrix-UI':'admin'},timeout=8).json()['runs'][0]
            assert any(t['tool_name']=='get_weather' and t['status']=='SUCCESS' for t in receipt['tools'])
            page.locator('.general article button').click()
            page.wait_for_function("document.querySelector('.general audio')?.duration>0")
            player=page.locator('.general audio')
            player.evaluate('(a)=>a.play()')
            page.wait_for_function("document.querySelector('.general audio').currentTime>0")
            player.evaluate('(a)=>a.pause()')
            assert player.evaluate('(a)=>a.paused')
            page.get_by_text('停止朗读').click()
            expect(player).to_have_count(0)
            print('live weather, cloud TTS, playback, pause and stop PASS')

if __name__=='__main__':
    with sync_playwright() as pw:
        (live if sys.argv[1:]==['--live'] else safety)(pw)
