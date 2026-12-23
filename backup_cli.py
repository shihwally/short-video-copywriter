"""Interactive private workstation backups. No passphrase in command-line arguments or logs."""
from pathlib import Path
import sys,getpass,os
ROOT=Path(__file__).resolve().parent
sys.path[:0]=[str(ROOT),str(ROOT/'.deps')]
from backend.backup import create,restore
def main():
    print('短视频文案 · 备份与恢复\n')
    print('1   备份账号、文案、设置和输出文件')
    print('2   单独备份 APK 签名密钥')
    print('3   从加密备份恢复到新目录\n')
    mode=input('请选择 1、2 或 3  > ').strip()
    if mode not in ('1','2','3'):print('未执行任何操作。');return
    if mode=='3':
        source=Path(input('请粘贴或拖入 .wenan 备份文件路径  > ').strip().strip('"'))
        if not source.is_file():raise ValueError('找不到备份文件。')
        password=getpass.getpass('请输入备份口令，输入不会显示  > ')
        print('正在解密并检查文件…')
        dest=restore(source,password)
        print('已恢复到新目录',dest)
        if (dest/'wenan.sqlite').is_file():
            print('请先关闭原工作室，再运行恢复目录中的「启动已恢复的工作室.cmd」，手机需重新配对。')
        else:print('请妥善保管恢复出的 .signing 目录。用它更新同一应用，不能和其他工程的签名混用。')
        return
    print('请使用独立口令，至少 10 个字符。忘记口令将无法恢复。')
    password=getpass.getpass('设置备份口令，输入不会显示  > ')
    if password!=getpass.getpass('再次输入  > '):raise ValueError('两次口令不一致。')
    print('正在生成加密备份…')
    print('备份完成',create(password,signing=mode=='2'))
    print('可把备份复制到离线存储设备。请把口令保存在其他安全位置。')
if __name__=='__main__':
    try:main()
    except KeyboardInterrupt:print('\n已取消。')
    except (ValueError,OSError) as exc:print('操作未完成。'+str(exc));sys.exit(1)
    except Exception:print('操作未完成，请检查备份和运行环境。原工作室未被覆盖。');sys.exit(1)
