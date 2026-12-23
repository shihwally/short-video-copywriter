"""Capture hashes for the portable toolchain without storing machine/user paths."""
from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parent))
from package_release import ROOT,tree,digest
if __name__=='__main__':
    out=ROOT/'docs'/'运行组件.sha256'
    items=list(tree('runtime'))+list(tree('.deps'))+list(tree('android/app/libs'))+list(tree('android/app/src/main/jniLibs'))+list(tree('backend/lexicon'))
    text=''.join(digest(p)+'  '+p.relative_to(ROOT).as_posix()+'\n' for p in items)
    out.write_text(text,'utf8',newline='\n')
    print('Inventory',len(items),'files',sum(p.stat().st_size for p in items),'bytes')
