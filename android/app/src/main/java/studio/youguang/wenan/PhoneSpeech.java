package studio.youguang.wenan;

import com.k2fsa.sherpa.onnx.*;
import org.json.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Actual offline recognition, live dictation, subtitle timing and four local voices. */
final class PhoneSpeech {
    private final PhoneModels models;
    private OfflineRecognizer recognizer;
    private OfflineTts synth;
    private float synthSpeed;
    PhoneSpeech(PhoneModels db){models=db;}
    private static String child(File dir,String key){return new File(dir,key).getAbsolutePath();}
    private synchronized OfflineRecognizer asrEngine(Progress p)throws Exception{
        if(recognizer!=null)return recognizer;
        File path=models.ensure("asr",p);OfflineSenseVoiceModelConfig sense=new OfflineSenseVoiceModelConfig();
        sense.setModel(child(path,"model.int8.onnx"));sense.setLanguage("auto");sense.setUseInverseTextNormalization(true);
        FeatureConfig features=new FeatureConfig();features.setSampleRate(16000);features.setFeatureDim(80);
        OfflineModelConfig model=new OfflineModelConfig();model.setSenseVoice(sense);model.setProvider("cpu");
        model.setTokens(child(path,"tokens.txt"));model.setNumThreads(3);model.setDebug(false);
        OfflineRecognizerConfig config=new OfflineRecognizerConfig();
        config.setFeatConfig(features);config.setModelConfig(model);
        recognizer=new OfflineRecognizer(null,config);return recognizer;
    }
    private synchronized OfflineTts ttsEngine(float speed,Progress p)throws Exception{
        if(synth!=null&&synthSpeed==speed)return synth;
        if(synth!=null){synth.release();synth=null;}
        File folder=models.ensure("voice",p);OfflineTtsKokoroModelConfig kokoro=new OfflineTtsKokoroModelConfig();
        kokoro.setModel(child(folder,"model.int8.onnx"));kokoro.setTokens(child(folder,"tokens.txt"));
        kokoro.setVoices(child(folder,"voices.bin"));kokoro.setDataDir(child(folder,"espeak-ng-data"));
        kokoro.setLexicon(child(folder,"lexicon-us-en.txt")+","+child(folder,"lexicon-zh.txt"));
        kokoro.setLengthScale(1f/speed);
        OfflineTtsModelConfig model=new OfflineTtsModelConfig();model.setKokoro(kokoro);model.setProvider("cpu");
        model.setNumThreads(3);model.setDebug(false);OfflineTtsConfig cfg=new OfflineTtsConfig();
        cfg.setModel(model);
        cfg.setRuleFsts(child(folder,"phone-zh.fst")+","+child(folder,"date-zh.fst")+","+child(folder,"number-zh.fst"));
        synth=new OfflineTts(null,cfg);synthSpeed=speed;
        return synth;
    }
    synchronized void release(){
        if(recognizer!=null){recognizer.release();recognizer=null;}
        if(synth!=null){synth.release();synth=null;}
    }
    private synchronized OfflineRecognizerResult recognize(float[] samples,Progress p)throws Exception{
        if(samples.length<1600)return null;
        double power=0;for(float f:samples)power+=f*f;
        if(power/samples.length<1.0e-7)return null;
        OfflineRecognizer engine=asrEngine(p);OfflineStream stream=engine.createStream();
        try{
            stream.acceptWaveform(samples,16000);engine.decode(stream);
            return engine.getResult(stream);
        }finally{stream.release();}
    }
    private static float[] pcm(byte[] bytes,int size){
        ShortBuffer buffer=ByteBuffer.wrap(bytes,0,size).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        float[] samples=new float[size/2];
        for(int i=0;i<samples.length;i++)samples[i]=buffer.get()/32768f;
        return samples;
    }
    JSONObject dictate(String base64)throws Exception{
        require(base64.length()>=4&&base64.length()<=440000,"听写片段长度不正确。");
        byte[] raw=android.util.Base64.decode(base64,android.util.Base64.DEFAULT);
        require(raw.length>=2&&raw.length<=320000&&raw.length%2==0,"听写片段格式不正确。");
        return obj("text",PhoneCaptions.plain(recognize(pcm(raw,raw.length),(n,s)->{})));
    }
    static String stamp(long ms){
        return String.format(Locale.ROOT,"%02d:%02d:%02d,%03d",ms/3600000,ms/60000%60,ms/1000%60,ms%1000);
    }
    private static int cutoff(float[] samples,boolean last){
        if(last)return samples.length;
        int best=samples.length;double lowest=Double.MAX_VALUE;
        for(int i=8*16000;i+2880<samples.length;i+=480){
            double sum=0;for(int j=0;j<2880;j++){float v=samples[i+j];sum+=v*v;}
            double score=(sum+.001)*(2.0-i/(double)samples.length);
            if(score<lowest){lowest=score;best=i+1440;}
        }
        return best;
    }
    Result transcribe(File input,File folder,Progress p)throws Exception{return transcribe(input,folder,p,"");}
    Result transcribe(File input,File folder,Progress p,String hints)throws Exception{
        PhoneCaptions subtitles=new PhoneCaptions(models,hints);
        PhoneVideo.Info info=PhoneVideo.probe(input);
        require(info.audio,"文件中没有声音，请选择带音轨的音视频。");
        p.set(8,"提取音轨，准备离线识别");
        File pcm=new File(folder,"audio.pcm"),srt=new File(folder,"转写字幕.srt");
        require(folder.getUsableSpace()>(long)(info.seconds*32000)+67108864,"音频解码空间不足。");
        PhoneVideo.convert(input,"-map","0:a:0","-ac","1","-ar","16000","-f","s16le",pcm.getPath());
        List<String> lines=new ArrayList<>();long total=pcm.length()/2;
        require(total>0&&total<=7201L*16000,"音频时长超出两小时或没有内容。");
        try(RandomAccessFile in=new RandomAccessFile(pcm,"r");BufferedOutputStream out=new BufferedOutputStream(new FileOutputStream(srt))){
            out.write(utf("\ufeff"));byte[] buf=new byte[15*32000];
            for(long pos=0;pos<total;){
                p.set(18+(int)(pos*74/total),"手机转写中  "+stamp(pos/16).substring(0,8)+" / "+stamp(total/16).substring(0,8));
                in.seek(pos*2);int n=(int)Math.min(buf.length,2*(total-pos));in.readFully(buf,0,n);
                float[] sample=pcm(buf,n);int at=cutoff(sample,pos+sample.length==total);
                int lo=0,hi=at;
                while(lo<at&&Math.abs(sample[lo])<.006)lo++;
                while(hi>lo&&Math.abs(sample[hi-1])<.006)hi--;
                if(hi-lo>=800){
                    lo=Math.max(0,lo-2400);hi=Math.min(at,hi+3200);
                    float[] segment=Arrays.copyOfRange(sample,lo,hi);
                    String text=subtitles.write(recognize(segment,p),segment,(pos+lo)/16,(pos+hi)/16,out);
                    if(!text.isEmpty())lines.add(text);
                }
                pos+=at;
            }
        }finally{discard(pcm);}
        require(!lines.isEmpty(),"未检测到可辨认的语音，请检查录音和语言。");
        return new Result(String.join("\n",lines),obj("duration",total/16000d,"segments",subtitles.count,
                "timedBreaks",subtitles.aligned,"note",subtitles.note())).add(srt);
    }
    private static void wavHeader(RandomAccessFile out,int rate,int bytes)throws Exception{
        ByteBuffer header=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put(utf("RIFF")).putInt(36+bytes).put(utf("WAVEfmt ")).putInt(16).putShort((short)1).putShort((short)1);
        header.putInt(rate).putInt(rate*2).putShort((short)2).putShort((short)16).put(utf("data")).putInt(bytes);
        out.seek(0);out.write(header.array());
    }
    Result speak(String text,JSONObject opt,File folder,Progress p)throws Exception{
        text=input(text,12000);int voice=opt.optInt("voice",1);float speed=(float)opt.optDouble("speed",1);
        require(voice>=0&&voice<4&&speed>=.6f&&speed<=1.7f,"请检查音色和语速。");
        File wav=new File(folder,"配音.wav"),mp3=new File(folder,"配音.mp3");
        List<String> pieces=split(text,180);
        int rate=0;
        try(RandomAccessFile out=new RandomAccessFile(wav,"rw")){
            out.setLength(0);out.seek(44);
            for(int i=0;i<pieces.size();i++){
                p.set(12+i*75/pieces.size(),"正在配音，第 "+(i+1)+" / "+pieces.size()+" 段");
                GeneratedAudio data;
                synchronized(this){data=ttsEngine(speed,p).generate(" "+pieces.get(i).trim(),voice,1f);}
                float[] raw=data.getSamples();
                require(raw.length>100&&data.getSampleRate()>0&&(rate==0||rate==data.getSampleRate()),"配音没有产生可用的声音。");
                rate=data.getSampleRate();int peak=0;ByteBuffer block=ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN);
                for(float y:raw){
                    int sample=Math.round(Math.max(-1,Math.min(1,y))*32767);peak=Math.max(Math.abs(sample),peak);
                    block.putShort((short)sample);
                    if(!block.hasRemaining()){out.write(block.array());block.clear();}
                }
                if(block.position()>0)out.write(block.array(),0,block.position());
                require(peak>60,"配音内容没有可听声音，请检查输入。");
                if(i+1<pieces.size())out.write(new byte[rate/5]);
            }
            wavHeader(out,rate,(int)(out.length()-44));
        }
        p.set(90,"输出 MP3 和 WAV");
        PhoneVideo.mp3(wav,mp3);
        return new Result(text,obj("voice",voice,"speed",speed,"duration",(wav.length()-44)/(rate*2d))).add(mp3).add(wav);
    }
}
