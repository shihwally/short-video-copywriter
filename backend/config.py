from pathlib import Path
import os

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / 'web'
DATA = Path(os.environ.get('WENAN_DATA', ROOT/'data')).resolve()
RUNTIME = Path(os.environ.get('WENAN_RUNTIME', ROOT/'runtime')).resolve()
MODEL_PORT = int(os.environ.get('WENAN_MODEL_PORT', '18439'))
PORT = int(os.environ.get('WENAN_PORT', '18741'))
TLS_PORT = int(os.environ.get('WENAN_TLS_PORT','18742'))
MODEL_URL = f'http://127.0.0.1:{MODEL_PORT}'
FFMPEG = RUNTIME/'media/ffmpeg.exe'
FFPROBE = RUNTIME/'media/ffprobe.exe'
SENSE = RUNTIME/'asr'
OCR = RUNTIME/'ocr'
VOICE = RUNTIME/'voice'
MEDIA = DATA/'media'
TEMP = DATA/'temp'
MAX_UPLOAD = 1024*1024*1024
MAX_TEXT = 200000
DB = DATA/'wenan.sqlite'
def initialize():
    for d in (DATA, MEDIA, TEMP):
        d.mkdir(exist_ok=True, parents=True)
