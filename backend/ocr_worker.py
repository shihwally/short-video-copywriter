"""Isolate ONNX/OpenCV native dependencies from the persistent API process."""
import sys, os, json
from pathlib import Path
root=Path(sys.argv[1])
sys.path.insert(0,str(root/'deps'))
os.environ['OMP_NUM_THREADS']='4'
from rapidocr import RapidOCR, OCRVersion, ModelType, LangRec
engine=RapidOCR(params={
        'Det.ocr_version': OCRVersion.PPOCRV5, 'Det.model_type': ModelType.MOBILE,
        'Det.limit_side_len': 1600, 'Det.limit_type': 'max', 'Det.model_path': str(root/'ch_PP-OCRv5_det_mobile.onnx'),
        'Rec.ocr_version': OCRVersion.PPOCRV5, 'Rec.model_type': ModelType.MOBILE, 'Rec.lang_type': LangRec.CH,
        'Rec.model_path': str(root/'ch_PP-OCRv5_rec_mobile.onnx'), 'Global.use_cls': False,
    })
r=engine(str(sys.argv[2]))
print('!!RESULT!!'+json.dumps(list(r.txts) if r.txts else [],ensure_ascii=True))
