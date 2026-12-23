package studio.youguang.wenan;

/** In-process inference. No sockets or service URL are used by the model. */
final class OnDeviceModel {
    static { System.loadLibrary("wenan_llm"); }
    static native byte[] predict(byte[] weights,byte[] projector,byte[] system,byte[] prompt,
                                 byte[] jpeg,int budget,float temperature,int threads,int context);
    static native void release();
    static native int count();
    static native void abort();
    private OnDeviceModel(){}
}
