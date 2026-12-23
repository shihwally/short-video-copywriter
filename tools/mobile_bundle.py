"""Assemble large, streaming Android assets outside Gradle's heap. No network access."""
from pathlib import Path
import io, hashlib, os, json, shutil, struct, sys, zipfile
sys.path.insert(0,str(Path(__file__).resolve().parent))
from prepare_mobile import ASSETS, ROOT, sources, sha

def embed(unsigned,target):
    # Android uses standard ZIP32 central directory offsets. APKs here remain below
    # the 4 GiB sentinel, including their signing block. No ZIP64 records in APKs.
    limit=zipfile.ZIP64_LIMIT
    try:
        zipfile.ZIP64_LIMIT=0xffffffff
        _embed32(unsigned,target)
    finally:
        zipfile.ZIP64_LIMIT=limit
def _embed32(unsigned,target):
    shutil.copyfile(unsigned,target)
    print('Adding verified offline models',flush=True)
    with zipfile.ZipFile(target,'a',compression=zipfile.ZIP_DEFLATED,compresslevel=1,allowZip64=False) as z:
        assert not any(s.startswith('assets/offline/') for s in z.namelist())
        for f in ['mobile_models.json','mobile_rules.json','term_codes.json']:
            assert z.read('assets/'+f)==(ASSETS/f).read_bytes(),f
        for k,p in sources():
            # Avoid recompressing large quantized GGUF files; allow streaming for all assets.
            method=zipfile.ZIP_STORED if k.endswith('.gguf') else zipfile.ZIP_DEFLATED
            z.write(p,'assets/offline/'+k,compress_type=method)
    assert target.stat().st_size<2**31
    print('Embedded APK',target.stat().st_size,flush=True)
def check_credentials(z):
    """Chaquopy 17.2's bundled public CA store is the only permitted PEM in the APK."""
    ca='assets/chaquopy/cacert.pem'
    assert z.namelist().count(ca)==1
    data=z.read(ca)
    assert hashlib.sha256(data).hexdigest()=='2ef52ad56b4803e264045c915e55c236cbfa045b84b81efefc218a19eb44bd2b'
    assert b'PRIVATE KEY' not in data and b'-----BEGIN CERTIFICATE-----' in data
    for n in z.namelist():
        path=n.lower()
        assert not path.startswith('assets/admin'),n
        assert n==ca or not path.endswith(('.p12','.pfx','.jks','.pass','.key','.keystore','.pem')),n

def check_reader(z):
    assert z.read('assets/platforms.json')==(ROOT/'web/platforms.json').read_bytes()
    with zipfile.ZipFile(io.BytesIO(z.read('assets/chaquopy/app.imy'))) as embedded:
        expected={'wenan_sources.py','wenan_bridge.py','wenan_publishers.py'}
        assert len(embedded.namelist())==len(expected) and set(embedded.namelist())==expected
        for name in embedded.namelist():
            assert embedded.read(name)==(ROOT/'backend/public_media'/name).read_bytes(),name

def _verify_lib(name,data,abi):
    assert data[:5]==b'\x7fELF\x02'
    assert struct.unpack_from('<H',data,18)[0]==(183 if abi.startswith('arm') else 62)
    start=struct.unpack_from('<Q',data,32)[0]
    stride,count=struct.unpack_from('<HH',data,54)
    for i in range(count):
        offset=start+stride*i
        if struct.unpack_from('<I',data,offset)[0]==1:
            assert struct.unpack_from('<Q',data,offset+48)[0]>=16384,name

def check_apk(z):
    native_count=0
    index=json.loads(z.read('assets/mobile_models.json'))
    for name,values in index.items():
        if name.startswith('plus/') or name=='translate/madlad.gguf':continue
        key='assets/offline/'+name
        assert z.getinfo(key).file_size==values[0]
        with z.open(key) as f:assert hashlib.file_digest(f,'sha256').hexdigest()==values[1],key
    for p in (ROOT/'backend/lexicon').rglob('*'):
        if p.is_file():assert z.read('assets/'+p.relative_to(ROOT/'backend/lexicon').as_posix())==p.read_bytes(),p
    assert index['translate/madlad.gguf']==[1858129696,'fa4f14073b53bdadfa843cd986dc7e778cff2d65298fdb83b1fb5c6dcd0085d6']
    assert 'assets/offline/translate/madlad.gguf' not in z.namelist()
    assert not any(s.startswith('assets/offline/plus/') for s in z.namelist())
    wheel='yt_dlp-2026.12.12-py3-none-any.whl'
    assert hashlib.sha256(z.read('assets/public_media/'+wheel)).hexdigest() == '76b13e5485f34841bf10807be1103bb9d8e0551c0aef9aedbfd0e8eb69d9d974'
    assert z.read('assets/public_media/'+wheel)==(ROOT/'android/app/libs'/wheel).read_bytes()
    assert z.read('assets/mobile_rules.json')==(ASSETS/'mobile_rules.json').read_bytes()
    assert not any(s.endswith('examples.json') for s in z.namelist())
    for abi in ['arm64-v8a','x86_64']:
        prefix='lib/'+abi+'/'
        files=[s for s in z.namelist() if s.startswith(prefix) and s.endswith('.so')]
        for lib in ['python3.13','wenan_llm','sherpa-onnx-jni','onnxruntime','ffmpegkit','avcodec','mlkit_google_ocr_pipeline']:
            assert prefix+'lib'+lib+'.so' in files
        for name in files:
            _verify_lib(name,z.read(name),abi)
        native_count+=len(files)
        boot='assets/chaquopy/bootstrap-native/'+abi+'/'
        bootstrap_modules=[s for s in z.namelist() if s.startswith(boot) and s.endswith('.so')]
        assert bootstrap_modules
        for name in bootstrap_modules:_verify_lib(name,z.read(name),abi)
        native_count+=len(bootstrap_modules)
        for name in z.namelist():
            if not (name.startswith('assets/chaquopy/') and name.endswith('-'+abi+'.imy')):continue
            with zipfile.ZipFile(io.BytesIO(z.read(name))) as sub:
                libs=[k for k in sub.namelist() if k.endswith('.so')]
                if '/stdlib-' in name:assert len(libs)>0
                for lib in libs:_verify_lib(name+'/'+lib,sub.read(lib),abi)
                native_count+=len(libs)
    check_reader(z)
    check_credentials(z)
    assert not any(name in z.namelist() for name in ['assets/check-views.js','assets/examples.json'])
    for name in z.namelist():
        if name.endswith('.dex'):
            dex=z.read(name)
            for cls in (b'PhoneChecks',b'PhoneSuite',b'PhoneUiChecks',b'PhoneLimits',b'PhoneSourceChecks',b'PhonePublicFixture',
                        b'PhoneDownloadChecks',b'PhoneOnlineChecks',b'GuestScreen',b'PublicPageChecks',
                        b'PhonePublicTrace',b'NetworkComparison'):
                assert b'Lstudio/youguang/wenan/'+cls+b';' not in dex
    return f'All bundled model sizes and SHA-256 verified\narm64-v8a + x86_64, {native_count} ELF libraries including Python modules 16 KB aligned\nDebug test entry absent\n'
def plus():
    dst=ROOT/'dist/短视频文案-可选4B增强模型.zip'
    tmp=dst.with_suffix('.partial')
    manifest=json.loads((ASSETS/'mobile_models.json').read_text('utf8'))
    with zipfile.ZipFile(tmp,'w',compression=zipfile.ZIP_STORED,allowZip64=True) as z:
        for p in ['text.gguf','vision.gguf']:
            f=ROOT/'runtime/qwen'/p
            assert f.stat().st_size==manifest['plus/'+p][0] and sha(f)==manifest['plus/'+p][1]
            z.write(f,p)
    with zipfile.ZipFile(tmp) as z:
        assert z.testzip() is None
    tmp.replace(dst);print(dst.name,dst.stat().st_size,sha(dst),flush=True)
if __name__=='__main__':plus()
