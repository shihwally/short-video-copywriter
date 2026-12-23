"""Optional public CASIA-HWDB2-line test. Keep images and transcriptions in isolated .qa only."""
from pathlib import Path
from urllib.request import urlopen
from urllib.parse import urlsplit
import json, hashlib, re, sys, ssl, time, unicodedata, os
from backend.config import ROOT,DATA,TLS_PORT,PORT
import httpx

OUTPUT=ROOT/'.qa/ink'
OUTPUT.mkdir(parents=True,exist_ok=True)
def fetch():
    dataset='Teklia/CASIA-HWDB2-line'
    result=[]
    for split in ('test','train'):
        url='https://datasets-server.huggingface.co/first-rows?dataset='+dataset.replace('/','%2F')+'&config=default&split='+split
        try:
            with urlopen(url,timeout=16) as r:rows=json.load(r)['rows']
            for row in rows[:12]:
                direct=row['row']['image']['src']
                parts=urlsplit(direct)
                if parts.scheme!='https' or not (parts.hostname or '').endswith('.huggingface.co'):raise ValueError('not a public dataset asset')
                with urlopen(direct,timeout=16) as r:data=r.read(4*1024*1024)
                ext='png' if data.startswith(b'\x89PNG') else 'jpg' if data.startswith(b'\xff\xd8') else None
                if not ext:raise ValueError('Unexpected file')
                name=split+'-'+str(row['row_idx'])+'.'+ext
                (OUTPUT/name).write_bytes(data)
                result.append(dict(file=name,truth=row['row']['text'],sha256=hashlib.sha256(data).hexdigest()))
                (OUTPUT/'input.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),'utf8')
                print('saved public sample',name,len(data),flush=True)
            if result:break
        except Exception as ex:
            print('public sample unavailable',split,repr(ex)[:110],flush=True)
            if result:break
    if not result:raise SystemExit(1)

def normalize(text):
    return re.sub(r'[^\w]','',unicodedata.normalize('NFKC',text))
def distance(a,b):
    x=list(range(len(a)+1))
    for i,y in enumerate(b,1):
        before=x;x=[i]
        for j,z in enumerate(a,1):x.append(min(x[-1]+1,before[j]+1,before[j-1]+int(z!=y)))
    return x[-1]

def test():
    assert DATA.is_relative_to(ROOT/'.qa')
    admin=httpx.Client(base_url=f'http://127.0.0.1:{PORT}/api/admin/',trust_env=False,headers={'Authorization':'Bearer '+(DATA/'panel.key').read_text('ascii')})
    ctx=ssl.create_default_context(cafile=str(DATA/'workstation.crt'))
    app=httpx.Client(base_url=f'https://127.0.0.1:{TLS_PORT}/api/',verify=ctx,timeout=30,trust_env=False)
    code=admin.post('pair',json={'owner':False,'address':f'https://127.0.0.1:{TLS_PORT}'}).raise_for_status().json()['data']['code']
    def post(op,**body):return app.post(op,json=body).raise_for_status().json()
    app.headers.update({'Authorization':'Bearer '+post('pair',code=code)['token']})
    rows=json.loads((OUTPUT/'input.json').read_text('utf8'))
    report=[]
    for row in rows:
        file=OUTPUT/row['file']
        assert hashlib.sha256(file.read_bytes()).hexdigest()==row['sha256']
        f=app.post('upload',headers={'X-Filename':file.name,'Content-Type':'application/octet-stream'},content=file.read_bytes()).raise_for_status().json()
        job=post('submit',task='ocr',options={'mode':'hand'},uploads=[f['id']])
        for _ in range(720):
            r=post('job',id=job['id'])
            if r['state'] in ('done','error','cancelled'):break
            time.sleep(.4)
        value=post('detail',id=r['history'])['content'] if r['state']=='done' else ''
        (OUTPUT/(file.stem+'.txt')).write_text(value,'utf8')
        a=normalize(row['truth']);b=normalize(value)
        rec={'file':file.name,'sha256':row['sha256'],'state':r['state'],'expected_chars':len(a),'actual_chars':len(b),'edit_distance':distance(a,b)}
        report.append(rec)
        print(file.name,rec['state'],len(a),len(b),rec['edit_distance'],flush=True)
    total=sum(r['expected_chars'] for r in report)
    bad=sum(r['edit_distance'] for r in report)
    data={'dataset':'https://huggingface.co/datasets/Teklia/CASIA-HWDB2-line','rows':report,'normalized_reference_length':total,'normalized_edits':bad,'character_error_rate':bad/total}
    print('total',total,'distance',bad,'CER',round(bad/total,4))
    (OUTPUT/'report.json').write_text(json.dumps(data,indent=2),'utf8')
    assert all(r['state']=='done' for r in report) and bad<total*.5
if __name__=='__main__':
    if '--fetch' in sys.argv:fetch()
    else:test()
