"""Verify all operator shortcuts against an isolated Windows copy, including an actual re-backup."""
import os,sys,uuid,shutil,subprocess,sqlite3,json,time,socket,http.client,secrets
from pathlib import Path

root=Path(__file__).resolve().parents[1]
if '.qa' not in root.parts or os.name!='nt':raise SystemExit('This test needs a Windows staging copy under .qa.')
sys.path[:0]=[str(root),str(root/'.deps')]
from backend import backup
data=root/'.qa'/('恢复源 '+uuid.uuid4().hex[:8])
ports=[]
for _ in range(3):
    sock=socket.socket()
    sock.bind(('127.0.0.1',0))
    ports.append(sock)
port,tls,model=[s.getsockname()[1] for s in ports]
for s in ports:s.close()
env={k:v for k,v in os.environ.items() if not k.startswith(('WENAN_','PYTHON'))}
env.update(WENAN_NO_BROWSER='1',WENAN_PORT=str(port),WENAN_TLS_PORT=str(tls),WENAN_MODEL_PORT=str(model),WENAN_DATA=str(data))
secret=secrets.token_hex(22)
marker='分开保存 '+uuid.uuid4().hex
def api(folder,op,body):
    c=http.client.HTTPConnection('127.0.0.1',port,timeout=5)
    try:
        c.request('POST','/api/admin/'+op,json.dumps(body).encode(),{'Authorization':'Bearer '+(folder/'panel.key').read_text('ascii').strip(),'Content-Type':'application/json'})
        resp=c.getresponse()
        if resp.status!=200:raise ValueError(resp.status)
        return json.loads(resp.read())
    finally:c.close()
def launch(path):
    return subprocess.Popen([os.environ['COMSPEC'],'/d','/c',path.name],cwd=path.parent,env=env,stdin=subprocess.DEVNULL,
              stdout=subprocess.PIPE,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
def exercise(start,stop,folder,edit=False):
    proc=launch(start)
    try:
        for i in range(180):
            if proc.poll() is not None:raise RuntimeError(proc.stdout.read().decode('utf8','replace')[:380])
            try:
                settings=api(folder,'overview',{})['settings']
                break
            except (FileNotFoundError,OSError,http.client.HTTPException,ValueError):time.sleep(.15)
        else:raise RuntimeError('No service')
        if edit:
            assert not settings['welcome']
            api(folder,'settings',{'values':{'welcome':marker}})
        else:
            assert settings['welcome']==marker
            api(folder,'settings',{'values':{'welcome':marker+' restored'}})
        closer=launch(stop)
        transcript=closer.communicate(timeout=20)[0].decode('utf8','replace')
        assert not closer.returncode and '正在关闭' in transcript,transcript[:340]
        assert proc.wait(timeout=15)==0 and not (folder/'panel.key').exists()
    finally:
        if proc.poll() is None:
            try:api(folder,'shutdown',{'confirm':True});proc.wait(timeout=13)
            except Exception:proc.terminate();proc.wait(5)

def welcome(path):
    with sqlite3.connect((path/'wenan.sqlite').as_uri()+'?mode=ro',uri=True) as db:
        return json.loads(db.execute("select val from config where name='welcome'").fetchone()[0])

exercise(root/'仅本机启动.cmd',root/'关闭工作室.cmd',data,True)
file=backup.create(secret,data=data,folder=data/'archives')
restored=backup.restore(file,secret)
assert welcome(data)==welcome(restored)==marker
print('PASS original CMD, original settings, encrypted archive, isolated restore',flush=True)
exercise(restored/'仅本机启动已恢复的工作室.cmd',restored/'关闭已恢复的工作室.cmd',restored)
assert welcome(data)==marker and welcome(restored)==marker+' restored'
print('PASS restored CMD start/stop and independent changes',flush=True)
# Run the backup wrapper in a dedicated test folder. A script using the same API substitutes only the
# interactive passphrase prompt, never a real operator script or key.
fixture=data/'备用 入口'
probe=fixture/'restored'/'工作室 样例'
probe.mkdir(parents=True)
shutil.copy2(restored/'wenan.sqlite',probe/'wenan.sqlite')
shutil.copy2(restored/'备份已恢复的工作室.cmd',probe/'备份已恢复的工作室.cmd')
(fixture/'备份与恢复.cmd').write_text('@echo off\n"'+sys.executable+'" -I -X utf8 -B "check_data.py"\n',encoding='utf8')
(fixture/'check_data.py').write_text(
    'import sys,os,secrets,sqlite3,json\nfrom pathlib import Path\n'+
    'sys.path[:0]='+repr([str(root),str(root/'.deps')])+'\n'+
    'from backend import backup\nfrom backend.config import DATA\n'+
    'assert DATA=='+repr(str(probe)).join(['Path(',')'])+'\n'+
    'pw=secrets.token_hex(18)\n'+
    "out=backup.restore(backup.create(pw,folder=DATA/'archives'),pw,DATA/'verification')\n"+
    "c=sqlite3.connect(out/'wenan.sqlite')\n"+
    '''assert json.loads(c.execute("select val from config where name='welcome'").fetchone()[0])=='''+repr(marker+' restored')+'\n'+
    "print('PASS restored backup selection')\n",encoding='utf8')
child=launch(probe/'备份已恢复的工作室.cmd')
text=child.communicate(timeout=35)[0].decode('utf-8','replace')
assert child.returncode==0 and 'PASS restored backup selection' in text,text[-330:]
print('PASS restored backup wrapper selects correct data, second archive decrypts with updated value',flush=True)
shutil.copy2(restored/'USB连接已恢复的工作室.cmd',probe/'USB连接已恢复的工作室.cmd')
(fixture/'USB连接手机.cmd').write_text('@echo off\n"'+sys.executable+'" -I -X utf8 -B "check_usb.py"\n',encoding='utf8',newline='\r\n')
(fixture/'check_usb.py').write_text(
    'from pathlib import Path\nimport os\nassert Path(os.environ["WENAN_DATA"]).resolve()==Path('+
    repr(str(probe))+')\nprint("PASS USB selection")\n',encoding='utf8')
child=launch(probe/'USB连接已恢复的工作室.cmd')
text=child.communicate(timeout=15)[0].decode('utf8','replace')
assert child.returncode==0 and 'PASS USB selection' in text,text[-350:]
for shortcut in [root/'USB连接手机.cmd',restored/'USB连接已恢复的工作室.cmd']:
    t=subprocess.run([os.environ['COMSPEC'],'/d','/c',shortcut.name],cwd=shortcut.parent,
        env=env,input=b'0\r\n \r\n',capture_output=True,timeout=24,creationflags=subprocess.CREATE_NO_WINDOW)
    assert not t.returncode and not t.stderr and '仅连接已安装的手机' in t.stdout.decode('utf8'),t.stdout[-250:]
print('PASS restored USB path and real CMD menus with safe exit',flush=True)
