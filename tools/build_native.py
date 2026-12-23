"""Cross-compile the Android LLM/vision JNI module. Staged third-party tools never enter a release."""
from pathlib import Path
import argparse,subprocess,shutil,os,sys,hashlib
ROOT=Path(__file__).resolve().parents[1]
SDK=ROOT/'.qa'/'mobile2'
LLAMA_COMMIT='b4768955c47f8052710dbbe0cbf816f9e7aca93d'
BASE=ROOT/'android/app/src/main'
def main():
    p=argparse.ArgumentParser()
    p.add_argument('--abi',choices=['arm64-v8a','x86_64','both'],default='both')
    p.add_argument('--lib-only',action='store_true')
    p.add_argument('--jobs',type=int,default=5)
    args=p.parse_args()
    ndk=Path(os.getenv('WENAN_NDK',SDK/'android-ndk-r28c'))
    cmake=Path(os.getenv('WENAN_CMAKE',SDK/'cmake/data/bin/cmake.exe'))
    ninja=Path(os.getenv('WENAN_NINJA',SDK/'ninja-1.11.1.4.data/scripts/ninja.exe'))
    llama=Path(os.getenv('WENAN_LLAMA_SOURCE',SDK/('llama.cpp-'+LLAMA_COMMIT)))
    if not all(p.exists() for p in (ndk/'source.properties',cmake,ninja,llama/'include/llama.h')):
        raise SystemExit('Missing build input; see docs/build.md')
    for arch in (['arm64-v8a','x86_64'] if args.abi=='both' else [args.abi]):
        out=SDK/('c-'+arch)
        subprocess.run([str(cmake),'-S',str(BASE/'cpp'),'-B',str(out),'-G','Ninja',
            f'-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}',f'-DCMAKE_TOOLCHAIN_FILE={ndk.as_posix()}/build/cmake/android.toolchain.cmake',
            '-DANDROID_ABI='+arch,'-DANDROID_PLATFORM=android-26','-DANDROID_STL=c++_static',
            '-DCMAKE_BUILD_TYPE=Release',f'-DLLAMA_SRC={llama.as_posix()}','-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON',
            '-DWENAN_DOT=OFF'],check=True)
        subprocess.run([str(cmake),'--build',str(out),'--target','mtmd' if args.lib_only else 'wenan_llm',
                        '--parallel',str(args.jobs)],check=True)
        if not args.lib_only:
            so=out/'libwenan_llm.so'
            target=BASE/'jniLibs'/arch/so.name
            target.parent.mkdir(parents=True,exist_ok=True)
            shutil.copyfile(so,target)
            print('Copied',arch,target.stat().st_size,hashlib.sha256(target.read_bytes()).hexdigest())
if __name__=='__main__':main()
