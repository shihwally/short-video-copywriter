package studio.youguang.wenan;

import java.io.*;
import java.util.*;
import org.json.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Auto mode is opt-in. The only remote destination is the current pinned, paired computer. */
final class PhoneAccelerator {
    private final StudioClient client;
    private final String identity;
    private volatile String remoteId="";
    private volatile boolean stopped;
    private final List<String> sent=new ArrayList<>();
    PhoneAccelerator(StudioClient client){this.client=client;identity=client.identity();}
    private JSONObject request(String op,JSONObject data)throws Exception{
        if(stopped)throw new InterruptedIOException("已取消。");
        return client.remotePost(op,data,op.equals("profile")||op.equals("job"),identity);
    }
    void cancel(){
        stopped=true;String key=remoteId;
        if(!key.isEmpty())try{client.remotePost("cancel",obj("id",key),true,identity);}catch(Exception ignored){}
    }
    Result tryDesktop(JSONObject data,List<File> files,File folder,Progress p)throws Exception{
        require(!identity.isEmpty(),"电脑未配对。");
        p.set(3,"寻找已配对的电脑");
        JSONObject user=request("profile",obj()).getJSONObject("user");
        require(user.optBoolean("unlimited"),"电脑账号未开启个人模式。");
        JSONObject body=new JSONObject(data.toString());
        JSONArray uploads=new JSONArray();
        try{
            for(int i=0;i<files.size();i++){
                File input=files.get(i);
                p.set(5+i*8/files.size(),"正在发送第 "+(i+1)+" 个文件到配对电脑");
                try(InputStream in=new BufferedInputStream(new FileInputStream(input))){
                    JSONObject response=client.remoteUpload("素材"+(i+1)+ext(input.getName()),input.length(),in,
                            n->{if(stopped)throw new IllegalStateException("已取消。");},identity);
                    String key=response.getString("id");sent.add(key);uploads.put(key);
                }
            }
            body.put("uploads",uploads);
            remoteId=request("submit",body).getString("id");
            if(stopped){cancel();throw new InterruptedIOException();}
            JSONObject detail=null;
            long deadline=System.nanoTime()+3L*3600*1000000000;
            int transientFailures=0;
            while(System.nanoTime()<deadline){
                JSONObject status;
                try{status=request("job",obj("id",remoteId));transientFailures=0;}
                catch(IOException error){
                    if(stopped||++transientFailures>=2)throw error;
                    p.set(18,"电脑连接中断，尝试重新连接");Thread.sleep(900);continue;
                }
                String state=status.getString("state");
                if(state.equals("done")){
                    detail=request("detail",obj("id",status.getString("history")));break;
                }
                if(state.equals("error")&&"link_media".equals(data.optString("task")))
                    throw new Failure("电脑提取失败 · "+clip(status.optString("note","未取得可下载的视频。"),180));
                require(state.equals("queued")||state.equals("running"),"电脑处理未完成。");
                p.set(12+status.optInt("pct")*7/10,"电脑加速 · "+status.optString("note"));
                Thread.sleep(750);
            }
            require(detail!=null,"等待电脑超时。");
            Result result=new Result(input(detail.getString("content"),200000),detail.getJSONObject("details"));
            result.details.put("engine","desktop");
            JSONArray results=items(detail,"files");
            File dst=dir(new File(folder,"from-desktop"));
            for(int i=0;i<results.length();i++){
                p.set(84+i*10/results.length(),"收回第 "+(i+1)+" / "+results.length()+" 个文件");
                JSONObject f=results.getJSONObject(i);String name=safe(f.getString("name"));
                require(!name.isEmpty()&&!name.equals(".")&&!name.equals(".."),"电脑返回的文件名无效。");
                File target=new File(dst,name);require(!target.exists(),"电脑返回的文件重名。");
                try(OutputStream out=new BufferedOutputStream(new FileOutputStream(target))){
                    client.remoteDownload("media/"+f.getString("id"),out,identity);
                }
                require(target.length()==f.getLong("size")&&target.length()>0,"返回文件未完整接收。");result.add(target);
            }
            return result;
        }finally{
            if(stopped&&!remoteId.isEmpty())cancel();
            for(String key:sent)try{client.remotePost("remove_input",obj("id",key),true,identity);}catch(Exception ignored){break;}
        }
    }
}
