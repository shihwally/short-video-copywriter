"""Use the private Android HTTPS API of an isolated local service. This test never uses a production workspace."""
from pathlib import Path
import hashlib,json,time,os,sys,ssl,urllib.parse,io
import httpx
from backend.config import ROOT,DATA,PORT,TLS_PORT
from backend import media
from typing import Any
assert '.qa' in DATA.parts and DATA.is_relative_to(ROOT/'.qa')
source=ROOT/'.qa/mediatest'
result=ROOT/'.qa/integration'
result.mkdir(parents=True,exist_ok=True)
def verify(x,msg='assertion'):
    if not x:raise AssertionError(msg)
desktop=httpx.Client(base_url=f'http://127.0.0.1:{PORT}/api/admin/',headers={'Authorization':'Bearer '+(DATA/'panel.key').read_text('ascii')},trust_env=False,timeout=20)
context=ssl.create_default_context(cafile=str(DATA/'workstation.crt'))
mobile=httpx.Client(base_url=f'https://127.0.0.1:{TLS_PORT}/api/',verify=context,trust_env=False,timeout=30)
def ok(response):
    if response.status_code!=200:raise AssertionError((response.status_code,response.text[:140]))
    return response.json()
def post(op,**body):return ok(mobile.post(op,json=body))
def adm(op,**body):return ok(desktop.post(op,json=body))
def check_boundary():
    assert mobile.get('health').json()['service']=='wenan'
    assert mobile.post('admin/overview',json={}).status_code==404
    assert mobile.post('profile',json={}).status_code==401
    assert mobile.get(f'https://127.0.0.1:{TLS_PORT}/admin.html').status_code==404
    assert desktop.post('overview',json={},headers={'Authorization':'Bearer unknown'}).status_code==403
    data=adm('pair',owner=False,address=f'https://127.0.0.1:{TLS_PORT}')['data']
    assert data['pin']==hashlib.sha256(ssl.PEM_cert_to_DER_cert((DATA/'workstation.crt').read_text('ascii'))).hexdigest()
    response=post('pair',code=data['code'])
    assert not response['user']['is_owner']
    assert mobile.post('pair',json={'code':data['code']}).status_code==400
    mobile.headers.update({'Authorization':'Bearer '+response['token']})
    assert post('profile')['user']['unlimited'] is True
    print('PASS private API and single-use pair',flush=True)
files={}
def attach(path):
    if path not in files:
        r=mobile.post('upload',content=path.read_bytes(),headers={'X-Filename':urllib.parse.quote(path.name),'Content-Type':'application/octet-stream'})
        files[path]=ok(r)['id']
    return files[path]
def run(name,text='',paths=(),task=None,timeout=300,**options):
    job=post('submit',task=task or name,text=text,uploads=[attach(x) for x in paths],options=options)
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        check=post('job',id=job['id'])
        if check['state']=='done':
            entry=post('detail',id=check['history'])
            assert entry['content'].strip() and entry['kind']==(task or name)
            return entry
        if check['state'] in ('error','cancelled'):raise RuntimeError(check['note'])
        time.sleep(.42)
    raise TimeoutError(name)
results=[]
def test(name,expect,text='',paths=(),**options):
    t=time.monotonic()
    report={'name':name}
    try:
        entry=run(name,text,paths,**options)
        content=entry['content']
        if not expect(content,entry):raise AssertionError('output condition not met')
        for f in entry['files']:
            blob=mobile.get('media/'+f['id'])
            assert blob.status_code==200 and len(blob.content)==f['size']>0
            part=mobile.get('media/'+f['id'],headers={'Range':'bytes=0-31'})
            assert part.status_code==206 and part.content==blob.content[:32]
            path=result/(name+Path(f['name']).suffix)
            path.write_bytes(blob.content)
            if f['mime'].startswith(('audio/','video/')):assert media.probe(path)[1]>.1
            if path.suffix=='.srt':assert '-->' in path.read_text('utf-8-sig')
        report.update(state='pass',size=len(content),outputs=[x['name'] for x in entry['files']])
        (result/(name+'.txt')).write_text(content,'utf8')
    except Exception as e:
        report.update(state='fail',error=repr(e))
    report['seconds']=round(time.monotonic()-t,2)
    print(report,flush=True);results.append(report)
    (result/'tools.json').write_text(json.dumps(results,indent=2,ensure_ascii=False),'utf8')
try:
    check_boundary()
    text='春天来了，河边的柳树发芽了。今天我们一起去公园散步。'
    news='车站旁开了一家书店。书店每周六举办读书会。读书会不用买票。参加者可以带一本旧书和别人交换。'
    img=source/'sample.png'
    clip=source/'sample.mp4'
    sound=source/'tts/配音.wav'
    def transcript(s,e):return '柳树发芽' in s and '公园散步' in s and len(e['files'])==1
    def audio(s,e):return len(e['files'])==2 and set(Path(x['name']).suffix for x in e['files'])=={'.wav','.mp3'}
    test('keywords',lambda s,e:'书店' in s and 1<=len(e['details']['terms'])<=5,news,count='5')
    test('summary',lambda s,e:len(s.splitlines())==2 and all(x in news for x in s.splitlines()),news,count=2)
    test('compare',lambda s,e:'蓝' in s and any(d<0 for d,_ in e['details']['diff']),'红色衣服',second='蓝色衣服')
    test('censor',lambda s,e:len(e['details']['matches'])==2 and e['details']['matches'][0]['start']==1,'🌙月亮是全网最低吗',custom=['月亮'])
    for typ in ['txt','docx','pdf']:
        test('doc-'+typ,lambda s,e:text in s,paths=[source/('sample.'+typ)],task='doc')
    test('doc-scan',lambda s,e:'喜欢的日子' in s,paths=[source/'scanned.pdf'],task='doc')
    test('ocr',lambda s,e:'喜欢的日子' in s and '公园散步' in s,paths=[img],mode='normal')
    test('hand',lambda s,e:'喜欢的日子' in s and '公园散步' in s,paths=[img],task='ocr',mode='hand')
    test('caption',lambda s,e:len(s)>16 and e['details']['ai'],paths=[img],style='写出清晨的心情，每条三十字以内')
    test('translate',lambda s,e:'park' in s.lower() and any(w in s.lower() for w in ('spring','willow')),text,source='简体中文',target='英语')
    for mode in ('basic','advanced'):
        test('rewrite-'+mode,lambda s,e:s!=news and '书' in s and ('周六' in s or '星期六' in s),news,task='rewrite',mode=mode,style='口语化')
    test('audio',transcript,paths=[sound])
    test('voice',transcript,paths=[source/'tts-m/配音.mp3'])
    test('video',transcript,paths=[clip])
    test('audio_extract',lambda s,e:len(e['files'])==1,paths=[clip])
    test('md5',lambda s,e:media.md5(clip) in s and len(e['files'])==1,paths=[clip])
    test('trim',lambda s,e:'1.9' in s,paths=[clip],**{'from':.1,'to':2})
    test('join',lambda s,e:len(e['files'])==1,paths=[clip,clip])
    test('watermark',lambda s,e:len(e['files'])==1,paths=[clip],mark='书店的周末')
    for i in (0,1,2,3):
        test('tts-'+str(i),audio,'Welcome to the weekend book club. Bring a book to share.' if i==0 else text,task='tts',voice=i,speed='1')
    for i in (.8,1.4):
        test('rate-'+str(i),audio,text,task='tts',voice=1,speed=str(i))
    assert len({hashlib.sha256((result/f'tts-{i}.wav').read_bytes()).digest() for i in (0,1,2,3)})==4
    print('voice speeds',[media.probe(result/n)[1] for n in ('rate-0.8.wav','tts-1.wav','rate-1.4.wav')],flush=True)
    assert media.probe(result/'rate-0.8.wav')[1]>media.probe(result/'tts-1.wav')[1]>media.probe(result/'rate-1.4.wav')[1]
    verify(all(x['state']=='pass' for x in results),[x['name'] for x in results if x['state']=='fail'])
    print('PASS',len(results),'jobs with private HTTPS')
finally:
    mobile.close();desktop.close()
