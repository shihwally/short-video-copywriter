"""Offline Android build and release signing. Private key material stays beside this checkout."""
from pathlib import Path
import argparse, hashlib, json, os, secrets, subprocess, zipfile, sys
sys.path.insert(0,str(Path(__file__).resolve().parent))
from prepare_mobile import prepare,sha as digest
from mobile_bundle import embed,check_apk
root=Path(__file__).resolve().parents[1]
android=root/'android'
private=root/'.signing'
dist=root/'dist'
out=android/'app/build/outputs/apk/release'
jdk=Path(os.getenv('JAVA_HOME',r'C:\Program Files (x86)\Android\openjdk\jdk-17.0.14'))
sdk=Path(os.getenv('ANDROID_HOME',os.getenv('ANDROID_SDK_ROOT',r'C:\Program Files (x86)\Android\android-sdk')))
bt=sdk/'build-tools/35.0.0'
sign=[jdk/'bin/java.exe','-Xmx4096m','-jar',bt/'lib/apksigner.jar']
def call(*args,capture=False):
    opts={'stdout':subprocess.PIPE,'stderr':subprocess.STDOUT} if capture else {}
    r=subprocess.run([str(a) for a in args],cwd=android,env={**os.environ,'JAVA_HOME':str(jdk),'ANDROID_HOME':str(sdk)},**opts)
    text=(r.stdout or b'').decode('utf8','replace')
    if r.returncode:
        print(text);raise SystemExit(r.returncode)
    return text
def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sign-only',action='store_true')
    parser.add_argument('--online',action='store_true',help='Allow Gradle to obtain missing build dependencies')
    args=parser.parse_args()
    if not (bt/'aapt2.exe').exists() or not (jdk/'bin/keytool.exe').exists():raise SystemExit('Please set ANDROID_HOME and JAVA_HOME (JDK 17).')
    if not args.sign_only:
        prepare()
        call(android/'gradlew.bat',*([] if args.online else ['--offline']),'--no-daemon','--max-workers=2',
            '-Dorg.gradle.jvmargs=-Xmx2048m -XX:TieredStopAtLevel=1 -Dfile.encoding=UTF-8',':app:assembleRelease',':app:lintRelease')
    unsigned=out/'app-release-unsigned.apk'
    assert unsigned.is_file()
    private.mkdir(exist_ok=True);dist.mkdir(exist_ok=True)
    key=private/'youguang-release.p12';pw=private/'release.pass'
    output=dist/'WenanStudio-2.1.2.apk'
    alias='youguang-studio'
    if key.exists()!=pw.exists():raise SystemExit('Restore your original .signing files first.')
    if not key.exists():
        if any(dist.glob('*.apk')) or any((root/'dist').glob('*.apk')):
            raise SystemExit('Existing APK requires the previous .signing backup.')
        pw.write_text(secrets.token_urlsafe(36)+'\n','ascii')
        call(jdk/'bin/keytool.exe','-genkeypair','-alias',alias,'-keyalg','RSA','-keysize','3072','-validity','10000',
             '-storetype','PKCS12','-keystore',key,'-storepass:file',pw,'-dname','CN=Youguang Studio, O=Personal Studio','-noprompt')
    complete=out/'with-assets.apk'
    embed(unsigned,complete)
    aligned=out/'aligned-offline.apk'
    call(bt/'zipalign.exe','-P','16','-f','4',complete,aligned)
    temp=out/'verified-signed.apk'
    call(*sign,'sign','--ks',key,'--ks-key-alias',alias,'--ks-pass','file:'+str(pw),
        '--v1-signing-enabled','true','--v2-signing-enabled','true','--v3-signing-enabled','true','--v4-signing-enabled','false','--out',temp,aligned)
    report=call(*sign,'verify','--verbose','--print-certs',temp,capture=True)
    assert all('Verified using v'+str(i)+' scheme' in report and any(line.startswith('Verified using v'+str(i)+' scheme') and line.endswith('true') for line in report.splitlines()) for i in (2,3))
    call(bt/'zipalign.exe','-c','-P','16','4',temp)
    badge=call(bt/'aapt2.exe','dump','badging',temp,capture=True)
    assert "package: name='studio.youguang.wenan'" in badge and 'application-debuggable' not in badge and "versionName='2.1.2'" in badge and "versionCode='9'" in badge
    assert "application-label:'短视频文案'" in badge, 'Android launcher name is incorrect'
    with zipfile.ZipFile(temp) as z:
        assert z.testzip() is None
        model_info=check_apk(z)
        forms=json.loads(z.read('assets/catalog.json'))
        assert len(forms)==152
        assets=[p for p in (root/'web').iterdir() if p.is_file() and not p.name.startswith('admin')]
        for p in assets:
            assert z.read('assets/'+p.name)==p.read_bytes(),p
        overlay=os.environ.get('WENAN_SUPPORT_ASSETS')
        for name in ('sponsor-wechat.png','sponsor-alipay.jpg'):
            path='assets/'+name
            if overlay:
                assert z.read(path)==(Path(overlay)/name).read_bytes()
            else:
                assert path not in z.namelist()
    assert temp.stat().st_size<2**31
    temp.replace(output)
    sha=digest(output)
    (dist/'android-verification-2.1.2.txt').write_text(f'{output.name}\nSHA-256 {sha}\nzipalign passed\nEmbedded interface verified, 152 forms\n'+model_info+report+'\n'+badge,'utf8')
    print(output,output.stat().st_size,sha)
if __name__=='__main__':main()
