"""Actual Chromium capture with a known fake mic WAV, real local SenseVoice, no system mic."""
import json,os,sys,socket,threading,time,secrets,uuid
from pathlib import Path
import uvicorn
from playwright.sync_api import sync_playwright
root=Path(__file__).resolve().parents[1]
base=root/'.qa'/('voice-'+uuid.uuid4().hex[:10])
os.environ['WENAN_DATA']=str(base)
from backend.config import DATA
from backend import store, launcher, media
from backend.app import make_app
assert DATA==base
store.prepare();launcher.tls_setup()
voice=root/'.qa'/'mediatest'/'tts'/'配音.wav'
if not voice.is_file():raise RuntimeError('Please run tests/probe_media.py to generate synthetic voice fixtures.')
source=base/'speech.wav'
media.ff([*media.src(voice),'-af','apad=pad_dur=45','-ar','48000','-ac','1',source])
with socket.socket() as s:
    s.bind(('127.0.0.1',0))
    port=s.getsockname()[1]
secret=secrets.token_urlsafe(32)
url=f'http://127.0.0.1:{port}'
srv=uvicorn.Server(uvicorn.Config(make_app(secret,True),host='127.0.0.1',port=port,log_level='warning',access_log=False,proxy_headers=False,ws='none'))
thread=threading.Thread(target=srv.run,daemon=True)
thread.start()
for _ in range(200):
    if srv.started:break
    time.sleep(.03)
assert srv.started
errors=[];events=[]
exe=os.getenv('WENAN_BROWSER')
try:
    with sync_playwright() as pw:
        browser=pw.chromium.launch(headless=True,executable_path=exe,args=['--disable-gpu','--disable-background-networking',
          '--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream','--use-file-for-fake-audio-capture='+str(source)])
        try:
            c=browser.new_context(viewport={'width':390,'height':848},locale='zh-CN',permissions=['microphone','clipboard-read','clipboard-write'])
            panel=c.new_page()
            panel.goto(url+'/admin.html#'+secret)
            with c.expect_page() as popup:panel.locator('button[data-act=launch]').click()
            page=popup.value
            page.on('pageerror',lambda e:errors.append(str(e)))
            page.on('response',lambda r:events.append((r.url.split('/')[-1],r.status)) if '/api/' in r.url else None)
            page.wait_for_function("()=>typeof me==='object' && me?.is_owner")
            page.locator('button[data-act=tool][data-value=voice]').click()
            assert not page.locator('#liveMic').is_checked()
            page.check('#liveMic')
            page.click('#record')
            page.wait_for_function("()=>document.querySelector('#record').textContent==='结束录音'",timeout=7000)
            page.wait_for_function("()=>document.querySelector('#liveText').value.includes('公园')",timeout=26000)
            assert page.locator('#liveText').is_editable() is False
            assert ('dictate',200) in events and ('upload',200) not in events
            page.screenshot(path=str(base/'during.png'))
            page.click('#record')
            page.wait_for_function('()=>!document.querySelector("#saveLive").disabled && chosenFiles.length===1',timeout=22000)
            preview=page.locator('#liveText').input_value()
            print('Preview',preview[:60],flush=True)
            normalize=lambda value:''.join(ch for ch in value if ch.isalnum())
            expected=normalize((root/'.qa/mediatest/sample.txt').read_text('utf8'))
            assert normalize(preview)==expected and not any(base.glob('temp/dictation-*'))
            with page.expect_download() as voice_file:page.click('[data-act=keepVoice]')
            download=voice_file.value
            audio_path=base/download.suggested_filename
            download.save_as(audio_path)
            assert audio_path.stat().st_size==page.evaluate('()=>chosenFiles[0].size')
            assert media.probe(audio_path)[1]>4
            with store.db() as db:
                assert not db.execute('SELECT * FROM history').fetchall()
                assert not db.execute('SELECT * FROM uploads').fetchall()
            page.fill('#liveText',preview+'\n校订完成')
            page.click('#saveLive')
            page.wait_for_function("()=>document.querySelector('#toast').textContent.includes('文案草稿')")
            clip=page.evaluate("()=>navigator.clipboard.readText()")
            print('clipboard matches after newline handling',clip.count('\r\n'),'CRLF',clip==preview+'\n校订完成',flush=True)
            assert clip.replace('\r\n','\n')==preview+'\n校订完成'
            page.click('[data-act=submitTool]')
            page.wait_for_function("()=>!!document.querySelector('#resultText') || !!document.querySelector('[data-act=retryTask]')",timeout=20000)
            page.wait_for_selector('#resultText',timeout=2500)
            final=page.input_value('#resultText')
            assert normalize(final)==expected,final
            assert page.get_by_text('转写字幕.srt',exact=False).count()
            with store.db() as db:
                entries=db.execute("SELECT kind,content FROM history").fetchall()
                assert len(entries)==2 and ('note',preview+'\n校订完成') in [tuple(x) for x in entries]
                assert not db.execute('SELECT * FROM usage').fetchall() and not db.execute('SELECT * FROM orders').fetchall()
            page.screenshot(path=str(base/'complete.png'))
            assert not errors and all(s==200 for _,s in events),(errors,events)
            print('PASS browser live dictation, preview removed, edited note and clipboard, complete voice and SRT',flush=True)
            (root/'.qa'/'dictation.json').write_text(json.dumps(dict(preview_chars=len(preview),final_chars=len(final),
               preview_segments=events.count(('dictate',200)),saved_draft=True,original_saved=True,unlimited=True,subtitle=True,errors=errors),ensure_ascii=False,indent=2),'utf8')
        except Exception:
            if 'page' in locals():
                print('diagnostic',errors,events[-8:],page.locator('#toast').inner_text(timeout=1000),flush=True)
                page.screenshot(path=str(base/'check.png'))
            raise
        finally:browser.close()
finally:
    srv.should_exit=True;thread.join(5)
