package studio.youguang.wenan;

import android.content.Context;
import android.media.MediaDataSource;
import android.webkit.WebResourceResponse;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.function.Consumer;
import static studio.youguang.wenan.PhoneIO.*;

/** Debug-only, black-box operations through StudioClient. Uses no production workstation. */
final class PhoneSuite {
    final StudioClient api;
    final Context context;final File qa,report;final Consumer<String> log;
    final String text="春天来了，河边的柳树发芽了。今天我们一起去公园散步。";
    final String source="车站旁开了一家书店。书店每周六举办读书会。读书会不用买票。参加者可以带一本旧书和别人交换。";
    final List<String> failed=new ArrayList<>();
    final Map<String,String> files=new HashMap<>();
    Set<String> filter;
    PhoneSuite(Context app,File qa,Consumer<String> log)throws Exception{
        context=app;api=StudioClient.shared(app);this.qa=qa;this.log=log;
        report=dir(new File(qa,"suite"));
    }
    File sample(String f){return new File(context.getFilesDir(),"samples/"+f);}
    interface Case {JSONObject run()throws Exception;}
    private void test(String name,Case task)throws Exception{
        if(!filter.isEmpty()&&!filter.contains(name))return;
        long start=System.currentTimeMillis();JSONObject row=obj("case",name);
        try{
            JSONObject data=task.run();
            row.put("result",data).put("ok",true);
        }catch(Throwable e){
            failed.add(name);row.put("ok",false).put("error",android.util.Log.getStackTraceString(e));
            android.util.Log.e("WenanQA",name,e);
        }
        row.put("seconds",(System.currentTimeMillis()-start)/1000.);
        try(FileOutputStream out=new FileOutputStream(new File(report,name+".json"))){out.write(utf(row.toString()));}
        log.accept(name+" "+(row.optBoolean("ok")?"OK":"FAIL")+" "+row.optDouble("seconds"));
    }
    JSONObject post(String op,Object... args)throws Exception{return api.post(op,obj(args));}
    String upload(String file)throws Exception{
        if(files.containsKey(file))return files.get(file);
        File f=sample(file);String key;
        try(InputStream in=new FileInputStream(f)){key=api.upload(f.getName(),f.length(),in,null).getString("id");}
        files.put(file,key);return key;
    }
    JSONObject waitFor(String key)throws Exception{
        long end=System.nanoTime()+1200_000_000_000L;
        while(System.nanoTime()<end){
            JSONObject job=post("job","id",key);
            String state=job.getString("state");
            if(state.equals("done")){
                JSONObject detail=post("detail","id",job.getString("history"));
                require(!detail.getString("content").trim().isEmpty()&&detail.getString("title").equals(job.getString("title")),"empty result");
                JSONArray results=items(detail,"files");
                for(int i=0;i<results.length();i++){
                    JSONObject file=results.getJSONObject(i);String id=file.getString("id");long size=file.getLong("size");
                    require(size>0,"empty file");
                    if(file.optString("mime").matches("(video|audio|image)/.*")){
                        WebResourceResponse response=api.preview(id,"bytes=0-31");
                        require(response.getStatusCode()==206,"preview range");
                        byte[] header;
                        try(InputStream input=response.getData()){header=bounded(input,32);}
                        try(MediaDataSource md=api.source(id,size)){
                            byte[] copy=new byte[32];
                            require(md.readAt(0,copy,0,32)==32&&Arrays.equals(copy,header)&&md.readAt(size-10,copy,0,32)==10,"media seek failed");
                        }
                    }
                    if(size<=32*1024*1024){
                        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                        api.download("media/"+id,bytes);require(bytes.size()==size,"download size");
                        if(file.optString("name").endsWith(".srt"))require(bytes.toString("UTF-8").contains(" --> "),"subtitle timing");
                    }
                }
                return detail;
            }
            require(state.matches("running|queued"),job.optString("note"));Thread.sleep(300);
        }
        throw new Failure("job timeout");
    }
    JSONObject process(String kind,String body,JSONObject options,String...input)throws Exception{
        JSONArray joins=arr();for(String f:input)joins.put(upload(f));
        JSONObject result=waitFor(post("submit","task",kind,"text",body,"options",options,"uploads",joins).getString("id"));
        require(result.getString("kind").equals(kind),"wrong task");
        return result;
    }
    private JSONObject speech(String kind,String source)throws Exception{
        JSONObject item=process(kind,"",obj(),source);
        require(item.getString("content").contains("公园")&&items(item,"files").length()>0,"missing speech");return item;
    }
    void languages(PhoneModels models,boolean plus,String names,boolean times)throws Exception{
        require(PhoneTranslator.keepTimes("09:25 and 17:45","下午五點三刻，上午九时二十五分"),"Chinese time");
        require(PhoneTranslator.keepTimes("09:25","৯: ২৫")&&PhoneTranslator.keepTimes("09:25","九點二五分"),"clock script");
        require(!PhoneTranslator.keepTimes("09:25","晚上九时二十五分")&&!PhoneTranslator.keepTimes("09:25","25/9"),"wrong time");
        require(!plus||models.plusAvailable(),"missing 4B");
        require(models.prefs.edit().putString("mode","phone").putBoolean("prefer4",plus).commit(),"settings");
        String js=asset(context,"pages.js");
        java.util.regex.Matcher match=java.util.regex.Pattern.compile("const langs='([^']+)'").matcher(js);
        require(match.find(),"languages not found");
        String[] all=match.group(1).split(" ");
        require(all.length==56,"language count");
        Set<String> only=names.isEmpty()?new HashSet<>():new HashSet<>(Arrays.asList(names.split(",")));
        File folder=dir(new File(qa,(times?"times":"languages")+(plus?"4":"2")));
        int bad=0,seen=0;
        for(int i=1;i<all.length;i++){
            if(!only.isEmpty()&&!only.contains(String.valueOf(i)))continue;
            String target=all[i];
            boolean en=target.equals("英语");
            String source=en?"简体中文":"英语",input=en?"早上好，桌上有 3 本书。":"Good morning. There are 3 books on the table.";
            if(times){
                boolean cn=Arrays.asList("简体中文","繁体中文","粤语","文言文").contains(target);
                source=cn?"英语":"简体中文";
                input=cn?"The train leaves at 09:25. Please bring your ticket.":"火车在 09:25 出发。请带上车票。";
            }
            long t=System.currentTimeMillis();seen++;
            JSONObject row=obj("source",source,"target",target,"text",input);
            try{
                JSONObject r=process("translate",input,obj("source",source,"target",target));
                String out=r.getString("content");
                JSONObject detail=r.getJSONObject("details");
                row.put("body",out).put("model",detail.optString("model"));
                row.put("note",detail.optString("note"));
                String engine=row.getString("model");
                if(times)require(PhoneTranslator.keepTimes(input,out),"changed time");
                require(!out.equals(input)&&!out.contains("<think>")&&!engine.isEmpty()&&
                    (engine.contains("MADLAD-400")||engine.contains(plus?"手机 4B":"手机 2B")),"output");
            }catch(Exception e){row.put("error",e.toString());bad++;}
            row.put("elapsed",(System.currentTimeMillis()-t)*.001);
            try(FileOutputStream o=new FileOutputStream(new File(folder,String.format(Locale.ROOT,"%02d.json",i)))){o.write(utf(row.toString()));}
            log.accept("translate "+target+" "+i+" "+row.optString("error"));
        }
        require(bad==0&&seen==(only.isEmpty()?55:only.size()),"translation "+seen+" errors "+bad);
    }
    void routes(String phase)throws Exception{
        JSONObject response=obj("phase",phase);long start=System.currentTimeMillis();
        if(phase.equals("connect")){
            require(api.mode().equals("phone"),"default");
            JSONObject info;
            try(InputStream in=new FileInputStream(sample("config.json"))){info=new JSONObject(new String(bounded(in,32768),"UTF-8"));}
            require(info.getString("server").equals("https://127.0.0.1:18872"),"test endpoint only");
            String local=post("profile").getJSONObject("user").getString("id");
            String history=post("save","text","手机模式下的测试记录","title","设备文案").getString("id");
            api.change("desktop");api.connect(info);post("pair","code",info.getString("code"));
            require(!local.equals(post("profile").getJSONObject("user").getString("id")),"profile crossover");
            JSONObject r=process("summary",source,obj("count",1));
            require(!r.optString("content").isEmpty(),"desktop");
            response.put("desktop",r.getString("content"));
            JSONObject clip=process("trim","",obj("from",.1,"to",2),"sample.mp4");
            require(items(clip,"files").length()==1,"desktop video");
            response.put("desktopClip",clip.getString("content"));files.clear();
            api.change("auto");
            require(post("detail","id",history).getString("content").contains("手机模式"),"history");
            JSONObject a=process("md5","",obj(),"sample.mp4");
            require(a.getJSONObject("details").getString("engine").equals("desktop"),"remote job did not run");
            require(items(a,"files").length()==1,"auto files");
            response.put("auto",a.getJSONObject("details").getString("engine")).put("autoFile",items(a,"files").getJSONObject(0).getLong("size"));
            require(api.phone().models.prefs.edit().putString("testHistory",history).putString("testClip",a.getString("id")).commit(),"test references not saved");
        }else if(phase.equals("lost")){
            require(api.mode().equals("auto")&&api.paired(),"retained auto");
            JSONObject r=process("summary",source,obj("count",1));
            require(r.getJSONObject("details").getString("engine").equals("phone"),"offline fallback");
            response.put("fallback",r.getJSONObject("details"));
            api.change("phone");
            JSONObject saved=post("detail","id",api.phone().models.prefs.getString("testClip",""));
            JSONObject file=saved.getJSONArray("files").getJSONObject(0);
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            api.download("media/"+file.getString("id"),data);require(data.size()==file.getLong("size"),"auto returned media lost");
            require(post("detail","id",api.phone().models.prefs.getString("testHistory","")).getString("content").contains("手机模式"),"local history lost");
            response.put("savedFileBytes",data.size());
            JSONObject local=process("summary",source,obj("count",2));
            require(!local.getJSONObject("details").has("fallback"),"unexpected PC attempt");
        }else if(phase.equals("fly")){
            require(api.mode().equals("phone")&&api.paired(),"mode not retained");
            JSONObject r=process("keywords",source,obj("count",4));
            require(r.getJSONObject("details").getString("engine").equals("phone"),"paired phone ran remote");
            response.put("local",r.getString("content"));api.forget();
            require(!api.status().getBoolean("paired")&&api.status().getBoolean("connected"),"forget cleared local session");
        }else throw new IllegalArgumentException(phase);
        response.put("timeMs",System.currentTimeMillis()-start);
        try(FileOutputStream out=new FileOutputStream(new File(qa,"route-"+phase+".json"))){out.write(utf(response.toString()));}
        log.accept(response.toString());
    }
    void run(String names)throws Exception{
        filter=names.isEmpty()?new HashSet<>():new HashSet<>(Arrays.asList(names.split(",")));
        test("default",()->{
            JSONObject s=api.status();require(s.getString("mode").equals("phone")&&s.getBoolean("connected"),"default");
            JSONObject r=post("profile");require(r.getJSONObject("user").getBoolean("unlimited"),"personal");
            return obj("mode",api.mode(),"unlimited",true,"paired",s.optBoolean("paired"));
        });
        test("library",()->{
            JSONObject first=post("library");int total=first.getInt("total");
            require(total>=128,"library count");Set<String> seen=new HashSet<>();
            for(int off=0;off<total;off+=40){
                JSONArray rows=items(post("library","offset",off),"items");
                for(int j=0;j<rows.length();j++){JSONObject m=rows.getJSONObject(j);require(!m.getString("body").isEmpty(),"empty seed");seen.add(m.getString("id"));}
            }
            require(seen.size()==total,"library pagination");
            String title=id();JSONObject entry=obj("category","场景","title",title,"body","晨雾");
            JSONObject added=post("import_materials","items",arr(entry,entry));
            require(added.getInt("added")==1&&added.getInt("skipped")==1,"duplicate material");
            String key=items(post("library","q",title),"items").getJSONObject(0).getString("id");
            post("material","id",key,"category","日常","title",title,"body","早晨的雾");
            require(items(post("library","q",title),"items").getJSONObject(0).getString("body").equals("早晨的雾"),"edit");
            post("remove_material","id",key);
            return obj("seed",total,"read",seen.size(),"import",added);
        });
        test("notes",()->{
            String once=id();JSONObject a=obj("title",once,"body",text),b=obj("title",once+"-2","body",source);
            JSONObject imported=post("import_notes","items",arr(a,b,a));
            require(imported.getInt("added")==2&&imported.getInt("skipped")==1,"notes import");
            JSONObject r=post("save","title",once+"-3","text","我的初稿");String key=r.getString("id");
            post("favorite","id",key);
            JSONObject revised=post("save","id",key,"title",once+"-3","text",text);
            require(revised.optInt("favorite")==1&&revised.getString("content").equals(text),"favorite");
            JSONArray results=items(post("history","group","note","q",once),"items");
            require(results.length()==3&&items(post("history","group","favorite","q",once),"items").length()==1,"filter");
            ByteArrayOutputStream out=new ByteArrayOutputStream();api.download("notes.json",out);
            require(new JSONObject(out.toString("UTF-8")).getJSONArray("items").length()>=3&&out.toString("UTF-8").contains(once),"backup");
            for(int i=0;i<results.length();i++)post("delete","id",results.getJSONObject(i).getString("id"));
            require(items(post("history","q",once),"items").length()==0,"delete");
            return obj("items",3,"added",imported,"backup",out.size());
        });
        test("profile",()->{
            JSONObject old=post("profile").getJSONObject("user");
            JSONObject update=post("edit_profile","nickname","河畔","bio","个人创作","avatar","宁");
            require(update.getJSONObject("user").getString("nickname").equals("河畔"),"edit");
            api.post("edit_profile",old);
            post("ticket","kind","意见建议","body","离线设备测试反馈");
            require(items(post("tickets"),"items").getJSONObject(0).getString("body").equals("离线设备测试反馈"),"ticket");
            require(items(post("orders"),"items").length()==0,"unexpected charge");
            return obj("edited",true,"feedback",true,"orders",0);
        });
        test("keywords",()->{
            JSONObject r=process("keywords",source,obj("count","5"));
            require(r.getString("content").contains("书店"),"keyword");return r;
        });
        test("summary",()->{
            JSONObject r=process("summary",source,obj("count",2));
            require(r.getString("content").split("\n").length==2,"summary count");return r;
        });
        test("compare",()->{
            String a="🎬今天去拍视频",b="🎬明天一起去拍短视频";
            JSONObject r=process("compare",a,obj("second",b));StringBuilder x=new StringBuilder(),y=new StringBuilder();
            JSONArray diff=r.getJSONObject("details").getJSONArray("diff");
            for(int i=0;i<diff.length();i++){JSONArray d=diff.getJSONArray(i);if(d.getInt(0)<=0)x.append(d.getString(1));if(d.getInt(0)>=0)y.append(d.getString(1));}
            require(x.toString().equals(a)&&y.toString().equals(b),"diff mismatch");return r;
        });
        test("censor",()->{
            JSONObject r=process("censor","🌙月亮是全网最低吗",obj("custom",arr("月亮")));
            JSONArray hit=r.getJSONObject("details").getJSONArray("matches");
            require(hit.length()==2&&hit.getJSONObject(0).getInt("start")==1,"word offsets");return r;
        });
        for(String name:new String[]{"sample.doc","sample.docx","sample.txt","sample.csv","sample.rtf","sample.srt","sample.md","sample.pdf","scanned.pdf"})
            test("doc-"+name.replace('.','-'),()->{
                JSONObject r=process("doc","",obj(),name);
                require(r.getString("content").contains(name.equals("sample.doc")?"Word 97":"公园散步"),"document");return r;
            });
        test("video",()->speech("video","sample.mp4"));
        test("audio",()->speech("audio","voice.wav"));
        test("voice",()->speech("voice","voice.mp3"));
        test("dictate",()->{
            byte[] pcm;
            try(InputStream in=new FileInputStream(sample("voice.pcm"))){pcm=bounded(in,320000);}
            JSONObject r=post("dictate","pcm",android.util.Base64.encodeToString(pcm,android.util.Base64.NO_WRAP));
            require(r.getString("text").contains("公园"),"live dictation");return r;
        });
        for(String k:new String[]{"local_media","audio_extract","md5","trim","join","watermark"}){
            test(k,()->{
                String[] clips=k.equals("join")?new String[]{"sample.mp4","silent.mp4"}:new String[]{"sample.mp4"};
                JSONObject r=process(k,"",obj("from",.1,"to",2,"mark","河边的书店"),clips);
                require(items(r,"files").length()==1,"missing file");
                File f=api.phone().store.path(items(r,"files").getJSONObject(0).getString("id"));
                PhoneVideo.Info info=PhoneVideo.probe(f);
                require(info.audio&&(k.equals("audio_extract")||info.video),"streams");
                if(k.equals("md5"))require(!hash(f,"MD5").equals(hash(sample("sample.mp4"),"MD5")),"md5");
                if(k.equals("trim"))require(Math.abs(info.seconds-1.9)<.1,"duration");
                if(k.equals("join"))require(Math.abs(info.seconds-10.5)<.18,"mixed clips");
                r.put("checked",obj("seconds",info.seconds,"codec",info.codec,"audio",info.audio,"video",info.video));return r;
            });
        }
        for(int voice=0;voice<4;voice++){
            final int v=voice;
            test("tts"+v,()->{
                JSONObject r=process("tts",v==0?"A small shop by the river is opening today.":text,obj("voice",v,"speed","1"));
                require(items(r,"files").length()==2,"audio exports");return r;
            });
        }
        for(String mode:new String[]{"normal","hand","caption"}){
            test(mode,()->{
                JSONObject r=process(mode.equals("caption")?"caption":"ocr","",obj("mode",mode,"style","每条不超过 30 字"),"sample.png");
                String content=r.getString("content").replaceAll("\\s+","");
                require(mode.equals("caption")?content.length()>16:content.contains("今天我们一起去公园散步"),"image transcription");return r;
            });
        }
        test("translate",()->{
            JSONObject r=process("translate",text,obj("source","简体中文","target","英语"));
            require(r.getString("content").toLowerCase(Locale.ROOT).contains("park"),"translation");return r;
        });
        for(String k:new String[]{"basic","advanced"})test("rewrite-"+k,()->{
            JSONObject r=process("rewrite",source,obj("mode",k,"style","口语化"));String s=r.getString("content");
            require(!s.equals(source)&&s.contains("书")&&(s.contains("周六")||s.contains("星期六")),"rewrite");return r;
        });
        test("create",()->{
            JSONObject fields=obj("EXCEL公式描述","求 B2 到 B20 中所有大于零数字的平均值");
            JSONObject r=waitFor(post("submit","task","create","key","excel","fields",fields).getString("id"));
            require(r.getString("content").toUpperCase(Locale.ROOT).contains("AVERAGE")&&r.getJSONObject("request").getJSONObject("fields").has("EXCEL公式描述"),"formula");
            return r;
        });
        test("auto-fallback",()->{
            api.change("auto");JSONObject r=process("summary",source,obj("count",1));api.change("phone");
            require(r.getJSONObject("details").getString("engine").equals("phone")&&r.getJSONObject("details").has("fallback"),"fallback");return r;
        });
        test("cancel",()->{
            String key=post("submit","task","create","key","excel","fields",obj("EXCEL公式描述","给出十个条件求和公式")).getString("id");
            Thread.sleep(500);post("cancel","id",key);Thread.sleep(600);
            JSONObject state=post("job","id",key);require(state.getString("state").equals("cancelled"),"cancel");return state;
        });
        test("recovery",()->{
            JSONObject r=process("summary",source,obj("count",2));
            require(!r.optString("content").isEmpty(),"after cancel");return r;
        });
        test("clean",()->{
            JSONObject before=post("stats");
            post("clear_inputs","confirm","清理");JSONObject after=post("stats");
            require(part(after,"inputs").getInt("n")==0&&part(after,"outputs").getLong("bytes")==part(before,"outputs").getLong("bytes"),"cleanup");
            return obj("before",before,"after",after);
        });
        require(failed.isEmpty(),"Failed: "+String.join(",",failed));
    }
}
