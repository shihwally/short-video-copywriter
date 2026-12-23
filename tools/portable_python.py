"""Prepare a local Python 3.12 runtime without copying user config, tokens or unrelated environments."""
from pathlib import Path
import sys,shutil,json,platform
root=Path(__file__).resolve().parents[1]
source=Path(sys.base_prefix)
target=root/'runtime/python'
if sys.version_info[:2]!=(3,12) or sys.platform!='win32':raise SystemExit('Please use Windows Python 3.12 with dependencies installed.')
if source.resolve()==target.resolve():raise SystemExit('Run from an external Python environment.')
def copy(src,dest,skip=()):
    if src.is_file():
        dest.parent.mkdir(parents=True,exist_ok=True)
        shutil.copy2(src,dest)
    else:
        shutil.copytree(src,dest,dirs_exist_ok=True,ignore=shutil.ignore_patterns('__pycache__','*.pyc','test','tests',*skip))
target.mkdir(parents=True,exist_ok=True)
for n in 'python.exe python3.dll python312.dll vcruntime140.dll vcruntime140_1.dll LICENSE.txt DLLs'.split():
    copy(source/n,target/n)
copy(source/'Lib',target/'Lib',('site-packages','idlelib','tkinter','ensurepip','turtledemo','venv'))
site=source/'Lib/site-packages'
names=('cffi','cryptography','docx','lxml','PIL','pycparser','pypdfium2','pypdfium2_cfg','pypdfium2_raw','reportlab')
for entry in site.iterdir():
    if entry.name in names or entry.name.startswith('_cffi_backend.') or (
        entry.name.endswith('.dist-info') and entry.name.split('-')[0] in {*names,'pillow','python_docx'}):
        copy(entry,target/'Lib/site-packages'/entry.name)
print(platform.python_version(),target)
