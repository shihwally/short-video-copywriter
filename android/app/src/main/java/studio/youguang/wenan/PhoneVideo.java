package studio.youguang.wenan;

import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import com.arthenica.ffmpegkit.*;
import org.json.*;
import java.io.*;
import java.util.*;
import static studio.youguang.wenan.PhoneIO.*;

final class PhoneVideo {
    private static final String FORMATS="mov,mp4,m4a,3gp,3g2,mj2,mpegts,mpeg,mpegvideo,flv,avi,matroska,webm,asf,ogg,wav,aiff,amr,mp3,aac,ac3,flac,image2,png_pipe,jpeg_pipe,gif,bmp_pipe,webp_pipe,tiff_pipe";
    private static final String[] SRC={"-protocol_whitelist","file,pipe","-format_whitelist",FORMATS};
    private static volatile Boolean hardware;
    private static volatile long current;
    private static final Object gate=new Object();
    static final class Info {
        int width,height;
        boolean audio,video;
        double seconds,videoSeconds,audioSeconds;
        String codec="";
    }
    static void cancel(){long session=current;if(session>0)FFmpegKit.cancel(session);}
    private static List<String> probeArgs(File f){
        List<String> args=new ArrayList<>(Arrays.asList("-v","error","-print_format","json","-show_entries",
                "format=duration:stream=codec_type,codec_name,width,height,duration:stream_disposition=attached_pic:stream_side_data=rotation"));
        Collections.addAll(args,SRC);args.add(f.getAbsolutePath());
        return args;
    }
    static Info probe(File f)throws Exception{
        // With some AV1 streams the bundled probe fails before it can print any JSON.
        if(Build.VERSION.SDK_INT>=29&&f.getName().toLowerCase(Locale.ROOT).matches(".*\\.(mp4|mov|m4v|mkv|webm)")){
            Info nativeInfo=av1Tracks(f);
            if(nativeInfo!=null)return validate(nativeInfo);
        }
        List<String> args=probeArgs(f);
        FFprobeSession ss=FFprobeKit.executeWithArguments(args.toArray(new String[0]));
        require(ReturnCode.isSuccess(ss.getReturnCode()),"无法读取音视频，请确认文件可播放且下载完整。");
        JSONObject out;
        try{out=probeObject(ss.getOutput());}
        catch(JSONException mixed){
            // A diagnostic printed in the middle of a JSON object ruins the merged session
            // output. Re-read the same local bytes, separating machine output from logs.
            android.util.Log.w("Wenan","Retrying probe with isolated output");
            out=probeFile(f);
        }
        Info r=new Info();
        r.seconds=part(out,"format").optDouble("duration",0);
        JSONArray all=items(out,"streams");
        for(int i=0;i<all.length();i++){
            JSONObject stream=all.getJSONObject(i);String type=stream.optString("codec_type");
            if(type.equals("audio")&&!r.audio){
                r.audio=true;r.audioSeconds=stream.optDouble("duration",0);
            }
            if(type.equals("video")&&!r.video&&part(stream,"disposition").optInt("attached_pic")==0){
                r.videoSeconds=stream.optDouble("duration",0);
                r.video=true;r.width=stream.optInt("width");r.height=stream.optInt("height");r.codec=stream.optString("codec_name");
                JSONArray meta=items(stream,"side_data_list");
                for(int j=0;j<meta.length();j++)if(Math.abs(meta.getJSONObject(j).optInt("rotation"))%180==90){
                    int tmp=r.width;r.width=r.height;r.height=tmp;break;
                }
            }
            if(r.seconds<=0)r.seconds=stream.optDouble("duration",0);
        }
        return validate(r);
    }
    private static Info validate(Info r)throws Failure{
        require((r.audio||r.video)&&r.seconds>0&&Double.isFinite(r.seconds),"未检测到可播放的音视频内容。");
        require(r.seconds<=7200.1,"一次最多处理两小时。");
        require((long)r.width*r.height<=42000000,"分辨率过高，请将视频压缩至 8K 或以下。");
        return r;
    }
    private static Info av1Tracks(File file){
        MediaExtractor reader=new MediaExtractor();
        try(FileInputStream source=new FileInputStream(file)){
            reader.setDataSource(source.getFD());
            Info r=new Info();
            int count=reader.getTrackCount();
            if(count<1||count>128)return null;
            for(int i=0;i<count;i++){
                MediaFormat f=reader.getTrackFormat(i);
                String mime=f.getString(MediaFormat.KEY_MIME);
                if(mime==null)continue;
                if(mime.startsWith("video/")&&!r.video){
                    if(!mime.equals("video/av01"))return null;
                    r.video=true;r.codec="av1";
                    r.width=f.getInteger(MediaFormat.KEY_WIDTH);
                    r.height=f.getInteger(MediaFormat.KEY_HEIGHT);
                    if(r.width<=0||r.height<=0)return null;
                    if(f.containsKey(MediaFormat.KEY_ROTATION)&&Math.abs(f.getInteger(MediaFormat.KEY_ROTATION))%180==90){
                        int w=r.width;r.width=r.height;r.height=w;
                    }
                    r.videoSeconds=f.getLong(MediaFormat.KEY_DURATION)/1000000.0;
                }else if(mime.startsWith("audio/")&&!r.audio){
                    r.audio=true;r.audioSeconds=f.getLong(MediaFormat.KEY_DURATION)/1000000.0;
                }
            }
            r.seconds=Math.max(r.videoSeconds,r.audioSeconds);
            return r.video&&r.videoSeconds>0&&(!r.audio||r.audioSeconds>0)?r:null;
        }catch(RuntimeException|IOException unsupported){return null;}
        finally{reader.release();}
    }
    static JSONObject probeObject(String json)throws JSONException{
        int a=json.indexOf('{'),b=json.lastIndexOf('}');
        if(a<0||b<=a)throw new JSONException("probe output");
        JSONObject out=new JSONObject(json.substring(a,b+1));
        if(out.optJSONArray("streams")==null||out.optJSONObject("format")==null)
            throw new JSONException("probe fields");
        return out;
    }
    static JSONObject probeFile(File media)throws Exception{
        File report=File.createTempFile("media-probe-", ".json",media.getParentFile());
        try{
            List<String> cmd=probeArgs(media);
            cmd.add(0,report.getAbsolutePath());cmd.add(0,"-o");
            FFprobeSession session=FFprobeKit.executeWithArguments(cmd.toArray(new String[0]));
            require(ReturnCode.isSuccess(session.getReturnCode()),"未能核对音视频信息，请检查文件是否完整。");
            try(InputStream in=new FileInputStream(report)){
                return probeObject(new String(bounded(in,2*1024*1024),java.nio.charset.StandardCharsets.UTF_8));
            }catch(JSONException invalid){
                throw new Failure("音视频轨道信息不完整，未保存到相册。");
            }
        }finally{discard(report);}
    }
    static void verifyPicture(File file,Info info)throws Exception{
        if(!"av1".equals(info.codec)){
            List<String> confirm=src(file);
            Collections.addAll(confirm,"-xerror","-map","0:v:0","-frames:v","1","-f","null","-");
            run(confirm);
            return;
        }
        // FFmpegKit audio's native AV1 decoder requires hardware acceleration.
        // Use Android's installed decoder and check the actual pictures, not just container tags.
        String unsupported="手机未能解码这段 AV1 视频，请尝试其他清晰度。";
        if(Build.VERSION.SDK_INT<29)throw new Failure(unsupported);
        try(MediaMetadataRetriever reader=new MediaMetadataRetriever()){
            reader.setDataSource(file.getAbsolutePath());
            String ms=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            require(ms!=null&&Math.abs(Long.parseLong(ms)*.001-info.seconds)<=1.5,
                    "安卓播放器识别的视频时长与原文件不一致。");
            require("yes".equals(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)),unsupported);
            if(info.audio)require("yes".equals(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)),
                    "安卓播放器未识别到音轨，未写入相册。");
            long span=(long)((info.videoSeconds>0?info.videoSeconds:info.seconds)*1000000);
            for(long time:new long[]{0,span/2,Math.max(0,span-300000)}){
                Bitmap frame=reader.getScaledFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST,320,320);
                require(frame!=null,unsupported);
                try{require(frame.getWidth()>0&&frame.getHeight()>0,unsupported);}
                finally{frame.recycle();}
            }
        }catch(RuntimeException e){throw new Failure(unsupported);}
    }
    static List<String> src(File f){
        List<String> a=new ArrayList<>(Arrays.asList(SRC));Collections.addAll(a,"-i",f.getAbsolutePath());return a;
    }
    static void run(List<String> args)throws Exception{
        List<String> cmd=new ArrayList<>(Arrays.asList("-hide_banner","-nostdin","-v","error","-y","-filter_threads","2","-filter_complex_threads","2"));
        cmd.addAll(args);
        synchronized(gate){
            FFmpegSession session=FFmpegSession.create(cmd.toArray(new String[0]));
            current=session.getSessionId();
            try{
                FFmpegKitConfig.ffmpegExecute(session);
                if(ReturnCode.isCancel(session.getReturnCode()))throw new Failure("已取消。");
                require(ReturnCode.isSuccess(session.getReturnCode()),"媒体处理失败，请检查文件格式、时长和可用空间。");
            }finally{current=0;}
        }
    }
    static void convert(File f,String...args)throws Exception{
        List<String> list=src(f);Collections.addAll(list,args);run(list);
    }
    static void mp3(File source,File output)throws Exception{
        convert(source,"-map","0:a:0","-vn","-ac","2","-c:a","libmp3lame","-b:a","192k",output.getPath());
        require(probe(output).audio,"没有导出音轨。");
    }
    private static void encode(List<String> args,File output,int w,int h,boolean forceSoftware)throws Exception{
        boolean tryHardware=!forceSoftware&&!Boolean.FALSE.equals(hardware);
        List<String> cmd=new ArrayList<>(args);
        if(tryHardware)Collections.addAll(cmd,"-c:v","h264_mediacodec","-b:v",String.valueOf(Math.min(32000000,Math.max(1400000,5L*w*h))),"-pix_fmt","yuv420p");
        else Collections.addAll(cmd,"-c:v","mpeg4","-q:v","3","-pix_fmt","yuv420p");
        Collections.addAll(cmd,"-c:a","aac","-b:a","160k","-threads","3","-movflags","+faststart",output.getPath());
        try{run(cmd);if(tryHardware)hardware=true;}
        catch(Failure e){
            if(!tryHardware||e.getMessage().contains("取消"))throw e;
            hardware=false;encode(args,output,w,h,true);
        }
    }
    static String seconds(double s){return String.format(Locale.ROOT,"%.4f",s);}
    private static File stamp(File folder,String text,int w,int h)throws Exception{
        require(!text.isEmpty()&&text.codePointCount(0,text.length())<=36,"请输入 1 至 36 字的水印。");
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);paint.setColor(0xeaffffff);paint.setTextSize(Math.max(12,h/29f));
        if(paint.measureText(text)>w*.9f)paint.setTextSize(paint.getTextSize()*w*.9f/paint.measureText(text));
        paint.setShadowLayer(Math.max(1,h/600f),1,1,0xd0000000);
        int width=(int)Math.ceil(paint.measureText(text))+8,height=(int)Math.ceil(paint.descent()-paint.ascent())+8;
        Bitmap bmp=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        new Canvas(bmp).drawText(text,4,4-paint.ascent(),paint);
        File f=new File(folder,"mark.png");
        try(FileOutputStream out=new FileOutputStream(f)){require(bmp.compress(Bitmap.CompressFormat.PNG,100,out),"无法生成水印。");}
        finally{bmp.recycle();}
        return f;
    }
    private static void join(List<File> paths,File folder,File out,int w,int h,Progress p,boolean software)throws Exception{
        require(paths.size()>=2&&paths.size()<=8,"请按顺序选择 2 至 8 段视频。");
        StringBuilder list=new StringBuilder();double total=0;
        for(int i=0;i<paths.size();i++){
            p.set(12+70*i/paths.size(),"正在处理第 "+(i+1)+" / "+paths.size()+" 段");
            File input=paths.get(i);Info info=probe(input);total+=info.seconds;
            require(info.video&&total<=7200,"请检查每段画面，总时长需在两小时内。");
            List<String> args=src(input);
            if(!info.audio)Collections.addAll(args,"-f","lavfi","-i","anullsrc=r=48000:cl=stereo");
            Collections.addAll(args,"-map","0:v:0","-map",info.audio?"0:a:0":"1:a:0","-t",seconds(info.seconds),
                    "-vf","scale="+w+":"+h+":force_original_aspect_ratio=decrease,pad="+w+":"+h+":(ow-iw)/2:(oh-ih)/2,setsar=1,fps=30",
                    "-ar","48000","-ac","2","-af","apad");
            File segment=new File(folder,"part"+i+".mp4");
            encode(args,segment,w,h,software);
            if(!software&&Boolean.FALSE.equals(hardware)&&i>0){
                join(paths,folder,out,w,h,p,true);return;
            }
            if(Boolean.FALSE.equals(hardware))software=true;
            list.append("file '").append(segment.getName()).append("'\n");
        }
        File manifest=new File(folder,"clips.txt");
        try(FileOutputStream stream=new FileOutputStream(manifest)){stream.write(utf(list.toString()));}
        run(Arrays.asList("-protocol_whitelist","file","-f","concat","-safe","1","-i",manifest.getPath(),
                "-c","copy","-movflags","+faststart",out.getPath()));
        require(Math.abs(probe(out).seconds-total)<Math.max(1,total*.005),"拼接时长异常，已保留原视频。");
    }
    static Result edit(String task,List<File> paths,JSONObject opts,File folder,Progress p)throws Exception{
        File first=paths.get(0);Info info=probe(first);
        p.set(10,"检查输入视频");
        if(task.equals("audio_extract")){
            require(info.audio,"视频中没有音轨。");
            File file=new File(folder,"提取音频.mp3");mp3(first,file);
            return new Result("已从视频提取音频。").add(file);
        }
        require(info.video,"请选择带画面的视频。");
        File out=new File(folder,"处理结果.mp4");
        if(task.equals("md5")){
            String before=hash(first,"MD5");
            convert(first,"-map","0:v:0","-map","0:a?","-c","copy","-metadata","comment=local-copy-"+id(),"-movflags","+faststart",out.getPath());
            String after=hash(out,"MD5");
            require(!before.equals(after)&&Math.abs(probe(out).seconds-info.seconds)<1,"封装结果异常，已保留原视频。");
            return new Result("原文件 MD5\n"+before+"\n\n新文件 MD5\n"+after).add(out);
        }
        int w=info.width/2*2,h=info.height/2*2;
        if(task.equals("join"))join(paths,folder,out,Math.min(w,1920),Math.min(h,1920),p,false);
        else{
            List<String> args=src(first);
            if(task.equals("trim")){
                double a=opts.optString("from").isEmpty()?0:opts.optDouble("from",Double.NaN),
                       b=opts.optString("to").isEmpty()?info.seconds:opts.optDouble("to",Double.NaN);
                require(a>=0&&a<b&&b<=info.seconds+.05,"起止时间必须在视频范围内，结束时间应晚于开始时间。");
                Collections.addAll(args,"-ss",seconds(a),"-t",seconds(b-a),"-vf","scale=trunc(iw/2)*2:trunc(ih/2)*2");
            }else if(task.equals("watermark")){
                File layer=stamp(folder,opts.optString("mark").trim().replaceAll("[\\r\\n]"," "),w,h);
                Collections.addAll(args,"-protocol_whitelist","file","-i",layer.getPath(),"-filter_complex",
                        "[0:v][1:v]overlay=main_w-overlay_w-main_w/30:main_h-overlay_h-main_h/24:format=auto,scale=trunc(iw/2)*2:trunc(ih/2)*2[v]",
                        "-map","[v]","-map","0:a:0?");
            }else throw new Failure("请选择剪辑工具。");
            p.set(28,"正在导出视频");encode(args,out,w,h,false);
        }
        Info check=probe(out);
        require(check.video&&(!info.audio||check.audio),"导出视频缺少画面或声音。");
        return new Result(String.format(Locale.CHINA,"已导出视频，时长 %.1f 秒。",check.seconds),obj("duration",check.seconds,"codec",check.codec)).add(out);
    }
}
