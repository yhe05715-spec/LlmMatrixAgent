"""Chrome synthetic microphone. --live uses cloud TTS and two ASR calls."""
from array import array
import base64
import io
import os
import re
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import wave
import requests
from playwright.sync_api import sync_playwright, expect
from voice018 import FLAGS, setup

def wav(path, content=None, gain=1):
    samples=array('h',[0]*64000)
    rate=16000
    if content:
        with wave.open(io.BytesIO(content)) as src:
            assert src.getsampwidth()==2 and src.getnchannels()==1
            rate=src.getframerate()
            samples=array('h',src.readframes(src.getnframes()))
            samples=array('h',(int(x*gain) for x in samples))
    with wave.open(str(path),'wb') as dst:
        dst.setparams((1,2,rate,0,'NONE','NONE'))
        dst.writeframes(samples.tobytes())
    return len(samples)/rate

def launch(pw, path):
    exe=Path(os.environ['LOCALAPPDATA'])/'Google/Chrome/Application/chrome.exe'
    opts={'executable_path':str(exe)} if exe.is_file() else {'channel':'chrome'}
    return pw.chromium.launch(**opts,args=FLAGS+['--use-file-for-fake-audio-capture='+str(path)+'%noloop'])

def live(pw,path):
    response=requests.post('http://127.0.0.1:5174/api/support/general/speech',
        json={'text':'请告诉我深圳明天的天气怎么样。'},timeout=45)
    response.raise_for_status()
    content=base64.b64decode(response.json()['audio'])
    for gain in [1,0.05]:
        duration=wav(path,content,gain)
        with launch(pw,path) as browser:
            page=setup(browser)
            mic=page.get_by_title('语音输入')
            mic.click()
            meter=page.get_by_label('麦克风音量')
            expect(meter).to_be_visible()
            page.wait_for_function("document.querySelector('.general meter').value>0")
            page.wait_for_timeout(int(duration*1000)+300)
            with page.expect_response('**/general/speech',timeout=50000) as result:
                mic.click()
            assert result.value.ok,result.value.status
            expect(page.locator('.general textarea')).to_have_value(re.compile('深圳'),timeout=5000)
            print('Chrome',browser.version,'gain',gain,'meter + real ASR PASS',flush=True)

def offline(pw,path):
    wav(path)
    with launch(pw,path) as browser:
        page=setup(browser)
        sent=[]
        page.route('**/general/speech',lambda route: (sent.append(1),route.abort()))
        mic=page.get_by_title('语音输入')
        mic.click()
        expect(page.get_by_label('麦克风音量')).to_be_visible()
        page.wait_for_timeout(1200)
        mic.click()
        expect(page.locator('.general [role=alert]')).to_contain_text('无声')
        assert not sent
        print('Chrome silence rejected locally PASS',flush=True)
    with pw.chromium.launch(channel='msedge',args=FLAGS) as browser:
        page=setup(browser)
        results=[(200,{'text':''},'未返回文字'),(429,{},'429'),(502,{},'502')]
        mic=page.get_by_title('语音输入')
        for status,payload,expected in results:
            page.route('**/general/speech',lambda route:route.fulfill(status=status,json=payload),times=1)
            mic.click()
            expect(page.get_by_label('麦克风音量')).to_be_visible()
            page.wait_for_timeout(850)
            mic.click()
            expect(page.locator('.general [role=alert]')).to_contain_text(expected)
            expect(page.locator('.general textarea')).to_have_value('')
        selector=page.get_by_label('选择麦克风')
        expect(selector).to_be_visible()
        selector.select_option(index=1)
        mic.click()
        expect(page.get_by_label('麦克风音量')).to_be_visible()
        page.get_by_text('丢弃录音').click()
        expect(selector).to_be_visible()
        assert selector.input_value()
        print('empty ASR, rate limit, upstream errors and device selection PASS')

if __name__=='__main__':
    with TemporaryDirectory() as tmp, sync_playwright() as pw:
        (live if sys.argv[1:]==['--live'] else offline)(pw,Path(tmp)/'fixture.wav')
