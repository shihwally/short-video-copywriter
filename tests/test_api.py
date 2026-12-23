"""Isolated integration checks for the desktop controller and mobile API. All channels are simulated."""
from pathlib import Path
import os,sys,tempfile,json,uuid,io,time,zipfile,hashlib,threading,base64,urllib.parse,sqlite3
import pytest
ROOT=Path(__file__).resolve().parents[1]
dirname=ROOT/'.qa'/('pytest-'+uuid.uuid4().hex[:10])
os.environ['WENAN_DATA']=str(dirname)
os.environ['WENAN_LISTEN']='192.168.42.7'
for k in ('SMS_URL','PAY_URL','CARRIER_URL','CONNECTOR_KEY'):
    os.environ.pop('WENAN_'+k,None)
from backend import app,store,launcher,jobs,config,extensions as ext,writing,links
from fastapi.testclient import TestClient
assert config.DATA==dirname
store.prepare();launcher.tls_setup()
key=uuid.uuid4().hex
desktop=TestClient(app.make_app(key,True))
client=TestClient(app.make_app())
def H(t):return {'Authorization':'Bearer '+t}
def check(r,expected=200):
    assert r.status_code==expected,(r.status_code,r.text[:140])
    return r.json()
def admin(op,status=200,**kw):return check(desktop.post('/api/admin/'+op,headers=H(key),json=kw),status)
def post(op,t='',status=200,**kw):return check(client.post('/api/'+op,headers=H(t) if t else {},json=kw),status)
def token(owner=False):
    cfg=admin('pair',owner=owner)['data']
    return post('pair',code=cfg['code'])['token']
def captcha(monkeypatch):
    with monkeypatch.context() as m:
        m.setattr(store.secrets,'choice',lambda alphabet:'T')
        r=post('captcha')
        assert base64.b64decode(r['image'].split(',')[1]).startswith(b'\x89PNG')
    return {'captcha_key':r['key'],'captcha':'TTTTT'}
def upload(t,name='稿子.txt',data=b'writing',status=200):
    return check(client.post('/api/upload',headers={**H(t),'X-Filename':urllib.parse.quote(name)},content=data),status)
def wait(t,j):
    for _ in range(80):
        r=post('job',t,id=j)
        if r['state'] in ('done','error','cancelled'):return r
        time.sleep(.05)
    raise TimeoutError(j)
@pytest.fixture(autouse=True)
def fresh():
    app._window.clear()
    with store.db(True) as c:
        c.execute("DELETE FROM config WHERE name!='seeded'")
    yield
    app._window.clear()
def test_boundary():
    assert desktop.get('/admin.html').status_code==200
    assert client.get('/admin.html').status_code==404
    assert client.post('/api/admin/open',json={}).status_code==404
    assert desktop.post('/api/admin/open',headers=H('wrong'),json={}).status_code==403
    assert desktop.post('/api/admin/open',headers={**H(key),'Host':'another.test'},json={}).status_code==403
    assert desktop.post('/api/admin/open',headers={**H(key),'Origin':'https://another.test'},json={}).status_code==403
    assert client.get('/api/health').json()['forms']==152
    assert client.post('/api/profile',json={}).status_code==401
    assert desktop.get('/data/panel.key').status_code==404
    conf=post('config')
    assert conf['personal'] is True and not conf['registration'] and not any(conf[k] for k in ('pay','sms','carrier'))
    assert 'words' not in conf
def test_stop_requires_local_secret_and_idle_service():
    import hmac
    enabled=TestClient(app.make_app(key,True,managed=True))
    challenge=uuid.uuid4().hex+uuid.uuid4().hex[:16]
    proof=check(enabled.get('/api/instance/'+challenge))['proof']
    assert proof==hmac.digest(key.encode(),('wenan-instance:'+challenge).encode(),'sha256').hex()
    assert client.get('/api/instance/'+challenge).status_code==404
    path='/api/admin/shutdown'
    assert client.post(path,json={'confirm':True}).status_code==404
    assert enabled.post(path,json={'confirm':True}).status_code==403
    assert enabled.post(path,json={},headers=H(key)).status_code==403
    assert desktop.post(path,json={'confirm':True},headers=H(key)).status_code==403
    t=token()
    who=post('profile',t)['user']['id']
    job=store.uid()
    try:
        with store.db(True) as c:
            c.execute("INSERT INTO jobs(id,uid,task,title,state,note,created,updated) VALUES(?,?,'video','test','running','',?,?)",(job,who,store.now(),store.now()))
        assert enabled.post(path,json={'confirm':True},headers=H(key)).status_code==409
        assert not jobs.DRAINING.is_set()
        with store.db(True) as c:c.execute('DELETE FROM jobs WHERE id=?',(job,))
        check(enabled.post(path,json={'confirm':True},headers=H(key)))
        assert jobs.DRAINING.is_set()
        post('submit',t,status=503,task='summary',text='示例')
    finally:jobs.DRAINING.clear()
def test_stable_certificate_and_pair():
    old=launcher.fingerprint()
    launcher.tls_setup()
    assert old==launcher.fingerprint() and len(old)==64
    cfg=admin('pair',owner=True)['data']
    assert cfg['server'].startswith('https://192.168.42.7:') and cfg['pin']==old and len(cfg['code'])==8
    newcfg=admin('pair',owner=True)['data']
    post('pair',status=400,code=cfg['code'])
    r=post('pair',code=newcfg['code'])
    assert r['user']['is_owner']
    post('pair',status=400,code=newcfg['code'])
    assert admin('open')['user']['id']==r['user']['id']
    admin('pair',status=400,address='https://other.test')
    admin('disable',status=400,id=r['user']['id'])
    admin('revoke',id=r['user']['id'])
    post('profile',r['token'],401)
def test_registration_password_recovery_and_logout(monkeypatch):
    user='studio'+uuid.uuid4().hex[:6]
    password=uuid.uuid4().hex
    post('register',status=400,login=user,password=password,**captcha(monkeypatch))
    admin('settings',values={'registration':True})
    bad=captcha(monkeypatch)
    post('register',status=400,login=user,password=password,**dict(bad,captcha='TTTTX'))
    post('register',status=400,login=user,password=password,**bad)
    a=post('register',login=user,password=password,**captcha(monkeypatch))
    t=a['token'];uid=a['user']['id']
    assert a['user']['password'] and 'pw' not in a['user']
    post('register',status=400,login=user.swapcase(),password=password,**captcha(monkeypatch))
    post('password',t,400,login=user,old_password='bad',password='replaced')
    post('login',status=400,login=user,password='bad')
    second=post('login',login=user,password=password)['token']
    changed=post('password',t,login=user,old_password=password,password=password+'0')['token']
    post('profile',second,401);post('profile',t,401)
    assert post('profile',changed)['user']['login']==user
    reset=admin('reset',id=uid)['code']
    new=post('reset',login=user,code=reset,password=password+'X')['token']
    post('reset',status=400,login=user,code=reset,password=password+'Y')
    post('login',status=400,login=user,password=password+'0')
    post('profile',changed,401);post('profile',new)
    post('logout',new);post('profile',new,401)
    with store.db() as c:
        dbpw=store.one(c,'SELECT pw FROM users WHERE id=?',uid)['pw']
        assert password not in dbpw and dbpw!=password
def test_profile_first_password_disable_delete():
    a=token();user=post('profile',a)['user']
    body={'nickname':'工作室同学','bio':'喜欢拍摄','avatar':'橙'}
    changed=post('edit_profile',a,**body)['user']
    assert all(changed[k]==v for k,v in body.items())
    name=uuid.uuid4().hex
    auth=post('password',a,login=name,password=name+'p')['token']
    admin('disable',id=user['id']);post('profile',auth,401)
    post('login',status=400,login=name,password=name+'p')
    admin('disable',id=user['id'])
    auth=post('login',login=name,password=name+'p')['token']
    item=upload(auth)
    other=token()
    other_file=upload(other,data=b'keep')
    own_job=wait(auth,post('submit',auth,task='doc',uploads=[item['id']])['id'])
    assert own_job['state']=='done'
    post('ticket',auth,kind='在线客服',body='qa')
    post('save',auth,text='注销样本文字',title='日记')
    post('delete_account',auth,400,confirm='确认注销',password='bad')
    assert post('profile',auth)['user']['id']==user['id']
    assert client.get('/api/media/'+item['id'],headers=H(auth)).status_code==200
    post('delete_account',auth,confirm='确认注销',password=name+'p')
    post('profile',auth,401)
    assert not list(config.MEDIA.glob(item['id']+'.*'))
    assert client.get('/api/media/'+other_file['id'],headers=H(other)).content==b'keep'
    with store.db() as c:
        for table in ('uploads','jobs','sessions','history','tickets','orders'):
            assert not store.one(c,'SELECT 1 FROM '+table+' WHERE uid=?',user['id'])
def test_personal_and_membership_payment():
    a=token();me=post('profile',a)['user'];uid=me['id']
    post('order',a,400,days=30,cents=0)
    admin('settings',values={'personal':False,'price30':1600,'price365':9900,'free_daily':0})
    assert not post('profile',a)['user']['unlimited']
    post('submit',a,402,task='translate',text='hello')
    post('order',a,400,days=30,cents=1)
    post('order',a,400,days=30,cents=1600,channel='wechat')
    first=post('order',a,days=30,cents=1600)
    second=post('order',a,days=365,cents=9900)
    post('cancel_order',a,id=second['id'])
    admin('confirm',status=400,id=second['id'],reference='cancelled')
    ref=uuid.uuid4().hex;admin('confirm',id=first['id'],reference=ref)
    admin('confirm',status=400,id=first['id'],reference=ref)
    user=post('profile',a)['user']
    assert user['unlimited'] and user['member_until']>=time.time()+30*86400-5
    assert {x['state'] for x in post('orders',a)['items']}=={'cancelled','paid'}
    admin('membership',id=uid,days=2)
    assert post('profile',a)['user']['member_until']==user['member_until']+2*86400
    admin('membership',id=uid,days=0)
    assert not post('profile',a)['user']['unlimited']
    admin('settings',values={'price30':0})
    assert post('order',a,days=30,cents=0)['state']=='paid'
    assert post('profile',a)['user']['unlimited']
def test_signed_payment_contract(monkeypatch):
    admin('settings',values={'personal':False,'price30':1250})
    monkeypatch.setenv('WENAN_PAY_URL','https://checkout.example.test/issue')
    monkeypatch.setenv('WENAN_CONNECTOR_KEY',uuid.uuid4().hex)
    a=token()
    def fake_post(endpoint,*,content,headers,**opts):
        assert endpoint.startswith('https://checkout.example.test/')
        assert headers['X-Wenan-Signature']==ext.signature(headers['X-Wenan-Time'],content)
        item=json.loads(content)
        assert item['amount_fen']==1250 and item['channel'] in ('wechat','alipay')
        return ext.httpx.Response(200,request=ext.httpx.Request('POST',endpoint),json={'ok':True,'url':'https://checkout.example.test/pay'})
    for channel in ('wechat','alipay'):
        order=post('order',a,days=30,cents=1250,channel=channel)
        with monkeypatch.context() as m:
            m.setattr(ext.httpx,'post',fake_post)
            assert post('pay_link',a,id=order['id'])['url'].endswith('/pay')
        data=dict(channel=channel,amount_fen=1250,currency='CNY',id=order['id'],reference=uuid.uuid4().hex,status='paid')
        def callback(d,ts=None,valid=True):
            raw=store.dump(d).encode()
            ts=str(ts or store.now())
            return client.post('/api/channel/paid',content=raw,headers={'X-Wenan-Time':ts,'X-Wenan-Signature':ext.signature(ts,raw) if valid else 'invalid'})
        assert callback(data,valid=False).status_code==403
        assert callback(data,store.now()-900).status_code==403
        assert callback(dict(data,amount_fen=1)).status_code==400
        assert callback(dict(data,channel='manual')).status_code==400
        assert callback(data).status_code==200
        before=post('profile',a)['user']['member_until']
        assert callback(data).status_code==200
        assert post('profile',a)['user']['member_until']==before
        assert callback(dict(data,reference='changed')).status_code==400
def test_sms_and_carrier_contract(monkeypatch):
    admin('settings',values={'registration':True})
    assert not post('config')['sms']
    monkeypatch.setenv('WENAN_SMS_URL','https://sms.example.test/issue')
    monkeypatch.setenv('WENAN_CARRIER_URL','https://auth.example.test/check')
    monkeypatch.setenv('WENAN_CONNECTOR_KEY',uuid.uuid4().hex)
    sent={};number='+15555550109'
    def endpoint(url,*,content,headers,**kw):
        assert headers['X-Wenan-Signature']==ext.signature(headers['X-Wenan-Time'],content)
        body=json.loads(content)
        result={'ok':True}
        if 'sms.' in url:sent.update(body)
        elif body['action']=='authorize':result.update(url='https://auth.example.test/signin')
        elif body['action']=='check':result.update(verified=True,phone=number,id=body['id'])
        return ext.httpx.Response(200,request=ext.httpx.Request('POST',url),json=result)
    monkeypatch.setattr(ext.httpx,'post',endpoint)
    post('sms_send',phone=number,**captcha(monkeypatch))
    post('sms_send',status=429,phone=number,**captcha(monkeypatch))
    post('sms_login',status=400,phone=number,code='XXXXX')
    account=post('sms_login',phone=number,code=sent['code'])
    assert account['user']['phone'].endswith(number[-4:]) and number not in json.dumps(account)
    post('sms_login',status=400,phone=number,code=sent['code'])
    info=post('carrier_start')
    assert post('carrier_finish',challenge=info['challenge'])['user']['id']==account['user']['id']
    post('carrier_finish',status=400,challenge=info['challenge'])
def test_upload_isolation_and_cancel():
    a,b=token(),token()
    doc=upload(a)
    for path in ('../test.txt','bad.exe','dir/report.pdf','C:\\private.txt'):upload(a,path,status=400)
    upload(a,data=b'',status=400)
    assert client.get('/api/media/'+doc['id'],headers=H(b)).status_code==404
    post('submit',b,404,task='doc',uploads=[doc['id']])
    post('submit',a,400,task='video',uploads=[doc['id']])
    task=post('submit',a,task='doc',uploads=[doc['id']])
    res=wait(a,task['id'])
    assert res['state']=='done'
    assert post('detail',a,id=res['history'])['content']=='writing'
    post('detail',b,404,id=res['history']);post('job',b,404,id=task['id'])
    assert client.get('/api/export/'+res['history']+'/txt',headers=H(b)).status_code==404
    post('delete',b,id=res['history'])
    assert len(post('history',a,group='extract')['items'])==1
    post('remove_input',a,id=doc['id'])
    assert client.get('/api/media/'+doc['id'],headers=H(a)).status_code==404
def test_private_voice_preview(monkeypatch):
    post('dictate',status=401,pcm='AAAA')
    t=token()
    post('dictate',t,status=400,pcm='<not-audio>')
    post('dictate',t,status=400,pcm='A'*440004)
    post('dictate',t,status=400,pcm=base64.b64encode(b'123').decode())
    before=set(config.TEMP.iterdir())
    silent=base64.b64encode(bytes(32000)).decode()
    assert post('dictate',t,pcm=silent)=={'text':''}
    def asr(path,work,progress,preview):
        import wave
        with wave.open(str(path),'rb') as source:
            assert source.getframerate()==16000 and source.getnframes()==16000
            assert source.getsampwidth()==2 and source.getnchannels()==1
        assert preview
        return {'text':'这是一句听写。'}
    monkeypatch.setattr(jobs.media,'asr',asr)
    frame=base64.b64encode(b'\x00\x02'*16000).decode()
    assert post('dictate',t,pcm=frame)=={'text':'这是一句听写。'}
    assert set(config.TEMP.iterdir())==before and not post('history',t)['items']
    with store.db(True) as c:
        c.execute("INSERT OR REPLACE INTO config VALUES('personal','false')")
    post('dictate',t,status=403,pcm=frame)

def test_job_cancel_before_commit(monkeypatch):
    a=token()
    waiting=threading.Event()
    resume=threading.Event()
    def hold(*args):
        waiting.set();resume.wait(5)
        return {'text':'cancelled output'}
    monkeypatch.setattr(jobs,'perform',hold)
    task=post('submit',a,task='summary',text='a')
    assert waiting.wait(2)
    post('cancel',a,id=task['id'])
    resume.set()
    time.sleep(.2)
    assert post('job',a,id=task['id'])['state']=='cancelled'
    assert not post('history',a)['items']
def test_notes_filters_exports():
    a=token()
    item=post('save',a,title='春',text='春天 🌇\n春风，江南。')
    post('favorite',a,id=item['id'])
    post('save',a,id=item['id'],title='春日',text='春天 🌇\n春风，江南岸。')
    assert post('history',a,group='favorite',q='江南岸')['items'][0]['title']=='春日'
    post('delete',a,400,group='all')
    for fmt in ('txt','docx','pdf'):
        r=client.get('/api/export/'+item['id']+'/'+fmt,headers=H(a));assert r.status_code==200
        if fmt=='txt':assert '江南岸' in r.content.decode('utf-8-sig')
        if fmt=='docx':assert zipfile.is_zipfile(io.BytesIO(r.content))
        if fmt=='pdf':assert r.content.startswith(b'%PDF')
    post('delete',a,group='note',confirm='清空')
    assert not post('history',a)['items']
def test_bulk_export_stream_and_isolation():
    a=token();b=token()
    for url in ('/api/notes.json','/api/template.csv'):
        assert client.get(url).status_code==401
    sample=client.get('/api/template.csv',headers=H(a)).content.decode('utf-8-sig')
    assert sample.startswith('分类,标题,正文') and '清晨的车站' in sample
    inputs=[{'title':f'作品 {n}','body':f'第 {n} 份，第一行。\n下一行，"文字"。'} for n in range(500)]
    assert post('import_notes',a,items=inputs)==dict(added=500,skipped=0)
    assert post('import_notes',a,items=inputs)==dict(added=0,skipped=500)
    a_data=check(client.get('/api/notes.json',headers=H(a)))
    assert a_data['version']==1
    assert [{'title':d['title'],'body':d['body']} for d in a_data['items']]==inputs
    assert check(client.get('/api/notes.json',headers=H(b)))['items']==[]
    post('import_notes',a,status=400,items=inputs+[inputs[0]])
def test_materials_and_support():
    a,b=token(),token()
    assert len(post('materials',a)['items'])>=28
    title=uuid.uuid4().hex
    admin('material',category='读书',title=title,body='一杯茶')
    item=next(o for o in post('materials',b)['items'] if o['title']==title)
    admin('material',id=item['id'],category='读书',title=title,body='两杯茶')
    assert any(x['body']=='两杯茶' for x in post('materials',b)['items'])
    admin('remove_material',id=item['id'])
    assert all(x['title']!=title for x in post('materials',a)['items'])
    for name in ('意见建议','举报或投诉','在线客服','内容举报'):
        post('ticket',a,kind=name,body='检查 '+name)
    assert not post('tickets',b)['items']
    rows=post('tickets',a)['items'];assert len(rows)==4
    admin('reply',id=rows[0]['id'],answer='已处理')
    assert any(x['answer']=='已处理' for x in post('tickets',a)['items'])
def test_catalog_validation():
    from run_catalog import sample
    assert len(writing.FORMS)==152 and len(set(f['key'] for f in writing.FORMS))==152
    for f in writing.FORMS:
        inp=sample(f)
        prompt,_=writing.form_prompt(f['key'],inp)
        for k,v in inp.items():assert str(v) in prompt
        for item in f['fields']:
            name=item['name']
            if item['type']=='choice':
                for c in item['options']:
                    choice='确切，自然' if c=='自定义' else c
                    p,_=writing.form_prompt(f['key'],{**inp,name:choice})
                    assert choice in p
                with pytest.raises(ValueError):writing.form_prompt(f['key'],{**inp,name:'x'*99})
            else:
                with pytest.raises(ValueError):writing.form_prompt(f['key'],{**inp,name:'x'*(item['limit']+1)})
        with pytest.raises(ValueError):writing.form_prompt(f['key'],{})
def test_short_factual_forms(monkeypatch):
    source='社区周六举办旧物交换，二十户居民参加'
    monkeypatch.setattr(writing.model,'chat',lambda *args,**kw:'社区旧物交换吸引住户参加')
    assert writing.finish_news('news_making',source,source)=='社区旧物交换吸引住户参加\n\n'+source+'。'
    monkeypatch.setattr(writing.model,'chat',lambda *args,**kw:'周日30户参加交换会')
    text=writing.finish_news('news_making',source,source)
    assert '周日' not in text and '30' not in text and source in text
    sample='城市公园试点延长开放时间，从[待确认]起至[待确认]结束。你会去吗？'
    assert writing.finish_news('network_hotspots','城市公园试点延长开放时间',sample)=='城市公园试点延长开放时间。你会去吗？'
    assert '[发布单位]' in writing.fact_check('notice_tell','阅览室暂停开放','公告\n阅览室暂停开放。\n物业管理处','',100)
    assert '物业管理处' in writing.fact_check('notice_tell','物业管理处发布','公告\n阅览室暂停开放。\n物业管理处','',100)
    assert writing.fact_check('resume_opt','跟进项目','跟进项目\n[待确认]','',100)=='跟进项目'

def test_mobile_reporting_and_formula_corrections(monkeypatch):
    sample='拜访了四家客户，收集两条需求，下周安排试用'
    bad='2023年10月5日，完成六次拜访，签约四家。'
    monkeypatch.setattr(writing.model,'chat',lambda *args,**kw:bad)
    for key in writing.WORK_REPORTS:
        body=writing.fact_check(key,sample,bad,'',100)
        assert '四家客户' in body and '两条需求' in body and '下周安排试用' in body
        assert not writing.missing_facts(sample,body)
        assert '2023' not in body and '签约' not in body
    formula=writing.formula_result('= AVERAGEIF(B2:B20, ">0")\n无正数时为0')
    assert formula.startswith('=AVERAGEIF(B2:B20,">0")') and '#DIV/0!' in formula and '时为0' not in formula
    assert '$A$1:$A$55' in writing.formula_result('`=AVERAGEIF($A$1:$A$55;"<>2")`')
    nested='=IFERROR(AVERAGEIF(B2:B20,">0"),0)'
    assert nested==writing.formula_result(nested)

def test_public_import_scope():
    assert links.extract_url('一段分享 https://site.test/p/abc?x=y。')=='https://site.test/p/abc?x=y'
    for uri in ['http://user:pass@example.org/','file:///C:/text.txt','https://example.org:18742/test','http://bad host/']:
        with pytest.raises(ValueError):links.parse(uri)
    for ip in ['127.0.0.1','10.1.1.1','192.168.0.1','169.254.169.254','::1','fc00::1']:
        with pytest.raises(ValueError):links.connect_public(ip,443,timeout=.2)
    markup='<html><title>阳光</title><article>湖面很亮<img src="/1.gif"><img src="/2.jpg"><video src="/v.mp4"></video></article></html>'
    title,desc,clips,images=links.parse_page('https://studio.test/in',markup)
    assert (title,desc)==('阳光','湖面很亮') and len(clips)==1 and len(images)==2
def test_public_forms_validation_and_throttle():
    a=token()
    post('submit',a,400,task='create',key='unknown',fields={'v':'x'})
    post('submit',a,400,task='create',key='agreement',fields={'x':'x'})
    post('submit',a,400,task='create',key='sequel_ai',fields={'续写文案内容':'读书','续写字数':'0'})
    for i in range(8):post('login',status=400,login='missing',password=uuid.uuid4().hex)
    post('login',status=429,login='missing',password=uuid.uuid4().hex)

def test_encrypted_workspace_restore_and_signature_isolation():
    from backend import backup
    a=token()
    item=post('save',a,title='保留文案',text='备份和还原的日子')
    source=dirname/'backup-fixture.txt'
    source.write_text('可下载的输出','utf8')
    with store.db(True) as c:
        jobs.store_file(c,item['uid'],source,'导出.txt',item['id'])
    upload(a,data=b'exclude-input')
    secret=uuid.uuid4().hex
    dest=backup.create(secret,folder=dirname/'archives')
    assert b'SQLite format 3' not in dest.read_bytes() and b'PK\x03\x04' not in dest.read_bytes()[:40]
    base=dirname/'restore'
    with pytest.raises(ValueError):backup.restore(dest,uuid.uuid4().hex,base)
    tampered=dirname/'invalid.wenan'
    broken=bytearray(dest.read_bytes());broken[-17]^=1;tampered.write_bytes(broken)
    with pytest.raises(ValueError):backup.restore(tampered,secret,base)
    assert not list(base.iterdir())
    out=backup.restore(dest,secret,base)
    assert not (out/'.signing').exists() and not (out/'workstation.key').exists()
    backup.restore_launchers(out)
    scripts=list(out.glob('*.cmd'))
    assert len(scripts)==5
    for script in scripts:
        assert b'WENAN_DATA=%~dp0' in script.read_bytes() and b'\r\n' in script.read_bytes()
    assert '备份与恢复.cmd' in (out/'备份已恢复的工作室.cmd').read_text('utf8')
    assert 'USB连接手机.cmd' in (out/'USB连接已恢复的工作室.cmd').read_text('utf8')
    con=sqlite3.connect(out/'wenan.sqlite')
    try:
        for sql in ('SELECT count(*) FROM sessions','SELECT count(*) FROM claims','SELECT count(*) FROM uploads WHERE history IS NULL'):
            assert con.execute(sql).fetchone()[0]==0
        assert con.execute('SELECT content FROM history WHERE id=?',(item['id'],)).fetchone()[0]==item['content']
        rel=con.execute('SELECT path FROM uploads WHERE history=?',(item['id'],)).fetchone()[0]
        assert (out/'media'/rel).read_text('utf8')=='可下载的输出'
    finally:con.close()
    dummy=dirname/'isolated-key'
    (dummy/'.signing').mkdir(parents=True)
    for n in backup.SIGN_FILES:(dummy/n).write_bytes(os.urandom(64))
    signing=backup.create(secret,folder=dirname/'archives',signing=True,project=dummy)
    keydir=backup.restore(signing,secret,base)
    assert not (keydir/'wenan.sqlite').exists() and out.exists()
    for n in backup.SIGN_FILES:assert (keydir/n).read_bytes()==(dummy/n).read_bytes()

def test_library_migration_ownership_pagination_and_expiry():
    cfg=admin('pair',owner=False)['data']
    assert admin('pair_status',code=cfg['code'])['active']
    admin('cancel_pair',code=cfg['code'])
    assert not admin('pair_status',code=cfg['code'])['active']
    post('pair',status=400,code=cfg['code'])
    a,b=token(),token()
    rows=[{'title':str(i),'body':'首段\n第二行，含有"引号"','category':'自建分类'} for i in range(45)]
    assert admin('import_materials',items=rows+[rows[4]])=={'added':45,'skipped':1}
    assert admin('import_materials',items=rows)=={'added':0,'skipped':45}
    first=post('library',a,category='自建分类')
    second=post('library',b,category='自建分类',offset=40)
    assert first['more'] and len(first['items'])==40 and first['total']==45
    assert not second['more'] and len(second['items'])==5
    assert {x['title'] for x in first['items']+second['items']}=={str(i) for i in range(45)}
    assert post('library',b,category='自建分类',q='引号')['total']==45
    post('import_notes',a,400,items=[rows[0],{'title':'缺少正文'}])
    assert not post('history',a)['items']
    assert post('import_notes',a,items=rows)=={'added':45,'skipped':0}
    assert post('import_notes',a,items=rows)['skipped']==45
    assert not post('export_notes',b)['items']
    assert len(post('export_notes',a)['items'])==10
    assert post('export_notes',a,offset=40)['items'][4]['body']==rows[0]['body']
    assert not post('export_notes',a,offset=40)['more']

def test_quota_success_failure_and_storage(monkeypatch):
    a=token();b=token()
    admin('settings',values={'personal':False,'free_daily':1})
    doc=upload(a);foreign=upload(b)
    assert post('stats',a)['inputs']['n']==1
    def failing(*args):raise ValueError('测试失败')
    monkeypatch.setattr(jobs,'perform',failing)
    bad=post('submit',a,task='translate',text='hello')
    assert wait(a,bad['id'])['state']=='error'
    for i in range(40):
        if post('profile',a)['user']['remaining']==1:break
        time.sleep(.05)
    assert post('profile',a)['user']['remaining']==1
    monkeypatch.setattr(jobs,'perform',lambda *args:{'text':'你好'})
    good=post('submit',a,task='translate',text='hello')
    assert wait(a,good['id'])['state']=='done'
    assert post('profile',a)['user']['remaining']==0
    post('submit',a,402,task='translate',text='hello')
    detail=post('detail',a,id=wait(a,good['id'])['history'])
    src=dirname/'keep-media-test.txt';src.write_text('保留附件','utf8')
    with store.db(True) as c:kept=jobs.store_file(c,detail['uid'],src,'文案.txt',detail['id'])
    post('clear_inputs',a,400,confirm='other')
    post('clear_inputs',a,confirm='清理')
    assert post('stats',a)['inputs']['n']==0 and post('stats',b)['inputs']['n']==1
    assert client.get('/api/media/'+doc['id'],headers=H(a)).status_code==404
    assert client.get('/api/media/'+foreign['id'],headers=H(b)).status_code==200
    assert client.get('/api/media/'+kept['id'],headers=H(a)).content=='保留附件'.encode()
    assert post('history',a)['items'][0]['preview']=='你好'
    post('delete',a,group='all',confirm='清空')
    assert client.get('/api/media/'+kept['id'],headers=H(a)).status_code==404
    assert post('profile',a)['user']['remaining']==0

def test_unexpected_types_do_not_leak_internal_errors():
    a=token()
    for op,data in [('history',{'group':[]}),('detail',{'id':{}}),('order',{'days':None}),
                    ('submit',{'task':'censor','text':'abc','options':{'custom':None}}),('ticket',{'kind':[]})]:
        post(op,a,400,**data)
    assert client.post('/api/profile',json=['x']).status_code==400

@pytest.mark.parametrize('filename',['sponsor-wechat.png','sponsor-alipay.jpg'])
def test_private_support_art_not_served_in_public_project(filename):
    assert not (ROOT/'web'/filename).exists()
    assert desktop.get('/'+filename).status_code==404
    assert client.get('/'+filename).status_code==404
