"""Real isolated launcher, HTTPS, optional inference, persistent login, clean stop, second launch."""
import os,sys,subprocess,time,shutil,socket,ssl,json,uuid,importlib,hashlib,hmac,urllib.request,http.client
from pathlib import Path
root=Path(__file__).resolve().parents[1]
data=root/'.qa'/('boot-'+uuid.uuid4().hex[:10])
data.mkdir(parents=True)
proc=None
def ports():
    sockets=[]
    try:
        for i in range(3):
            s=socket.socket();s.bind(('127.0.0.1',0));sockets.append(s)
        return [s.getsockname()[1] for s in sockets]
    finally:
        for s in sockets:s.close()
port,tls,model=ports()
env={k:v for k,v in os.environ.items() if not k.startswith(('WENAN_','PYTHON'))}
env.update(WENAN_PORT=str(port),WENAN_TLS_PORT=str(tls),WENAN_MODEL_PORT=str(model),WENAN_DATA=str(data))
if '--cpu' in sys.argv:
    env.update(WENAN_GPU='0',CUDA_VISIBLE_DEVICES='-1')
    print('Testing CPU inference with CUDA devices hidden',flush=True)
cmd=[str(root/'runtime/python/python.exe'),'-I','-B','-X','utf8','-u',str(root/'start.py')]
def launch(opts=None):
    return subprocess.Popen(cmd+['--no-browser']+(opts or []),cwd=root,env=env,stdin=subprocess.DEVNULL,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
def post(api,payload={},key='',private=False):
    conn=(http.client.HTTPSConnection('127.0.0.1',tls,context=ssl.create_default_context(cafile=str(data/'workstation.crt')),timeout=8)
          if private else http.client.HTTPConnection('127.0.0.1',port,timeout=8))
    try:
        conn.request('POST','/api/'+api,json.dumps(payload,ensure_ascii=False).encode('utf8'),{'Content-Type':'application/json','Authorization':'Bearer '+key})
        r=conn.getresponse()
        result=json.loads(r.read())
        if r.status!=200:raise AssertionError((api,r.status,result.get('error')))
        return result
    finally:conn.close()
def start():
    global proc
    proc=launch()
    for _ in range(150):
        if proc.poll() is not None:raise RuntimeError(proc.stdout.read().decode('utf8','replace')[-620:])
        try:
            key=(data/'panel.key').read_text('ascii')
            if key and post('admin/overview',key=key)['settings']['brand']=='短视频文案':return key
        except (OSError,ValueError,http.client.HTTPException):pass
        time.sleep(.18)
    raise TimeoutError('service failed to start')
def stop():
    global proc
    if proc is None:return
    try:
        if proc.poll() is None:
            stopper=launch(['--stop'])
            log=stopper.communicate(timeout=15)[0].decode('utf8','replace')
            assert stopper.returncode==0,log
        proc.wait(15)
        assert proc.returncode==0 and not (data/'panel.key').exists() and not (data/'model.key').exists()
        for p in (port,tls,model):
            with socket.socket() as s:
                s.settimeout(.5);assert s.connect_ex(('127.0.0.1',p))!=0
    finally:
        if proc.poll() is None:proc.terminate();proc.wait(12)
        proc=None
def submit(payload):
    job=post('submit',payload,token,True)['id']
    for _ in range(1200):
        record=post('job',{'id':job},token,True)
        if record['state']=='done':return post('detail',{'id':record['history']},token,True)
        if record['state'] in ('error','cancelled'):raise ValueError(record['note'])
        time.sleep(.4)
    raise TimeoutError('mobile task')
try:
    key=start()
    overview=post('admin/overview',key=key)
    assert overview['counts']['users']==1 and overview['counts']['materials']==128
    assert overview['counts']['jobs']==overview['counts']['history']==overview['counts']['orders']==0
    assert overview['settings']['personal'] and not any(overview['channels'].values())
    print('PASS clean workspace, personal, private channels off, 128 materials',flush=True)
    conn=post('admin/pair',{'owner':True},key)['data']
    token=post('pair',{'code':conn['code']},private=True)['token']
    me=post('profile',key=token,private=True)['user']
    assert me['unlimited'] and me['is_owner']
    other=launch()
    out=other.communicate(timeout=30)[0].decode('utf8','replace')
    assert other.returncode==0 and '已运行' in out
    assert (data/'panel.key').read_text('ascii')==key
    print('PASS owner pairing and duplicate start reused instance',flush=True)
    if '--model' in sys.argv:
        entry=submit({'task':'create','key':'translate','fields':{'翻译文章':'We watched the sunrise from the old bridge.','语言':'中文'}})
        assert '日出' in entry['content'] and '桥' in entry['content'],entry['content']
        print('PASS mobile model after relocation',entry['content'][:50],flush=True)
    else:
        entry=submit({'task':'summary','text':'一本旧书。第二页。'})
    before=entry['content'];old=key
    stop()
    key=start()
    assert old!=key and conn['pin']==post('admin/overview',key=key)['connection']['pin']
    assert before==post('detail',{'id':entry['id']},token,True)['content']
    stop()
    print('PASS retained login and result, fresh panel key, no process or listener left',flush=True)
finally:
    if proc is not None:stop()
