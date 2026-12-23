"""Build a source ZIP and a standalone private Windows ZIP64 from a strict list of project paths."""
import argparse,hashlib,os,shutil,sys,zipfile,tempfile,re
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
# Isolated Python omits the script directory. Resolve the bundled checks beside this file.
sys.path.insert(0,str(ROOT/'tools'))
DIST=ROOT/'dist'
NAME='短视频文案'
VER='2.1.2'
APK=DIST/f'WenanStudio-{VER}.apk'
SOURCE=DIST/f'{NAME}-源码-{VER}.zip'
BUNDLE=DIST/f'{NAME}-电脑后台含模型和源码-{VER}.zip'
SKIP={'.qa','.local','.git','.signing','.gradle','__pycache__','.pytest_cache','.idea','node_modules','backups','restored','local.properties','direct_url.json'}
DENY={'.p12','.jks','.keystore','.key','.pass','.db','.sqlite','.sqlite3','.wenan','.log','.pyc','.env','.idsig','.tmp'}
DEV={'playwright','greenlet','iniconfig','pluggy','pygments','pytest','_pytest','py.py'}
def digest(p):
    with p.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def permitted(p):
    rel=p.relative_to(ROOT)
    if p.name.startswith('temporary-') and p.suffix=='.wav':return False
    if p.is_symlink() or getattr(p,'is_junction',lambda:False)():raise ValueError('Unexpected link '+str(rel))
    if p.suffix.lower() in {'.aar','.whl'} or p.name=='libwenan_llm.so':return False
    if set(rel.parts)&SKIP or p.suffix.lower() in DENY or p.name.startswith('sponsor-'):return False
    if rel.parts[0]=='android' and 'build' in rel.parts:return False
    if rel.parts[0]=='.deps':
        package=rel.parts[1]
        if package in DEV|{'bin','include'} or package.split('-')[0] in DEV:return False
    if rel.parts[:4]==('runtime','ocr','deps','bin'):return False
    if rel.parts[0]=='runtime' and p.suffix.lower()=='.pem':
        if b'PRIVATE KEY' in p.read_bytes():raise ValueError('private key')
    return True
def tree(prefix):
    f=ROOT/prefix
    if not f.exists():raise ValueError('Missing '+str(prefix))
    for path,parent_dirs,files in os.walk(f):
        here=Path(path)
        parent_dirs[:]=sorted(d for d in parent_dirs if permitted(here/d))
        for name in sorted(files):
            p=here/name
            if permitted(p):yield p
def select(full,check=True):
    for folder in ['android','backend','web','tools','tests','docs','.github']:
        yield from tree(folder)
    for file in ['.gitignore','start.py','backup_cli.py','启动工作室.cmd','仅本机启动.cmd','关闭工作室.cmd','备份与恢复.cmd',
                 '检查运行环境.cmd','USB连接手机.cmd','安装离线版到手机.cmd','README.md','.gitattributes','LICENSE','SECURITY.md','CONTRIBUTING.md','THIRD_PARTY_NOTICES.md','requirements.txt','requirements-ocr.txt','requirements-tests.txt']:
        p=ROOT/file
        if not p.is_file():
            if check:raise FileNotFoundError(file)
            continue
        yield p
    if full:
        for folder in ['runtime','.deps']:yield from tree(folder)
        if check:
            yield APK
            yield DIST/f'android-verification-{VER}.txt'
def verify_code():
    for p in ROOT.glob('*.cmd'):
        data=p.read_bytes()
        if b'\r\n' not in data or b'\n' in data.replace(b'\r\n',b''):
            raise ValueError('Use Windows CRLF in '+p.name)
    from mobile_bundle import check_credentials, check_reader
    with zipfile.ZipFile(APK) as z:
        check_credentials(z)
        check_reader(z)
        if z.testzip():raise ValueError('Corrupt APK')
        for p in tree('web'):
            if not p.name.startswith('admin') and z.read('assets/'+p.name)!=p.read_bytes():raise ValueError('Rebuild the APK after editing '+str(p))
        for p in tree('backend/lexicon'):
            if z.read('assets/'+p.relative_to(ROOT/'backend/lexicon').as_posix())!=p.read_bytes():raise ValueError('Rebuild after changing '+str(p))
        if 'assets/offline/translate/madlad.gguf' in z.namelist():raise ValueError('Optional translation model must remain separate')
        if any('admin.' in s for s in z.namelist()):raise ValueError('Unexpected control panel in APK')
    if digest(APK) not in (DIST/f'android-verification-{VER}.txt').read_text('utf8'):raise ValueError('Release verification report does not match')
def source_guide(p):
    return p.read_bytes()

def pack(full):
    out=BUNDLE if full else SOURCE
    files=list(select(full))
    tmp=out.with_suffix('.part')
    with zipfile.ZipFile(tmp,'w',compression=zipfile.ZIP_DEFLATED,compresslevel=3,allowZip64=True) as z:
        for p in files:
            rel=p.relative_to(ROOT)
            dest='WenanStudio/'+rel.as_posix()
            method=zipfile.ZIP_STORED if p.stat().st_size>8*1024**2 or p.suffix.lower() in {'.png','.jpg','.apk','.jar','.gguf','.onnx'} else zipfile.ZIP_DEFLATED
            if not full and rel.as_posix() in ('README.md','使用指南.html'):
                z.writestr(dest,source_guide(p),compress_type=method)
            else:
                z.write(p,dest,compress_type=method)
    with zipfile.ZipFile(tmp) as z:
        names=z.namelist()
        assert len(names)==len(set(n.casefold() for n in names))==len(files)
        assert all(n.startswith('WenanStudio/') and '..' not in Path(n).parts and not (set(Path(n).parts)&SKIP) and Path(n).suffix not in DENY for n in names)
        if not full:assert not any(n.startswith(('WenanStudio/runtime/','WenanStudio/.deps/','WenanStudio/dist/')) for n in names)
        for name in ('web/catalog.json','web/platforms.json','backend/public_download.py','backend/public_media/wenan_bridge.py','backend/public_media/wenan_sources.py',
                     'backend/public_media/wenan_publishers.py','tools/check_phone_album.py','tools/check_direct_downloads.py',
                     'tools/fetch_android.py','docs/guide.md','LICENSE','backend/app.py','android/gradlew.bat','android/gradle/wrapper/gradle-wrapper.jar','android/app/libs/zxing-core-3.5.3.jar','启动工作室.cmd','安装离线版到手机.cmd','USB连接手机.cmd','tools/usb_phone.py','README.md'):
            assert 'WenanStudio/'+name in names
        if full:
            assert all('WenanStudio/'+n in names for n in ['.deps/fastapi/__init__.py','runtime/python/python.exe','runtime/qwen/text.gguf','dist/'+APK.name])
        print('Checking ZIP entries',len(files),flush=True)
        broken=z.testzip()
        if broken:raise ValueError('ZIP CRC failed '+broken)
    tmp.replace(out)
    print(out.name,out.stat().st_size,flush=True)
def pilot():
    dest=ROOT/'.qa'/'跨目录 测试'/'WenanStudio'
    dest.mkdir(parents=True,exist_ok=True)
    count=size=0
    for p in select(True,check=False):
        q=dest/p.relative_to(ROOT)
        if not q.resolve().is_relative_to(dest.resolve()):raise ValueError('Unexpected destination')
        if q.is_file() and (q.stat().st_mtime_ns,q.stat().st_size)==(p.stat().st_mtime_ns,p.stat().st_size):continue
        q.parent.mkdir(exist_ok=True,parents=True)
        shutil.copy2(p,q)
        count+=1;size+=p.stat().st_size
    print('Pilot updated',count,size)
if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--pilot',action='store_true')
    args=parser.parse_args()
    if args.pilot:pilot()
    else:
        verify_code()
        pack(False);pack(True)
        output=''.join(digest(p)+'  '+p.name+'\n' for p in [APK,SOURCE,BUNDLE])
        (DIST/f'SHA256SUMS-{VER}.txt').write_text(output,'utf8')
        print(output)
