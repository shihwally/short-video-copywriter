package studio.youguang.wenan;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Consumer;

/** Foreground opt-in dictation. Keep the complete WAV locally even if a preview fails. */
final class LiveRecording {
    private static final int RATE=16000;
    private final File file;
    private final AudioRecord mic;
    private final Consumer<String> sink;
    private final Thread reader;
    private volatile boolean active;
    private volatile IOException failure;
    private final ByteArrayOutputStream pending=new ByteArrayOutputStream(RATE*14);
    private int quiet;
    LiveRecording(Activity activity,Consumer<String> consumer) throws Exception {
        if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            throw new StudioClient.Problem("请先允许使用麦克风。");
        sink=consumer;
        int minimum=AudioRecord.getMinBufferSize(RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
        if(minimum<=0)throw unsupported();
        file=File.createTempFile("recording",".wav",activity.getCacheDir());
        mic=new AudioRecord(MediaRecorder.AudioSource.MIC,RATE,AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,Math.max(minimum*2,RATE));
        reader=new Thread(this::readLoop,"WenanDictation");
        try{
            if(mic.getState()!=AudioRecord.STATE_INITIALIZED)throw unsupported();
            mic.startRecording();
            if(mic.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw unsupported();
            active=true;
            reader.start();
        }catch(Exception e){mic.release();file.delete();throw unsupported();}
    }
    private static StudioClient.Problem unsupported(){
        return new StudioClient.Problem("设备无法开启分段听写，请关闭该选项再录音。");
    }
    private void emit(){
        if(pending.size()>=3200)
            sink.accept(Base64.encodeToString(pending.toByteArray(),Base64.NO_WRAP));
        pending.reset();quiet=0;
    }
    private void readLoop(){
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        long length=0;
        byte[] buffer=new byte[640]; // 20 ms at 16 kHz
        try(RandomAccessFile out=new RandomAccessFile(file,"rw")){
            out.seek(44);
            while(active && length<7200L*RATE*2){
                int n=mic.read(buffer,0,buffer.length);
                if(n<=0){if(!active)break;throw new IOException("音频输入中断");}
                out.write(buffer,0,n);
                length+=n;
                pending.write(buffer,0,n);
                int peak=0;
                for(int k=0;k+1<n;k+=2)peak=Math.max(peak,Math.abs((buffer[k+1]<<8)|(buffer[k]&255)));
                quiet=peak<450?quiet+n:0;
                // Prefer a natural pause. Do not start a request for each word.
                if((pending.size()>=RATE*7&&quiet>=RATE*0.75)||pending.size()>=RATE*14)emit();
            }
            ByteBuffer header=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            header.putInt(0x46464952).putInt((int)length+36).putInt(0x45564157);
            header.putInt(0x20746d66).putInt(16).putShort((short)1).putShort((short)1);
            header.putInt(RATE).putInt(RATE*2).putShort((short)2).putShort((short)16);
            header.putInt(0x61746164).putInt((int)length);
            out.seek(0);out.write(header.array());
        }catch(Exception e){failure=new IOException(e);}
        finally{active=false;}
    }
    File finish(boolean keep) throws Exception {
        active=false;
        try{mic.stop();}catch(IllegalStateException ignored){}
        try{reader.join(1800);}finally{mic.release();}
        if(!keep||reader.isAlive()||failure!=null||file.length()<3244){
            file.delete();
            if(keep)throw new StudioClient.Problem("录音太短或已中断，请重新录制。");
            return null;
        }
        emit();
        return file;
    }
}
