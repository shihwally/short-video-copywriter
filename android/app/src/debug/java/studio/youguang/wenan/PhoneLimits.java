package studio.youguang.wenan;

import java.io.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Boundary checks execute the same generator as the phone job queue. */
final class PhoneLimits {
    private final PhoneModels models;
    private final File dir;
    private final Consumer<String> log;
    private final PhoneWriter writer;
    private final JSONObject samples;
    PhoneLimits(PhoneModels m,File qa,Consumer<String> printer)throws Exception{
        models=m;dir=dir(new File(qa,"limits"));log=printer;
        models.prefs.edit().putBoolean("prefer4",false).commit();
        writer=new PhoneWriter(m,(n,s)->{});samples=new JSONObject(asset(m.app,"examples.json"));
    }
    void run(String keys)throws Exception{
        int bad=0;
        for(String name:new String[]{"short","title1","title10","name1","name30","long"}){
            if(!keys.isEmpty()&&!Arrays.asList(keys.split(",")).contains(name))continue;
            long start=System.currentTimeMillis();
            JSONObject state=obj("case",name,"error","");
            try{
                String key=name.startsWith("title")?"wananchi_title":name.startsWith("name")?"give_name":"sequel_ai";
                JSONObject fields=new JSONObject(samples.getJSONObject(key).toString());
                int goal=0;
                if(key.equals("sequel_ai"))fields.put("续写字数",name.equals("short")?"100":"2500");
                else{
                    goal=Integer.parseInt(name.replaceAll("[^0-9]",""));
                    if(key.equals("wananchi_title"))fields.put("生成数量",""+goal);
                    else fields.put("组数",""+goal).put("字数",goal==1?"2":"3");
                }
                JSONObject request=obj("task","create","key",key,"fields",fields);
                String body=writer.create(request).text;int n=body.length();
                state.put("input",request).put("body",body).put("chars",n);
                if(goal>0){
                    Set<String> unique=new HashSet<>();
                    for(String line:body.split("\\n")){
                        String v=line.replaceFirst("^\\d+\\.\\s*","").trim();
                        if(key.equals("give_name")){require(v.startsWith("林"),"family");v=v.substring(0,goal==1?2:3);}
                        require(!v.isEmpty()&&unique.add(v),"duplicate");
                    }
                    require(unique.size()==goal,"quantity "+unique.size());state.put("count",unique.size());
                }else if(name.equals("long"))require(n>=1800&&n<=3200,"length "+n);
                else require(n>=50&&n<=170,"length "+n);
                state.put("ok",true);
            }catch(Exception e){state.put("ok",false).put("error",e.toString());bad++;}
            state.put("seconds",(System.currentTimeMillis()-start)*.001);
            try(FileOutputStream out=new FileOutputStream(new File(dir,name+".json"))){out.write(utf(state.toString()));}
            log.accept("limits "+name+" "+state.optInt("chars")+" "+state.optString("error"));
        }
        OnDeviceModel.release();
        require(bad==0,"failed "+bad);
    }
}
