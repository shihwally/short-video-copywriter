"""Desktop bootstrap. Dependencies stay next to the project."""
from pathlib import Path
import os,sys,atexit,signal
ROOT=Path(__file__).resolve().parent
sys.path.insert(0,str(ROOT/'.deps'))
sys.path.insert(0,str(ROOT))
os.environ['PYTHONUTF8']='1'
os.environ['PYTHONDONTWRITEBYTECODE']='1'
sys.dont_write_bytecode=True
if __name__=='__main__':
    if os.name=='nt':
        import ctypes
        # Child inference processes follow this console's lifetime.
        from ctypes import wintypes
        k=ctypes.WinDLL('kernel32',use_last_error=True)
        k.CreateJobObjectW.restype=wintypes.HANDLE
        k.AssignProcessToJobObject.argtypes=[wintypes.HANDLE,wintypes.HANDLE]
        k.SetInformationJobObject.argtypes=[wintypes.HANDLE,ctypes.c_int,ctypes.c_void_p,wintypes.DWORD]
        job=k.CreateJobObjectW(None,None)
        info=ctypes.create_string_buffer(144)
        ctypes.c_uint.from_buffer(info,16).value=0x2000
        if job and k.SetInformationJobObject(job,9,info,144):
            k.AssignProcessToJobObject(job,wintypes.HANDLE(-1))
    from backend.launcher import main
    main()
