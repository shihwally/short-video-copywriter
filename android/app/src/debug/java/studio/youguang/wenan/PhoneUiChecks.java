package studio.youguang.wenan;

import android.app.*;
import android.content.Intent;
import android.os.SystemClock;
import android.view.*;
import android.webkit.WebView;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.json.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Real Android WebView interaction, no remote debugging and no JS hooks in the shipping app. */
final class PhoneUiChecks {
    final Instrumentation runner;
    final File qa;
    final Consumer<String> log;
    private WebView page;
    PhoneUiChecks(Instrumentation runner,File folder,Consumer<String> print){this.runner=runner;qa=folder;log=print;}
    private WebView find(View view){
        if(view instanceof WebView)return (WebView)view;
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++){
                WebView found=find(group.getChildAt(i));if(found!=null)return found;
            }
        }
        return null;
    }
    private JSONObject js(String expr)throws Exception{
        String code="(()=>{try{return ("+expr+")}catch(e){return {failure:String(e)+' '+String(e.stack).slice(0,320)}}})()";
        ArrayBlockingQueue<String> r=new ArrayBlockingQueue<>(1);
        runner.runOnMainSync(()->page.evaluateJavascript(code,s->r.offer(s==null?"":s)));
        String out=r.poll(65,TimeUnit.SECONDS);
        require(out!=null&&out.startsWith("{"),"missing result "+out);
        JSONObject v=new JSONObject(out);require(!v.has("failure"),v.optString("failure"));return v;
    }
    void save(File path,JSONObject v)throws Exception{
        try(FileOutputStream out=new FileOutputStream(path)){out.write(utf(v.toString()));}
    }
    void run(PhoneModels models,String mode,String keys)throws Exception{
        boolean submit=!mode.equals("views"),plus=mode.equals("views4");
        require(!plus||models.plusAvailable(),"missing 4B");
        require(models.prefs.edit().putString("mode","phone").putBoolean("prefer4",plus).commit(),"settings");
        Intent launch=new Intent(runner.getTargetContext(),MainActivity.class);
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK);
        Activity main=runner.startActivitySync(launch);
        runner.runOnMainSync(()->page=find(main.getWindow().getDecorView()));
        require(page!=null,"missing UI");
        long deadline=SystemClock.elapsedRealtime()+30000;
        while(!js("{ready:typeof forms!=='undefined'&&forms.length===152&&!!document.querySelector('.modeLine')}").getBoolean("ready")){
            require(SystemClock.elapsedRealtime()<deadline,"home timeout");Thread.sleep(300);
        }
        js("(()=>{"+asset(main,"check-views.js")+"\n return {ok:true}})()");
        JSONObject overview=js("qaViews.overview()");log.accept(overview.toString());
        JSONObject samples=new JSONObject(asset(main,"examples.json"));
        File folder=dir(new File(qa,mode));
        Set<String> only=new HashSet<>(Arrays.asList(keys.split(",")));
        int count=0,bad=0,fieldCount=0,optionCount=0;
        for(String key:models.forms.keySet()){
            if(!keys.isEmpty()&&!only.contains(key))continue;
            long start=SystemClock.elapsedRealtime();
            JSONObject row=obj("key",key,"error","");
            String id=JSONObject.quote(key);
            try{
                row=js("qaViews.visit("+id+","+samples.getJSONObject(key)+","+submit+")");
                fieldCount+=row.getInt("fields");optionCount+=row.getInt("options");row.put("error","");
                if(submit){
                    while(true){
                        Thread.sleep(900);
                        JSONObject state=js("qaViews.result("+id+")");
                        if(state.optBoolean("done")){
                            require(!state.has("error"),state.optString("error"));
                            for(Iterator<String> it=state.keys();it.hasNext();){String k=it.next();row.put(k,state.get(k));}
                            String engine=row.optString("model");
                            require(engine.equals(plus?"手机 4B":"手机 2B")||key.equals("translate")&&engine.equals("MADLAD-400"),engine);
                            break;
                        }
                        long elapsed=SystemClock.elapsedRealtime()-start;
                        require(elapsed<1500000&&!((elapsed>9000)&&state.optString("route").equals("form")),"Timeout "+key+" "+state);
                    }
                }
            }catch(Exception e){row.put("error",e.toString());bad++;log.accept("ERROR "+key+" "+e);}
            count++;row.put("elapsed",(SystemClock.elapsedRealtime()-start)*.001);
            save(new File(folder,key+".json"),row);
            if(submit||count%25==0)log.accept(mode+" "+key+" "+count+" "+row.optInt("chars")+" "+row.optDouble("elapsed"));
            if(bad>=3)break;
        }
        overview.put("count",count).put("failed",bad).put("fields",fieldCount).put("options",optionCount);
        save(new File(qa,mode+"-total.json"),overview);log.accept(overview.toString());
        runner.runOnMainSync(main::finish);
        require(bad==0&&count==(keys.isEmpty()?152:only.size()),"UI tests "+overview);
        if(keys.isEmpty())require(fieldCount==256&&optionCount==457,"fields/options "+overview);
    }
}
