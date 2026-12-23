"""Operator-run, authenticated local backups. No session or device credentials are copied."""
from __future__ import annotations
import datetime as dt,hashlib,json,os,re,shutil,sqlite3,tempfile,zipfile
from pathlib import Path
from cryptography.hazmat.primitives.ciphers import Cipher,algorithms,modes
from cryptography.hazmat.primitives.kdf.scrypt import Scrypt
from cryptography.exceptions import InvalidTag
from .config import ROOT,DATA

MAGIC=b'WENAN-ARCHIVE-1\n'
SLICE=2**20
MAX_SIZE=60*1024**3
SIGN_FILES=('.signing/youguang-release.p12','.signing/release.pass')
def protect_key(passphrase,salt):
    if len(passphrase)<10 or len(passphrase)>200:raise ValueError('备份口令须为 10 到 200 个字符。')
    return Scrypt(salt=salt,length=32,n=2**16,r=8,p=1).derive(passphrase.encode('utf-8'))

def encrypt(source:Path,dest:Path,password):
    salt=os.urandom(16);nonce=os.urandom(12)
    header=MAGIC+salt+nonce
    if source.stat().st_size>MAX_SIZE:raise ValueError('超过单份加密备份 60 GB 的限制，请改用整目录离线迁移。')
    ctx=Cipher(algorithms.AES(protect_key(password,salt)),modes.GCM(nonce)).encryptor()
    ctx.authenticate_additional_data(header)
    with source.open('rb') as src,dest.open('xb') as out:
        out.write(header)
        for block in iter(lambda:src.read(SLICE),b''):out.write(ctx.update(block))
        out.write(ctx.finalize());out.write(ctx.tag);out.flush();os.fsync(out.fileno())
def decrypt(source,dest,password):
    size=source.stat().st_size
    start=len(MAGIC)+28
    if not start+16<size<=MAX_SIZE+start+16:raise ValueError('备份大小不正确。')
    with source.open('rb') as src,dest.open('xb') as out:
        header=src.read(start)
        if not header.startswith(MAGIC):raise ValueError('请选择本工作室的备份文件。')
        key=protect_key(password,header[-28:-12]);nonce=header[-12:]
        src.seek(-16,2);tag=src.read(16);src.seek(start)
        ctx=Cipher(algorithms.AES(key),modes.GCM(nonce,tag)).decryptor()
        ctx.authenticate_additional_data(header)
        remain=size-start-16
        while remain:
            block=src.read(min(remain,SLICE))
            if not block:raise ValueError('备份不完整。')
            remain-=len(block)
            out.write(ctx.update(block))
        try:out.write(ctx.finalize())
        except InvalidTag as e:raise ValueError('口令不正确或备份已损坏。') from e
def list_media(conn):
    items={}
    for path,size in conn.execute('SELECT path,size FROM uploads WHERE history IS NOT NULL'):
        if not re.fullmatch(r'[a-f0-9]{32}\.[a-z0-9]{1,8}',path) or not 0<size<=1024**3:
            raise ValueError('发现无效的媒体文件记录。')
        items[path]=size
    return items
def snapshot(data:Path,target:Path):
    path=data/'wenan.sqlite'
    if not path.is_file():raise ValueError('工作室尚未初始化，请先启动一次工作室。')
    src=sqlite3.connect(path.as_uri()+'?mode=ro',uri=True,timeout=20)
    dst=sqlite3.connect(target)
    try:
        src.backup(dst,pages=256)
        dst.execute('PRAGMA journal_mode=DELETE')
        dst.execute('PRAGMA secure_delete=ON')
        dst.execute('DELETE FROM sessions');dst.execute('DELETE FROM claims')
        if dst.execute("SELECT 1 FROM sqlite_master WHERE name='usage' AND type='table'").fetchone():
            dst.execute('DELETE FROM usage WHERE finished=0')
        dst.execute("DELETE FROM uploads WHERE history IS NULL")
        dst.execute("UPDATE jobs SET state='error',note='备份时尚未完成，请重新提交。' WHERE state IN ('running','queued')")
        dst.commit();dst.execute('VACUUM')
        if dst.execute('PRAGMA integrity_check').fetchone()[0]!='ok':raise ValueError('数据库检查失败。')
        return list_media(dst)
    finally:src.close();dst.close()

def create(password:str,data:Path=DATA,folder:Path=ROOT/'backups',*,signing=False,project:Path=ROOT):
    kind='signing' if signing else 'workspace'
    folder=folder.resolve();folder.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(dir=folder,ignore_cleanup_errors=True) as scratch:
        tmp=Path(scratch)
        files={}
        if signing:
            for name in SIGN_FILES:
                if not (project/name).is_file():raise ValueError('缺少安卓签名文件，无法备份。')
                files[name]=project/name
        else:
            copy=tmp/'wenan.sqlite'
            media=snapshot(data.resolve(),copy)
            files['wenan.sqlite']=copy
            for path,size in media.items():
                p=data/'media'/path
                if not p.is_file() or p.is_symlink() or p.stat().st_size!=size:
                    raise ValueError('历史文件已更改或缺失。请检查磁盘，避免备份时删除历史。')
                files['media/'+path]=p
        total=sum(p.stat().st_size for p in files.values())
        if total>MAX_SIZE-2**20 or shutil.disk_usage(folder).free<total*2+100*2**20:
            raise ValueError('空间不足或超出单份备份上限。请保留至少两倍空闲空间。')
        meta=dict(version=1,kind=kind,created=dt.datetime.now(dt.timezone.utc).isoformat(),files={})
        archive=tmp/'copy.zip'
        with zipfile.ZipFile(archive,'x',zipfile.ZIP_STORED,allowZip64=True) as z:
            for n,p in files.items():
                h=hashlib.sha256()
                with p.open('rb') as src,z.open(n,'w',force_zip64=True) as out:
                    for block in iter(lambda:src.read(SLICE),b''):
                        h.update(block);out.write(block)
                meta['files'][n]=h.hexdigest()
            z.writestr('manifest.json',json.dumps(meta))
        enc=tmp/'copy.wenan'
        encrypt(archive,enc,password)
        dest=folder/(kind+'-'+dt.datetime.now().strftime('%Y%m%d-%H%M%S')+'-'+os.urandom(3).hex()+'.wenan')
        enc.rename(dest)
    return dest

def restore_launchers(folder:Path):
    # Keep all operator actions on the restored database, even after closing the console.
    for title,action in [('启动已恢复的工作室','启动工作室'),('关闭已恢复的工作室','关闭工作室'),
                         ('USB连接已恢复的工作室','USB连接手机'),
                         ('备份已恢复的工作室','备份与恢复'),('仅本机启动已恢复的工作室','仅本机启动')]:
        cmd=('@echo off\nsetlocal DisableDelayedExpansion\nchcp 65001 >nul\n'
             'set "WENAN_DATA=%~dp0"\ncd /d "%~dp0..\\.."\n'
             'call ".\\'+action+'.cmd"\n')
        (folder/(title+'.cmd')).write_text(cmd,encoding='utf-8',newline='\r\n')

def restore(source:Path,password:str,base:Path=ROOT/'restored'):
    base=base.resolve();base.mkdir(parents=True,exist_ok=True)
    if not source.is_file():raise ValueError('找不到备份文件。')
    if shutil.disk_usage(base).free<source.stat().st_size*2+100*2**20:raise ValueError('目标磁盘空间不足。')
    with tempfile.TemporaryDirectory(dir=base,ignore_cleanup_errors=True) as scratch:
        tmp=Path(scratch);verified=tmp/'verified.zip'
        decrypt(source,verified,password)
        output=tmp/'restored'
        output.mkdir()
        with zipfile.ZipFile(verified) as z:
            if z.getinfo('manifest.json').file_size>32*2**20:raise ValueError('备份清单过大。')
            m=json.loads(z.read('manifest.json'))
            kind=m['kind']
            names=z.namelist()
            if m['version']!=1 or kind not in ('signing','workspace') or len(names)!=len(set(names)) or set(names)!=(set(m['files'])|{'manifest.json'}):
                raise ValueError('备份目录不完整。')
            if kind=='signing' and set(m['files'])!=set(SIGN_FILES):raise ValueError('签名备份结构有误。')
            for name,expected in m['files'].items():
                if kind=='workspace' and name!='wenan.sqlite' and not re.fullmatch(r'media/[a-f0-9]{32}\.[a-z0-9]{1,8}',name):
                    raise ValueError('无效的备份路径。')
                target=output/name
                if not target.resolve().is_relative_to(output) or z.getinfo(name).compress_type!=zipfile.ZIP_STORED:
                    raise ValueError('备份格式不正确。')
                target.parent.mkdir(exist_ok=True,parents=True)
                h=hashlib.sha256()
                with z.open(name) as src,target.open('xb') as out:
                    for block in iter(lambda:src.read(SLICE),b''):
                        h.update(block);out.write(block)
                if h.hexdigest()!=expected:raise ValueError('备份文件校验失败。')
        if kind=='workspace':
            data=output/'wenan.sqlite'
            c=sqlite3.connect(data.as_uri()+'?mode=ro',uri=True)
            try:
                if c.execute('PRAGMA integrity_check').fetchone()[0]!='ok' or c.execute('PRAGMA foreign_key_check').fetchone():
                    raise ValueError('数据库一致性检查失败。')
                if c.execute('SELECT count(*) FROM sessions').fetchone()[0] or c.execute('SELECT count(*) FROM claims').fetchone()[0]:
                    raise ValueError('备份不应包含登录会话。')
                media=list_media(c)
                if set(m['files'])!=({'wenan.sqlite'}|{'media/'+name for name in media}):raise ValueError('文件索引不一致。')
                for name,size in media.items():
                    if (output/'media'/name).stat().st_size!=size:raise ValueError('媒体文件大小不一致。')
            finally:c.close()
            if base==(ROOT/'restored').resolve():restore_launchers(output)
        dest=base/(kind+'-'+dt.datetime.now().strftime('%Y%m%d-%H%M%S')+'-'+os.urandom(3).hex())
        output.rename(dest)
        return dest
