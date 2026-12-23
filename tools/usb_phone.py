"""User-operated USB connection to the phone-only loopback API. No firewall changes."""
from __future__ import annotations

import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import secrets
import ssl
import subprocess
import sys
import time
import webbrowser

ROOT = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(ROOT), str(ROOT / '.deps')]
from backend import launcher

# Prefer the latest build, with the previous signed releases as local fallbacks.
VERSIONS = ('2.1.2', '2.1.1', '2.1.0', '2.0.0')
def apk_name(version):
    prefix = 'WenanStudio' if version == '2.1.2' else '短视频文案-手机离线版'
    return f'{prefix}-{version}.apk'


VERSION = next((v for v in VERSIONS if (ROOT / 'dist' / apk_name(v)).is_file()), VERSIONS[0])
APK = ROOT / 'dist' / apk_name(VERSION)
PACKAGE = 'studio.youguang.wenan'


class ConnectionIssue(Exception):
    pass


def local_adb():
    places = [Path(r'C:\Program Files (x86)\Android\android-sdk\platform-tools\adb.exe'),
              Path.home() / 'AppData/Local/Android/Sdk/platform-tools/adb.exe']
    for var in ('ANDROID_HOME', 'ANDROID_SDK_ROOT'):
        home = os.environ.get(var)
        if home and Path(home).is_absolute():
            places.append(Path(home) / 'platform-tools/adb.exe')
    for p in places:
        if p.is_file():
            return p
    raise ConnectionIssue('未找到 Android SDK Platform-Tools。请在装有该工具的电脑上使用，或改用可信专用网络。')


def execute(exe, *args):
    env = {k: v for k, v in os.environ.items() if k.upper() not in {
        'ANDROID_SERIAL', 'ADB_SERVER_SOCKET', 'ANDROID_ADB_SERVER_ADDRESS', 'ANDROID_ADB_SERVER_PORT',
        'ADB_TRACE', 'ADB_VENDOR_KEYS'}}
    try:
        r = subprocess.run([str(exe), *args], cwd=exe.parent, env=env,
            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            text=True, encoding='utf-8', errors='replace',
            timeout=2700 if any(word in args for word in ('push','install','sha256sum')) else 20,
            creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
    except (OSError, subprocess.TimeoutExpired):
        raise ConnectionIssue('安卓连接工具未正常响应。请检查数据线及手机上的授权提示。') from None
    if r.returncode:
        error = (r.stdout + '\n' + r.stderr).lower()
        for phrase, note in [
            ('unauthorized', '请解锁手机，核对并允许这台电脑的 USB 调试请求。'),
            ('offline', '手机没有响应，请重新插入数据线并解锁。'),
            ('more than one', '请只保留一部通过 USB 连接的安卓手机。'),
            ('install_failed_update_incompatible', '手机上的同包名应用签名不同，未覆盖。请先确认原安装包和备份。'),
            ('install_failed_version_downgrade', '手机上的版本较新。请改选 1 仅连接。'),
            ('install_failed_user_restricted', '手机未批准 USB 安装。可手动安装本目录 dist 中的手机离线版 APK，再选 1。'),
            ('install_failed_older_sdk', '此应用需要 Android 8.0 或更高版本。'),
            ('install_failed_insufficient_storage', '手机空间不足，请留出至少 12 GB 空间再试。'),
            ('no space left on device', '手机空间不足，请留出至少 12 GB 空间再试。'),
            ('no devices', '未检测到已连接的手机，请检查数据线和 USB 调试授权。'),
            ('no usb', '未检测到 USB 手机，请检查数据线和 USB 调试授权。'),
        ]:
            if phrase in error:
                raise ConnectionIssue(note)
        raise ConnectionIssue('安卓操作未完成，请检查手机提示。没有自动卸载旧版或清除数据。')
    return r.stdout.strip()


def usb_target(exe):
    # -d only selects a single USB transport. Pin subsequent calls to this transport ID.
    if execute(exe, '-d', 'get-state') != 'device':
        raise ConnectionIssue('请解锁手机并确认 USB 调试授权。')
    serial = execute(exe, '-d', 'get-serialno')
    if not re.fullmatch(r'[\w.-]{1,200}', serial) or serial.startswith('emulator-') or serial == 'unknown':
        raise ConnectionIssue('无法确认唯一的 USB 手机，请检查连接。')
    matches = []
    for row in execute(exe, 'devices', '-l').splitlines():
        fields = row.split()
        if fields[:2] == [serial, 'device']:
            matches += [f[13:] for f in fields if re.fullmatch(r'transport_id:\d+', f)]
    if len(matches) != 1:
        raise ConnectionIssue('未能确认手机连接，请检查是否只连接了一台手机。')
    target = ['-t', matches[0]]
    if execute(exe, *target, 'get-serialno') != serial:
        raise ConnectionIssue('手机连接已变化，操作中止。')
    return lambda *args: execute(exe, *target, *args)


def verified_payload(path=APK):
    name = re.fullmatch(r'(?:WenanStudio|短视频文案-手机离线版)-(' + '|'.join(map(re.escape, VERSIONS)) + r')\.apk', path.name)
    if name and apk_name(name.group(1)) != path.name:
        name = None
    report = f'android-verification-{name[1]}.txt' if name else 'android-verification.txt'
    lines = path.with_name(report).read_text('utf8').splitlines()
    with path.open('rb') as source:
        digest = hashlib.file_digest(source, 'sha256').hexdigest()
    if (lines[:2] != [path.name, 'SHA-256 ' + digest] or
            ("package: name='" + PACKAGE + "'") not in '\n'.join(lines)):
        raise ConnectionIssue('安装包与发布记录不一致，已停止。请重新解压完整电脑包。')
    return str(path),digest


def verified_apk(path=APK):
    return verified_payload(path)[0]


def install(phone):
    print('正在校验电脑上的安装包。')
    path,digest=verified_payload()
    # Explicit ASCII staging avoids ADB interpreting a localized filename as a directory.
    target='/data/local/tmp/wenan-'+secrets.token_hex(12)+'.apk'
    try:
        print('正在传输完整安装包，请保持手机连接。')
        phone('push','-Z',path,target)
        print('正在核对手机上的文件。')
        received=phone('shell','sha256sum',target).split()
        if not received or received[0]!=digest:
            raise ConnectionIssue('手机收到的安装包未通过校验，已停止安装。')
        print('传输校验通过。请在手机上留意安装确认提示。')
        answer=phone('shell','pm','install','-r',target)
    finally:
        try:phone('shell','unlink',target)
        except ConnectionIssue:print('无法确认传输临时文件已清理。手机原有应用与资料未被删除。')
    if 'Success' not in answer.splitlines() or 'package:' not in phone('shell', 'pm', 'path', PACKAGE):
        raise ConnectionIssue('未确认安装成功。请检查手机，或将 dist 目录中的手机离线版 APK 传到手机手动安装。')
    print('已安装「短视频文案」。')


def reverse_target(phone, endpoint):
    peers = []
    for row in phone('reverse', '--list').splitlines():
        fields = row.split()
        if len(fields) >= 2 and fields[-2] == endpoint:
            peers.append(fields[-1])
    if len(peers) > 1 or (peers and peers[0] != endpoint):
        raise ConnectionIssue('这一手机端口正在用于其他连接，已保留原配置。')
    return bool(peers)


def map_usb(phone, port, connect):
    endpoint = 'tcp:' + str(port)
    active = reverse_target(phone, endpoint)
    if active == connect:
        return False
    if connect:
        phone('reverse', '--no-rebind', endpoint, endpoint)
    else:
        phone('reverse', '--remove', endpoint)
    if reverse_target(phone, endpoint) != connect:
        raise ConnectionIssue('没有确认 USB 配置生效，请重试。')
    return True


def verify_phone_api():
    if not launcher.current_service():
        raise ConnectionIssue('请先打开本工作室。请勿同时启动其他目录的副本。')
    context = ssl.create_default_context(cafile=str(launcher.CERT))
    conn = http.client.HTTPSConnection('127.0.0.1', launcher.TLS_PORT, context=context, timeout=5)
    try:
        conn.connect()
        leaf = hashlib.sha256(conn.sock.getpeercert(binary_form=True)).hexdigest()
        if leaf != launcher.fingerprint():
            raise ConnectionIssue('本机手机接口证书与工作室不一致，已停止。')
        conn.request('GET', '/api/health')
        resp = conn.getresponse()
        if resp.status != 200 or json.loads(resp.read(4096)).get('forms') != 152:
            raise ConnectionIssue('手机接口未就绪，请先检查工作室。')
    finally:
        conn.close()


def get_ready():
    if not launcher.current_service():
        print('正在启用仅本机和 USB 可用的工作室，请保留新窗口。')
        child = subprocess.Popen([sys.executable, '-I', '-X', 'utf8', '-B', '-u', 'start.py', '--no-browser'],
                cwd=ROOT, creationflags=getattr(subprocess, 'CREATE_NEW_CONSOLE', 0))
        for _ in range(100):
            if launcher.current_service():
                break
            if child.poll() is not None:
                raise ConnectionIssue('没有启动成功，请检查工作室端口和运行环境。')
            time.sleep(.2)
    verify_phone_api()


def offline_install():
    print(f'短视频文案   |   仅安装手机离线版 {VERSION}')
    print('用数据线连接一台已授权的安卓手机。安装包约 3.78 GB，建议留出至少 12 GB 可用空间。')
    print('电脑会先传完整包再安装。这可能需要几分钟，期间请保持连接，留意手机的安装提示。')
    print('安装会保留同签名旧版数据。不会卸载应用、启动电脑后台或设置端口。')
    if input('输入 1 并回车开始安装，其他键退出　').strip() != '1':
        return
    phone = usb_target(local_adb())
    install(phone)
    version = phone('shell', 'dumpsys', 'package', PACKAGE)
    if not re.search(r'(?m)^\s*versionName=' + re.escape(VERSION) + r'\s*$', version):
        raise ConnectionIssue(f'未读到 {VERSION} 版本号，请在手机的应用信息中查看版本。')
    print(f'已核对版本号 {VERSION}。现在可以拔线，关闭 USB 调试，点手机桌面上的「短视频文案」。')
    print('桌面安装后第一次启动默认进入手机离线模式。已用过 2.0 的手机会保留上次选的运行模式。')


def main():
    print('短视频文案   |   USB 连接手机\n')
    print('请使用数据线只连接自己的安卓手机。仅在信任的电脑上允许 USB 调试。')
    print('本工具不改网络或防火墙，使用期间请保留数据线。')
    print('\n  1   仅连接已安装的手机\n  2   安装或更新手机离线版 APK 并连接\n  3   断开本工作室的 USB 连接\n  0   退出\n')
    choice = input('请输入选项并回车　').strip()
    if choice not in ('1', '2', '3'):
        return
    phone = usb_target(local_adb())
    port = launcher.TLS_PORT
    if choice == '3':
        print('已断开工作室 USB 连接。' if map_usb(phone, port, False) else '手机没有这条 USB 连接。')
        print('可拔掉数据线，按需关闭 USB 调试。电脑后台仍可独立运行。')
        return
    if choice == '2':
        answer = input('将在当前 USB 手机安装或更新「短视频文案」。输入 2 确认，其他键退出　')
        if answer.strip() != '2':
            return
        install(phone)
    get_ready()
    map_usb(phone, port, True)
    print('USB 通道已就绪。请勿拔线，手机 App 仍需首次配对。')
    print(f'电脑选择 https://127.0.0.1:{port} · USB 和「我自己」，点「生成配对码」。')
    print('手机首页点「切换 → 连接工作室」，扫码后点「连接并配对」。同一连接已有有效登录时可直接使用。')
    if launcher.current_service():
        token = launcher.ADMIN.read_text('ascii').strip()
        if not webbrowser.open(f'http://127.0.0.1:{launcher.PORT}/admin.html?usb=1#{token}'):
            print('请双击「启动工作室.cmd」重新打开管理页，选择 USB 地址。')


if __name__ == '__main__':
    try:
        if sys.argv[1:] == ['--offline-install']:
            offline_install()
        elif len(sys.argv) == 1:
            main()
        else:
            raise ConnectionIssue('请双击安装或连接脚本启动。')
    except ConnectionIssue as exc:
        print('\n' + str(exc))
        raise SystemExit(1)
    except (OSError, ValueError, http.client.HTTPException, EOFError):
        print('操作未完成，请检查完整包中的 APK、运行环境和 USB 连接。')
        raise SystemExit(1)
