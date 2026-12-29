"""Opt-in low-volume provider checks. Never print messages, audio, or credentials."""
import os, sys, base64, struct, zlib, json, urllib.request, urllib.error

def png():
    def block(tag, body):
        return struct.pack(">I", len(body)) + tag + body + struct.pack(">I", zlib.crc32(tag + body))
    return base64.b64encode(b"\x89PNG\r\n\x1a\n" +
        block(b'IHDR', struct.pack(">IIBBBBB", 128,128,8,2,0,0,0)) +
        block(b'IDAT', zlib.compress((b'\0'+b'\xff\0\0'*128)*128)) + block(b'IEND',b'')).decode()

def call(name, path, payload, check, mime="application/json"):
    data = json.dumps(payload).encode() if isinstance(payload,dict) else payload
    req = urllib.request.Request("https://api.deepseek.com/v1/"+path, data, {
        "Content-Type":mime, "Authorization":"Bearer "+os.environ['DEEPSEEK_API_KEY']})
    try:
        with urllib.request.urlopen(req,timeout=35) as response:
            body = response.read(4000000)
            val = body if name=="tts" else json.loads(body)
            assert check(val)
            print(name,"PASS",response.status,flush=True)
            return val
    except Exception as exc:
        print(name,"FAIL",type(exc).__name__,getattr(exc,'code',''),flush=True)
        failures.append(name)

if __name__ == '__main__':
    if sys.argv[1:] != ['--live']:
        sys.exit('Specify --live for billable synthetic checks.')
    failures=[]
    call("vision+tools","chat/completions",dict(model="deepseek-flash",thinking={"type":"disabled"},
        max_tokens=96, messages=[dict(role='user',content=[
        dict(type='text',text='Call record_color with the color of this image as a lowercase English word.'),
        dict(type='image_url',image_url={"url":"data:image/png;base64,"+png()})])],
        tools=[dict(type="function",function=dict(name="record_color",description="Record color",
        parameters=dict(type="object",properties={"color":{"type":"string"}},required=["color"])))]) ,
        lambda v:json.loads(v['choices'][0]['message']['tool_calls'][0]['function']['arguments'])['color']=='red')
    call("search","tools/search",{"query":"DeepSeek API docs","count":1},lambda v: 'https://' in json.dumps(v))
    call("fetch","tools/fetch",{"url":"https://api-docs.deepseek.com/"},lambda v:'DeepSeek' in json.dumps(v))
    wav=call("tts","tools/tts",{"text":"Hello world.","format":"wav"},lambda v:v.startswith(b'RIFF'))
    if wav:
        call("asr","tools/asr",b'--matrix014\r\nContent-Disposition: form-data; name="file"; filename="test.wav"\r\nContent-Type: audio/wav\r\n\r\n'+wav+b'\r\n--matrix014--\r\n',lambda v:"hello" in v["text"].lower(),"multipart/form-data; boundary=matrix014")
    sys.exit(bool(failures))
