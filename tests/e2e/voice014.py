"""Synthetic microphone, real cloud calls. No access to a physical recording device."""
from playwright.sync_api import sync_playwright
from provider014 import png
import sys,tempfile,base64,requests,pathlib
if sys.argv[1:]!=['--live']:sys.exit('Explicit --live required')
r=requests.post('http://127.0.0.1:8081/api/support/general/speech',json={'text':'请告诉我图片是什么颜色，调用天气工具查询深圳明天的天气，再联网搜索并阅读深圳政府官网，简单总结。'},timeout=40)
r.raise_for_status()
with tempfile.TemporaryDirectory() as folder,sync_playwright() as pw:
    path=pathlib.Path(folder)/'fixture.wav'
    path.write_bytes(base64.b64decode(r.json()['audio']))
    with pw.chromium.launch(channel='msedge',args=['--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream','--use-file-for-fake-audio-capture='+str(path)+'%noloop']) as browser:
        page=browser.new_page()
        page.goto('http://127.0.0.1:5174/#/general')
        page.get_by_text('＋ 新对话',exact=True).click()
        page.get_by_title('语音输入').click()
        page.get_by_text('结束录音',exact=True).wait_for(timeout=8000)
        page.wait_for_timeout(11500)
        page.get_by_title('语音输入').click()
        page.wait_for_function("document.querySelector('.general textarea').value.length>4",timeout=25000)
        value=page.locator('.general textarea').input_value()
        assert '天气' in value and '深圳' in value and '颜色' in value,value
        print('Edge fake mic PCM to ASR passed',flush=True)
        page.locator('.general input[type=file]').set_input_files(dict(name='red.png',mimeType='image/png',buffer=base64.b64decode(png())))
        page.locator('.general img').wait_for()
        page.locator('.general .submit').click()
        page.locator('.general article details').wait_for(timeout=150000)
        article=page.locator('.general article')
        assert '红' in article.inner_text()
        steps=article.locator('details').text_content()
        assert 'get_weather' in steps and 'web_search' in steps and 'web_fetch' in steps,steps
        assert article.locator('a').count()>0
        article.locator('button').click()
        page.locator('.general audio').wait_for(timeout=35000)
        print('combined input, weather invocation, web sources, TTS passed (no live weather credentials)')
