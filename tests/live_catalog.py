"""End-to-end API, queue, actual inference and result reads on an isolated database."""
import os,time,json,hashlib,sys,uuid
from pathlib import Path
from run_catalog import sample
from backend import writing, model, store, launcher
from backend.config import ROOT,DATA,PORT,TLS_PORT
from backend.app import make_app
if not DATA.is_relative_to(ROOT/'.qa'):raise RuntimeError('Use an isolated .qa database')
over_tls='--https' in sys.argv[1:]
path=DATA/('last-https' if over_tls else 'generated')
if any(not x.startswith('--') for x in sys.argv[1:]):path=DATA/'spotchecks'
path.mkdir(parents=True,exist_ok=True)
result=[]
if over_tls:
    import ssl,httpx
    key=(DATA/'panel.key').read_text('ascii')
    ctx=ssl.create_default_context(cafile=str(DATA/'workstation.crt'))
    client=httpx.Client(base_url=f'https://127.0.0.1:{TLS_PORT}',verify=ctx,timeout=30,trust_env=False)
    with httpx.Client(base_url=f'http://127.0.0.1:{PORT}',timeout=20,trust_env=False) as panel:
        reply=panel.post('/api/admin/pair',json={'owner':False,'address':f'https://127.0.0.1:{TLS_PORT}'},headers={'Authorization':'Bearer '+key})
        reply.raise_for_status()
        pair=reply.json()['data']
        assert pair['pin']==launcher.fingerprint()
        who=client.post('/api/pair',json={'code':pair['code']})
else:
    from fastapi.testclient import TestClient
    store.prepare();launcher.tls_setup()
    key=uuid.uuid4().hex
    client=TestClient(make_app(key,True))
    who=client.post('/api/admin/open',json={},headers={'Authorization':'Bearer '+key})
assert who.status_code==200,who.text
assert who.json()['user']['unlimited'] and (not over_tls or not who.json()['user']['is_owner'])
client.headers.update({'Authorization':'Bearer '+who.json()['token']})
def post(action,b):
    response=client.post('/api/'+action,json=b)
    assert response.status_code==200,response.text
    return response.json()
def wait(job):
    until=time.monotonic()+750
    while time.monotonic()<until:
        record=post('job',{'id':job})
        if record['state']=='done':return post('detail',{'id':record['history']})
        if record['state'] in ('cancelled','error'):raise ValueError(record['note'])
        time.sleep(.4)
    raise TimeoutError(job)
try:
    targets=[k for k in sys.argv[1:] if k!='--https']
    t=time.monotonic()
    for f in writing.FORMS:
        start=time.monotonic()
        name=f['key']
        if targets and name not in targets:continue
        try:
            data={'task':'create','key':name,'fields':sample(f)}
            answer=wait(post('submit',data)['id'])
            assert answer['title']==f['title'] and answer['request']['fields']==data['fields']
            body=answer['content']
            assert len(body)>1 and '<think>' not in body and body!=f['title']
            if name=='give_name':assert len(body.splitlines())==2
            if name=='wananchi_title':assert len(body.splitlines())==3
            if name=='excel':assert 'AVERAGE' in body.upper() and '=' in body
            if name=='translate':assert any(ch in body for ch in '日出桥太阳阳光')
            if name in writing.REPORTS:
                assert not writing.missing_facts('\n'.join(data['fields'].values()),body),'unsupported time or number'
            if name=='summary':assert '周末' in body and '周六' not in body and '捐' in body
            if name=='notice_tell':assert '周六' in body and '半天' in body and '检修' not in body
            if name=='notification':assert '周三' in body and '十点' in body
            if name=='meeting_min':assert all(t in body for t in ('周五','周四','小林')) and '下班前' not in body
            if name=='network_hotspots':assert '公园' in body and '试点' in body and '待确认' not in body and '？' in body
            if name=='news_making':
                assert '二十户' in body and '交换' in body and '待确认' not in body
                headline,article=body.split('\n\n',1)
                assert headline.strip() and '交换' in article and '二十户' in article and headline!=article
            if name=='notice_tell':assert '物业管理处' not in body
            if name=='resume_opt':assert '待确认' not in body
            error=''
        except Exception as ex:
            body='';error=repr(ex)
        row={'number':f['number'],'key':name,'title':f['title'],'fields':len(data['fields']),
           'elapsed':round(time.monotonic()-start,2),'chars':len(body),'sha256':hashlib.sha256(body.encode('utf8')).hexdigest(),'error':error}
        (path/(name+'.json')).write_text(json.dumps(dict(row,body=body,input=data),ensure_ascii=False,indent=2),'utf8')
        result.append(row)
        print(f['number'],name,row['chars'],error,flush=True)
        (path/'latest.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),'utf8')
    failed=sum(bool(r['error']) for r in result)
    assert post('profile',{})['user']['unlimited']
    with store.db() as c:
        assert not store.one(c,'SELECT 1 FROM usage WHERE uid=?',who.json()['user']['id'])
        assert not store.one(c,'SELECT 1 FROM orders WHERE uid=?',who.json()['user']['id'])
    summary=dict(tls=over_tls,all_tools_free=True,total=len(result),seconds=round(time.monotonic()-t,2),
                 failed=failed,chars=sum(r['chars'] for r in result))
    (path/'_summary.json').write_text(json.dumps(summary,indent=2),'utf8')
    print('finished',len(result),round(time.monotonic()-t,2),'failed',failed)
    if failed or len(result)!=len(set(targets) if targets else writing.FORMS):raise SystemExit(1)
finally:
    client.close()
    if not over_tls:model.model.stop()
