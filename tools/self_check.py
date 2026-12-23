"""Portable check. It does not open a browser, initialize user data, listen on a port, or send any requests."""
import argparse,hashlib,shutil,os,sys,json
from pathlib import Path
root=Path(__file__).resolve().parents[1]
sys.path[:0]=[str(root),str(root/'.deps')]
def verify(deep=False):
    from backend import app,media,writing
    from backend.config import RUNTIME,WEB
    import cryptography,docx,fastapi,uvicorn,qrcode,httpx,pypdfium2,PIL,jieba
    forms=writing.FORMS
    materials=json.loads((WEB/'materials.json').read_text('utf8'))
    assert len(forms)==len(writing.TASKS)==152 and len({i['id'] for i in materials})==len(materials)==128
    print('创作目录正常，152 项功能，128 条初始素材。',flush=True)
    for name,files in {
        '电脑端与管理页':['web/admin.html','web/index.html','web/admin.js','web/actions.js','web/migration.js','backend/schema.sql'],
        '文字生成与图片理解':['runtime/llama/llama-server.exe','runtime/qwen/text.gguf','runtime/qwen/vision.gguf'],
        '音视频与公开链接':['runtime/media/ffmpeg.exe','runtime/media/ffprobe.exe','runtime/media/node.exe','runtime/media/yt-dlp.exe'],
        '多语种翻译':['runtime/translate/wenan-translate.exe','runtime/translate/madlad.gguf','backend/lexicon/languages.json','backend/lexicon/opencc/STPhrases.txt'],
        '语音识别':['runtime/asr/llama-funasr-sensevoice.exe','runtime/asr/fsmn-vad.gguf','runtime/asr/sensevoice-small-q8.gguf'],
        '中文图片识别':['runtime/ocr/ch_PP-OCRv5_det_mobile.onnx','runtime/ocr/ch_PP-OCRv5_rec_mobile.onnx','runtime/ocr/deps/rapidocr/__init__.py'],
        '离线配音':['runtime/voice/sherpa-onnx-offline-tts.exe','runtime/voice/voices.bin','runtime/voice/model.int8.onnx','runtime/voice/lexicon-zh.txt']}.items():
        for f in files:
            if not (root/f).is_file() or (root/f).stat().st_size<1:raise FileNotFoundError(f)
        print(name+'组件齐全。',flush=True)
    if not media.FONT.is_file():print('缺少微软雅黑。PDF 导出和文字水印需要 C:/Windows/Fonts/msyh.ttc。')
    print(f'所在磁盘剩余 {shutil.disk_usage(root).free/2**30:.1f} GB。')
    if deep:
        print('正在核对运行组件 SHA-256，大文件需要一点时间。',flush=True)
        lines=(root/'docs/运行组件.sha256').read_text('utf8').splitlines()
        if len(lines)<100:raise ValueError('校验清单不完整')
        different=[]
        for line in lines:
            sha,name=line.split('  ',1)
            p=root/name
            if not p.resolve().is_relative_to(root):raise ValueError('校验路径异常')
            if not p.is_file():different.append(name);continue
            with p.open('rb') as src:
                if hashlib.file_digest(src,'sha256').hexdigest()!=sha:different.append(name)
        if different:raise ValueError('请重新解压，缺失或变更的文件有 '+str(len(different))+' 个\n'+'\n'.join(different[:10]))
        print('文件校验一致，共 '+str(len(lines))+' 项。')
    print('检查完毕。双击「启动工作室.cmd」可连接手机。')
if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--full',action='store_true')
    args=parser.parse_args()
    try:verify(args.full)
    except Exception as e:
        print('检查没有通过，请核对是否已解压含模型的完整电脑包。',type(e).__name__,str(e))
        raise SystemExit(1)
