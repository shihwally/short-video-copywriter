"""Local control panel. Only the pinned app API can listen on private network interfaces."""
from __future__ import annotations
import argparse, contextlib, datetime, hmac, http.client, ipaddress, json, os, secrets, socket, sys, threading, time, webbrowser
from pathlib import Path
from cryptography import x509
from cryptography.hazmat.primitives import hashes,serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID
from .config import DATA,PORT,TLS_PORT,ROOT,TEMP,initialize
from . import store
from .model import model

CERT=DATA/'workstation.crt'
KEY=DATA/'workstation.key'
ADMIN=DATA/'panel.key'
def tls_setup():
    initialize()
    if CERT.is_file() and KEY.is_file():return
    if CERT.exists() or KEY.exists():raise RuntimeError('证书文件不完整，请恢复备份。')
    key=rsa.generate_private_key(public_exponent=65537,key_size=3072)
    name=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,'Wenan Studio')])
    t=datetime.datetime.now(datetime.timezone.utc)
    cert=(x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
          .serial_number(x509.random_serial_number()).not_valid_before(t-datetime.timedelta(days=1))
          .not_valid_after(t+datetime.timedelta(days=3650))
          .add_extension(x509.BasicConstraints(ca=False,path_length=None),critical=True)
          .add_extension(x509.SubjectAlternativeName([x509.DNSName('localhost'),x509.IPAddress(ipaddress.ip_address('127.0.0.1'))]),critical=False)
          .sign(key,hashes.SHA256()))
    KEY.write_bytes(key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))
    CERT.write_bytes(cert.public_bytes(serialization.Encoding.PEM))

def fingerprint():
    return x509.load_pem_x509_certificate(CERT.read_bytes()).fingerprint(hashes.SHA256()).hex()

def lan_ips():
    out=[]
    try:addresses=socket.getaddrinfo(socket.gethostname(),None,socket.AF_INET)
    except OSError:addresses=[]
    for info in addresses:
        addr=info[4][0];a=ipaddress.ip_address(addr)
        if not any(a in ipaddress.ip_network(group) for group in ('10.0.0.0/8','172.16.0.0/12','192.168.0.0/16')):continue
        if addr not in out:out.append(addr)
    return sorted(out,key=lambda x:(not x.startswith('192.168.'),x))

def endpoints():
    ips=os.environ.get('WENAN_LISTEN','').split(',')
    return [f'https://{ip}:{TLS_PORT}' for ip in ips if ip]+[f'https://127.0.0.1:{TLS_PORT}']

def listen(addr,port):
    sock=socket.socket(socket.AF_INET,socket.SOCK_STREAM)
    try:
        if os.name=='nt':sock.setsockopt(socket.SOL_SOCKET,socket.SO_EXCLUSIVEADDRUSE,1)
        else:sock.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1)
        sock.bind((addr,port))
        sock.setblocking(False)
        return sock
    except BaseException:
        sock.close()
        raise

def current_service(stop=False):
    """Prove the listener holds this workspace's secret before opening the control panel."""
    if not ADMIN.is_file():return False
    c=http.client.HTTPConnection('127.0.0.1',PORT,timeout=2)
    try:
        challenge=secrets.token_hex(24)
        key=ADMIN.read_text('ascii').strip()
        if not key:return False
        c.request('GET','/api/instance/'+challenge)
        r=c.getresponse()
        if r.status!=200:return False
        expected=hmac.digest(key.encode(),('wenan-instance:'+challenge).encode(),'sha256').hex()
        if not hmac.compare_digest(expected,json.loads(r.read(1024)).get('proof','')):return False
        if stop:
            c.request('POST','/api/admin/shutdown',b'{"confirm":true}',
                      {'Content-Type':'application/json','Authorization':'Bearer '+key})
            r=c.getresponse()
            result=json.loads(r.read(4096))
            if r.status!=200 or not result.get('ok'):raise SystemExit(result.get('error','无法关闭服务。'))
            print('工作室正在关闭。',flush=True)
        return True
    except (OSError,ValueError,TypeError,AttributeError,http.client.HTTPException):
        return False
    finally:c.close()

def main():
    import uvicorn
    from .app import make_app
    from .jobs import DRAINING
    flags=argparse.ArgumentParser()
    flags.add_argument('--lan',action='store_true',help='允许配对手机访问本机私有局域网地址')
    flags.add_argument('--no-browser',action='store_true')
    flags.add_argument('--preload',action='store_true')
    flags.add_argument('--stop',action='store_true',help='在没有进行中的任务时关闭本工作室')
    args=flags.parse_args()
    initialize()
    def panel():
        if not args.no_browser and os.getenv('WENAN_NO_BROWSER')!='1' and ADMIN.exists():
            webbrowser.open(f'http://127.0.0.1:{PORT}/admin.html#'+ADMIN.read_text('ascii').strip())
    if args.stop:
        if not current_service(True):raise SystemExit('没有找到正在运行的本工作室。')
        return
    if current_service():
        panel();print('工作室已运行。');return
    try:desk_socket=listen('127.0.0.1',PORT)
    except OSError:
        for _ in range(8):
            time.sleep(.25)
            if current_service():panel();print('工作室已运行。');return
        raise SystemExit(f'本机管理端口 {PORT} 正被使用。请先关闭另一个工作室，再重新启动。')
    try:phone_sockets={'127.0.0.1':listen('127.0.0.1',TLS_PORT)}
    except OSError:
        desk_socket.close()
        raise SystemExit(f'手机端口 {TLS_PORT} 正被使用。请先关闭其他工作室。')
    ips=[]
    for addr in lan_ips() if args.lan else []:
        try:phone_sockets[addr]=listen(addr,TLS_PORT)
        except OSError:
            print('无法在以下地址连接手机，已跳过该地址。',addr,flush=True)
            continue
        ips.append(addr)
    DRAINING.clear()
    os.environ['WENAN_LISTEN']=','.join(ips)
    store.prepare();tls_setup()
    key=secrets.token_urlsafe(36)
    ADMIN.write_text(key,'ascii')
    def server(app,addr,port,tls):
        config=uvicorn.Config(app,host=addr,port=port,
            ssl_certfile=str(CERT) if tls else None,ssl_keyfile=str(KEY) if tls else None,
            log_level='warning',access_log=False,server_header=False,proxy_headers=False,
            limit_concurrency=64,ws='none',timeout_keep_alive=20)
        return uvicorn.Server(config)
    desktop=server(make_app(key,True,managed=True),'127.0.0.1',PORT,False)
    private_app=make_app()
    clients=[(server(private_app,addr,TLS_PORT,True),sock) for addr,sock in phone_sockets.items()]
    def start(srv,sock):
        try:srv.run(sockets=[sock])
        except (OSError,SystemExit):
            print('手机连接服务启动失败，请检查证书与端口。',flush=True)
            DRAINING.set()
    threads=[threading.Thread(target=start,args=pair,daemon=True) for pair in clients]
    for thread in threads:thread.start()
    def maintenance():
        while not DRAINING.wait(3600):
            try:store.cleanup()
            except Exception:print('定时清理未完成，下次会继续尝试。',flush=True)
        desktop.should_exit=True
        for srv,_ in clients:srv.should_exit=True
    threading.Thread(target=maintenance,daemon=True).start()
    def open_panel():
        for _ in range(100):
            if desktop.started and all(srv.started for srv,_ in clients):
                print('短视频文案已启动。请保留本窗口，结束时在管理页的「工作室设置」里关闭。',flush=True)
                print('控制台只在本机开放。手机连接方式为'+('局域网或 USB。' if ips else 'USB 或模拟器。'),flush=True)
                panel()
                if args.preload:
                    try:model.start()
                    except Exception as exc:print(exc)
                return
            time.sleep(.12)
    threading.Thread(target=open_panel,daemon=True).start()
    try:desktop.run(sockets=[desk_socket])
    except KeyboardInterrupt:pass
    finally:
        DRAINING.set()
        for srv,_ in clients:srv.should_exit=True
        for thread in threads:thread.join(6)
        for sock in (desk_socket,*phone_sockets.values()):sock.close()
        model.stop()
        if ADMIN.exists() and ADMIN.read_text('ascii')==key:ADMIN.unlink()

if __name__=='__main__':main()
