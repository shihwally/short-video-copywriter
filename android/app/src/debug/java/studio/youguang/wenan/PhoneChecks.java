package studio.youguang.wenan;

import android.app.*;
import android.os.Bundle;
import android.util.Log;
import org.json.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import android.graphics.*;
import static studio.youguang.wenan.PhoneIO.*;

/** This entry point is present only in the debug variant. Runs real native code on the emulator. */
public final class PhoneChecks extends Instrumentation {
    private Bundle args;
    private File qa;
    @Override public void onCreate(Bundle extras){super.onCreate(extras);args=extras;start();}
    private void log(String msg){
        Log.i("WenanCheck",msg);Bundle b=new Bundle();b.putString("stream","\n"+msg);sendStatus(1,b);
    }
    @Override public void onStart(){
        Bundle b=new Bundle();boolean ok=false;
        try{
            qa=dir(new File(getTargetContext().getFilesDir(),"checks"));
            String mode=args.getString("mode","smoke");
            PhoneModels models=new PhoneModels(getTargetContext());
            if(mode.equals("smoke"))smoke(models);
            else if(mode.equals("catalog"))catalog(models);
            else if(mode.equals("views")||mode.equals("views4")||mode.equals("views2"))new PhoneUiChecks(this,qa,this::log).run(models,mode,args.getString("keys",""));
            else if(mode.equals("av"))av(models);
            else if(mode.equals("documents"))documents(models);
            else if(mode.equals("links"))links(models);
            else if(mode.equals("networkComparison"))new NetworkComparison().run(qa);
            else if(mode.equals("guest"))new PublicPageChecks(this,models,qa).run(args.getString("keys",""));
            else if(mode.equals("platform"))new PhoneSourceChecks(models,qa,this::log).run(args.getString("keys",""));
            else if(mode.matches("(languages|times)[24]"))new PhoneSuite(getTargetContext(),qa,this::log).languages(models,mode.endsWith("4"),args.getString("keys",""),mode.startsWith("times"));
            else if(mode.equals("limits"))new PhoneLimits(models,qa,this::log).run(args.getString("keys",""));
            else if(mode.equals("suite"))new PhoneSuite(getTargetContext(),qa,this::log).run(args.getString("keys",""));
            else if(mode.equals("route"))new PhoneSuite(getTargetContext(),qa,this::log).routes(args.getString("keys",""));
            else if(mode.equals("scale")){
                Bitmap pic=PhoneImages.decode(sample(models,"sample.png"),qa,2800);
                com.google.mlkit.vision.text.TextRecognizer reader=com.google.mlkit.vision.text.TextRecognition.getClient(new com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions.Builder().build());
                for(int w:new int[]{pic.getWidth(),480,600,720,840,960,1100,1250,1400,1600,1750,1900,2030,2150,2250,2400,2600}){
                    Bitmap large=Bitmap.createScaledBitmap(pic,w,w*pic.getHeight()/pic.getWidth(),true);
                    String value=com.google.android.gms.tasks.Tasks.await(reader.process(com.google.mlkit.vision.common.InputImage.fromBitmap(large,0))).getText();
                    log(w+" "+value.replace("\n"," / "));
                    if(large!=pic)large.recycle();
                }
                pic.recycle();reader.close();
            }
            else throw new IllegalArgumentException(mode);
            ok=true;
        }catch(Throwable e){Log.e("WenanCheck","FAIL",e);b.putString("stream",Log.getStackTraceString(e));}
        finish(ok?Activity.RESULT_OK:Activity.RESULT_CANCELED,b);
    }
    private File sample(PhoneModels models,String name){return new File(models.app.getFilesDir(),"samples/"+name);}
    private void links(PhoneModels models)throws Exception{
        PhoneLinks links=new PhoneLinks(models,new PhoneSpeech(models));
        String raw;
        try(InputStream in=new FileInputStream(sample(models,"share.txt"))){raw=new String(bounded(in,16000),StandardCharsets.UTF_8);}
        String url=PhoneLinks.link(raw).toString();
        require(url.startsWith("https://v.douyin.com/"),"share text");
        String[] invalid={"https://127.0.0.1/","https://[::1]/","https://0.0.0.0/","http://10.0.2.2/","http://192.168.0.1/","https://example.org:9090/"};
        for(String u:invalid){
            boolean blocked=false;try{PhoneLinks.checked(u);}catch(Failure e){blocked=true;}
            require(blocked,"internal url");
        }
        String doc="<script>window._ROUTER_DATA = {\"loaderData\":{\"page\":{\"videoInfoRes\":{\"item_list\":[{\"aweme_id\":\"123456\",\"desc\":\"短片\",\"video\":{\"play_addr\":{\"url_list\":[\"https://example.org/clip.mp4\"]}}}]}}}};</script>";
        okhttp3.HttpUrl base=PhoneLinks.checked("https://www.iesdouyin.com/share/video/123456/");
        require(PhoneLinks.parse(base,doc).media.size()==1,"router");
        require(PhoneLinks.parse(base,"<meta property='og:image' content='https://example.org/preview.jpg'>").images.isEmpty(),"no false album");
        boolean blocked=false;
        try{PhoneLinks.parse(base,doc.replace("\"video\":","\"prevent_download\":true,\"video\":"));}catch(Failure e){blocked=true;}
        require(blocked,"download disabled");
        String album="<main><p>家乡</p><img src='/a.jpg'><img src='/b.gif'></main>";
        require(PhoneLinks.parse(PhoneLinks.checked("https://example.org/"),album).images.size()==2,"gallery");
        log("public parser, cover, restrictions, gallery and network scope OK");
        if(args.getString("keys","").equals("offline"))return;
        File folder=dir(new File(qa,"share"));int[] last={-20};
        Result result=links.resolve("link_media",raw,folder,(n,s)->{if(n>=last[0]+10){log(s);last[0]=n;}});
        require(result.files.size()==1,"no file");File f=result.files.get(0);
        PhoneVideo.Info info=PhoneVideo.probe(f);String sha=hash(f,"SHA-256");
        JSONObject summary=obj("title",result.text,"size",f.length(),"sha256",sha,"duration",info.seconds,"audio",info.audio,"video",info.video,"codec",info.codec);
        log(summary.toString());
        try(FileOutputStream out=new FileOutputStream(new File(folder,"verified.json"))){out.write(utf(summary.toString()));}
        require(info.video&&info.seconds>0&&f.length()>0,"unexpected video");
        String expected=args.getString("sha256","");
        if(!expected.isEmpty())require(sha.equalsIgnoreCase(expected),"video checksum");
    }
    private void documents(PhoneModels models)throws Exception{
        int failed=0;Progress p=(n,s)->{};String text="春天来了，河边的柳树发芽了。今天我们一起去公园散步。";
        PhoneWriter writer=new PhoneWriter(models,p);String keys=args.getString("keys","");
        for(String k:new String[]{"sample.txt","sample.docx","sample.pdf","scanned.pdf","sample.doc","sample.rtf","sample.csv","sample.md","sample.srt","export.txt","export.docx","export.pdf","normal","hand","caption"}){
            if(!keys.isEmpty()&&!Arrays.asList(keys.split(",")).contains(k))continue;
            try{
                Result result;
                if(k.contains(".")){
                    File file=sample(models,k);
                    if(k.startsWith("export.")){
                        file=new File(qa,k);
                        try(FileOutputStream out=new FileOutputStream(file)){PhoneDocuments.export(obj("title","导出文稿","content",text+"\n第二段 & 校对"),k.substring(7),out);}
                    }
                    result=PhoneDocuments.document(models.app,file,p);
                }else try(PhoneImages images=new PhoneImages()){
                    result=images.picture(sample(models,"sample.png"),k.equals("caption")?"caption":"ocr",obj("mode",k,"style","清晨的心情，每条三十字内"),qa,writer,p);
                }
                log(k+" "+clip(result.text,160));String stripped=result.text.replaceAll("\\s+","");
                boolean check=k.equals("sample.doc")?stripped.length()>5:k.equals("caption")?result.text.length()>16:
                        stripped.contains("公园散步")||stripped.contains("喜欢的日子");
                if(Arrays.asList("normal","scanned.pdf","hand").contains(k))check=stripped.contains("把喜欢的日子写下来")&&stripped.contains("今天我们一起去公园散步");
                if(k.startsWith("export."))check=stripped.contains(text)&&stripped.contains("第二段&校对");
                require(check,"文本与输入不符。");
            }catch(Throwable e){log(k+" FAIL "+e);Log.e("WenanCheck",k,e);failed++;}
        }
        require(failed==0,"documents failed "+failed);
    }
    private void av(PhoneModels models)throws Exception{
        File clip=new File(models.app.getFilesDir(),"samples/sample.mp4");
        PhoneSpeech engine=new PhoneSpeech(models);Progress p=(n,s)->{};
        String filter=args.getString("keys","");
        String sentence="今天是我最喜欢的日子，春风吹过河堤，和朋友一起去公园散步，看看柳树。";
        int failed=0;
        for(String k:new String[]{"info","audio_extract","md5","watermark","trim","join","video","tts1","tts2","tts3","tts0","slow","fast"}){
            if(!filter.isEmpty()&&!Arrays.asList(filter.split(",")).contains(k))continue;
            File dir=dir(new File(qa,k));long t=System.currentTimeMillis();
            try{
                Result r;
                if(k.equals("info")){
                    PhoneVideo.Info info=PhoneVideo.probe(clip);require(info.audio&&info.video,"streams");
                    r=new Result(info.codec+" "+info.width+" "+info.height+" "+info.seconds);
                }else if(k.startsWith("tts")||k.equals("slow")||k.equals("fast")){
                    int v=k.startsWith("tts")?Integer.parseInt(k.substring(3)):1;
                    r=engine.speak(v==0?"Welcome to the weekend book club. Bring a book to share.":sentence,
                            obj("voice",v,"speed",k.equals("slow")?.8:k.equals("fast")?1.4:1),dir,p);
                }else if(k.equals("video"))r=engine.transcribe(clip,dir,p);
                else r=PhoneVideo.edit(k,Arrays.asList(clip,clip),obj("from",.1,"to",2,"mark","书店的周末"),dir,p);
                JSONObject out=obj("text",r.text,"details",r.details,"elapsed",(System.currentTimeMillis()-t)/1000.);
                try(FileOutputStream stream=new FileOutputStream(new File(dir,"meta.json"))){stream.write(utf(out.toString()));}
                log(k+" "+out);
            }catch(Throwable ex){failed++;Log.e("WenanCheck",k,ex);log(k+" FAIL "+ex);}
        }
        engine.release();require(failed==0,"av failed "+failed);
    }
    private void catalog(PhoneModels models)throws Exception{
        JSONObject examples=new JSONObject(asset(getTargetContext(),"examples.json"));
        PhoneWriter writer=new PhoneWriter(models,(n,s)->{});
        String filter=args.getString("keys","");
        Set<String> only=new HashSet<>(Arrays.asList(filter.split(",")));
        File folder=dir(new File(qa,models.plus()?"catalog4":"catalog"));
        int count=0,failed=0;
        for(Map.Entry<String,JSONObject> row:models.forms.entrySet()){
            String key=row.getKey();if(!filter.isEmpty()&&!only.contains(key))continue;
            JSONObject config=row.getValue();long start=System.currentTimeMillis();
            JSONObject request=obj("task","create","key",key,"fields",examples.getJSONObject(key));
            JSONObject item=obj("input",request,"number",config.getInt("number"),"key",key,
                    "title",config.getString("title"),"fields",examples.getJSONObject(key).length(),"error","");
            try{
                Result result=writer.create(request);item.put("body",result.text).put("chars",result.text.length()).put("model",result.details.optString("model"));
                require(result.text.length()>1&&!result.text.equals(config.getString("title"))&&!result.text.contains("<think>"),"empty");
                if(key.equals("give_name")||key.equals("wananchi_title"))require(result.text.split("\n").length==(key.equals("give_name")?2:3),"count");
                if(key.equals("excel"))require(result.text.toUpperCase(Locale.ROOT).contains("AVERAGE")&&result.text.contains("="),"formula");
            }catch(Exception e){item.put("error",Log.getStackTraceString(e));failed++;}
            item.put("elapsed",(System.currentTimeMillis()-start)*.001);count++;
            try(FileOutputStream out=new FileOutputStream(new File(folder,key+".json"))){out.write(utf(item.toString()));}
            log("form "+item.getInt("number")+" "+key+" "+item.optInt("chars")+" "+item.optDouble("elapsed")+"s "+(item.optString("error").isEmpty()?"OK":"FAIL"));
        }
        OnDeviceModel.release();
        log("catalog finished "+count+" failed "+failed);
        require(failed==0&&count==(filter.isEmpty()?152:only.size()),"部分写作工具需复验。");
    }
    private void smoke(PhoneModels models)throws Exception{
        Progress p=(v,s)->log(v+" "+s);
        String path=models.weights(false,false,p).toString();
        String proj=models.weights(true,false,p).toString();
        for(int i=0;i<2;i++){
            byte[] pic=null;
            if(i==1){
                Bitmap bmp=Bitmap.createBitmap(448,320,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(bmp);
                c.drawColor(Color.WHITE);Paint red=new Paint(Paint.ANTI_ALIAS_FLAG);red.setColor(Color.RED);c.drawCircle(224,160,124,red);
                ByteArrayOutputStream out=new ByteArrayOutputStream();bmp.compress(Bitmap.CompressFormat.JPEG,94,out);bmp.recycle();pic=out.toByteArray();
            }
            long t=System.currentTimeMillis();
            String answer=new String(OnDeviceModel.predict(utf(path),utf(proj),utf("直接用中文回答，不要解释。"),
                    utf(i==0?"把英文 Hello, world 翻译成中文":"图片中间图形的颜色和形状分别是什么？"),pic,96,.02f,4,4096),StandardCharsets.UTF_8);
            log("native test "+i+" "+answer+" tokens "+OnDeviceModel.count()+" took "+(System.currentTimeMillis()-t));
            require(i==0?answer.contains("好"):answer.contains("红")&&answer.contains("圆"),"结果与输入不符。");
        }
        OnDeviceModel.release();
    }
}
