package studio.youguang.wenan;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.*;
import java.io.*;
import java.util.*;
import static studio.youguang.wenan.PhoneIO.*;

/** One private library, independent of every paired desktop account. No network calls in this class. */
final class PhoneStore extends SQLiteOpenHelper {
    final PhoneModels models;
    final File media,temp;
    PhoneStore(PhoneModels db)throws Exception{
        super(db.app,"studio-phone.sqlite",null,1);models=db;
        media=dir(new File(db.app.getFilesDir(),"media"));
        temp=dir(new File(db.app.getCacheDir(),"phone-jobs"));
        setWriteAheadLoggingEnabled(true);
        getWritableDatabase();
        for(File place:new File[]{temp,media}){
            File[] all=place.listFiles();
            if(all!=null)for(File file:all)if(place.equals(temp)||one("SELECT id FROM files WHERE path=?",file.getName())==null)discard(file);
        }
    }
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE history(id TEXT PRIMARY KEY,kind TEXT,title TEXT,content TEXT,details TEXT,request TEXT,created INTEGER,updated INTEGER,favorite INTEGER)");
        db.execSQL("CREATE TABLE files(id TEXT PRIMARY KEY,name TEXT,path TEXT,mime TEXT,size INTEGER,created INTEGER,history TEXT)");
        db.execSQL("CREATE TABLE materials(id TEXT PRIMARY KEY,category TEXT,title TEXT,body TEXT,created INTEGER)");
        db.execSQL("CREATE TABLE jobs(id TEXT PRIMARY KEY,task TEXT,title TEXT,state TEXT,note TEXT,pct INTEGER,created INTEGER,updated INTEGER,history TEXT,payload TEXT,mode TEXT,remote TEXT)");
        db.execSQL("CREATE TABLE tickets(id TEXT PRIMARY KEY,kind TEXT,body TEXT,reply TEXT,created INTEGER,updated INTEGER)");
        db.execSQL("CREATE INDEX history_recent ON history(updated)");
        db.execSQL("CREATE INDEX file_history ON files(history)");
        db.execSQL("CREATE INDEX jobs_state ON jobs(state)");
        try{
            JSONArray seed=new JSONArray(asset(models.app,"materials.json"));
            for(int i=seed.length()-1;i>=0;i--){
                JSONObject row=seed.getJSONObject(i);
                db.execSQL("INSERT INTO materials VALUES(?,?,?,?,?)",new Object[]{id(),row.getString("category"),row.getString("title"),row.getString("body"),now()});
            }
        }catch(Exception e){throw new IllegalStateException("无法初始化离线素材。",e);}
    }
    @Override public void onUpgrade(SQLiteDatabase db,int old,int target){
        throw new IllegalStateException("请保留数据并安装新版。");
    }
    void exec(String sql,Object... values){getWritableDatabase().execSQL(sql,values);}
    interface Work<T>{T run()throws Exception;}
    <T>T atomic(Work<T> work)throws Exception{
        SQLiteDatabase db=getWritableDatabase();db.beginTransactionNonExclusive();
        try{T result=work.run();db.setTransactionSuccessful();return result;}finally{db.endTransaction();}
    }
    static JSONObject row(Cursor c)throws JSONException{
        JSONObject item=new JSONObject();
        for(int i=0;i<c.getColumnCount();i++){
            Object value=c.isNull(i)?JSONObject.NULL:c.getType(i)==Cursor.FIELD_TYPE_INTEGER?Long.valueOf(c.getLong(i)):c.getString(i);
            item.put(c.getColumnName(i),value);
        }
        return item;
    }
    JSONObject one(String sql,String... args)throws JSONException{
        try(Cursor c=getReadableDatabase().rawQuery(sql,args)){return c.moveToFirst()?row(c):null;}
    }
    JSONArray many(String sql,String... args)throws JSONException{
        try(Cursor c=getReadableDatabase().rawQuery(sql,args)){
            JSONArray list=new JSONArray();while(c.moveToNext())list.put(row(c));return list;
        }
    }
    boolean busy()throws Exception{return one("SELECT id FROM jobs WHERE state IN ('queued','running') LIMIT 1")!=null;}
    static String group(String key)throws Failure{
        switch(key){
            case "all":return "1";
            case "create":return "kind='create'";
            case "note":return "kind='note'";
            case "favorite":return "favorite=1";
            case "extract":return "kind IN ('doc','video','audio','voice','link_text','link_media','local_media','ocr')";
            default:throw new Failure("请选择有效的分类。");
        }
    }
    JSONObject detail(String key)throws Exception{
        JSONObject r=one("SELECT * FROM history WHERE id=?",key);require(r!=null,"记录不存在。");
        r.put("details",new JSONObject(r.getString("details"))).put("request",new JSONObject(r.getString("request")));
        return r.put("files",many("SELECT id,name,size,mime FROM files WHERE history=? ORDER BY rowid",key));
    }
    JSONObject file(String key)throws Exception{
        JSONObject f=one("SELECT * FROM files WHERE id=?",key);
        require(f!=null&&new File(media,f.getString("path")).isFile(),"找不到文件，请重新选择。");return f;
    }
    File path(String key)throws Exception{return new File(media,file(key).getString("path"));}
    private void validFile(String name,long size)throws Exception{
        String e=ext(name);
        require(size>0&&size<=StudioClient.LIMIT,"文件为空或超过 1 GB。");
        require(has(models.rules.optJSONArray("video"),e)||has(models.rules.optJSONArray("audio"),e)
                ||has(models.rules.optJSONArray("image"),e)||has(models.rules.optJSONArray("doc"),e),"不支持这个文件格式。");
    }
    JSONObject saveFile(File tempFile,String filename,String hist,List<File> created)throws Exception{
        String name=safe(filename),key=id(),mime=mime(name);long size=tempFile.length();
        validFile(name,size);
        File dst=new File(media,key+ext(name));
        require(tempFile.renameTo(dst),"手机剩余空间不足，未能保存文件。");
        created.add(dst);
        exec("INSERT INTO files VALUES(?,?,?,?,?,?,?)",key,name,dst.getName(),mime,size,now(),hist);
        return obj("id",key,"name",name,"size",size,"mime",mime);
    }
    JSONObject upload(String name,long size,InputStream in,StudioClient.Progress progress)throws Exception{
        validFile(safe(name),size);
        require(media.getUsableSpace()>size+33554432,"请先为手机腾出存储空间。");
        File tmp=File.createTempFile("input-",".part",temp);
        List<File> created=new ArrayList<>();
        try{
            try(FileOutputStream out=new FileOutputStream(tmp)){StudioClient.copy(in,out,size,progress);}
            return atomic(()->saveFile(tmp,name,null,created));
        }catch(Exception e){for(File file:created)discard(file);throw e;}
        finally{discard(tmp);}
    }
    private JSONObject save(JSONObject b)throws Exception{
        String key=b.optString("id",""),title=b.optString("title").trim(),text=input(b.optString("text"),200000);
        require(title.length()<=90,"标题不能超过 90 字。");if(title.isEmpty())title="文案草稿";
        if(key.isEmpty()){
            key=id();exec("INSERT INTO history VALUES(?,'note',?,?,'{}','{}',?,?,0)",key,title,text,now(),now());
        }else{
            JSONObject prev=detail(key),d=prev.getJSONObject("details");
            if(!text.equals(prev.getString("content"))){d.remove("matches");d.remove("terms");d.remove("diff");}
            exec("UPDATE history SET content=?,title=?,details=?,updated=? WHERE id=?",text,title,d.toString(),now(),key);
        }
        return detail(key);
    }
    private JSONObject page(JSONArray rows,int pageSize){
        boolean next=rows.length()>pageSize;if(next)rows.remove(pageSize);return obj("items",rows,"more",next);
    }
    private JSONObject importRows(JSONArray rows,boolean material)throws Exception{
        require(rows.length()>0&&rows.length()<=500,"每批可导入 1 至 500 条。");
        int added=0;long stamp=now();
        for(int i=rows.length()-1;i>=0;i--){
            JSONObject r=rows.getJSONObject(i);
            String title=input(r.optString("title"),material?80:90),body=input(r.optString("body"),material?10000:200000);
            if(material){
                String category=input(r.optString("category").trim().isEmpty()?"导入素材":r.optString("category"),20);
                if(one("SELECT id FROM materials WHERE category=? AND title=? AND body=? LIMIT 1",category,title,body)!=null)continue;
                exec("INSERT INTO materials VALUES(?,?,?,?,?)",id(),category,title,body,stamp);
            }else{
                if(one("SELECT id FROM history WHERE title=? AND content=? LIMIT 1",title,body)!=null)continue;
                exec("INSERT INTO history VALUES(?,'note',?,?,'{}','{}',?,?,?)",id(),title,body,stamp,stamp,r.optInt("favorite")==1?1:0);
            }
            added++;
        }
        return obj("added",added,"skipped",rows.length()-added);
    }
    private JSONObject purge(String op,JSONObject b)throws Exception{
        List<File> removed=new ArrayList<>();
        atomic(()->{
            String key=b.optString("id","");
            String condition;String[] args;
            if(op.equals("delete")){
                boolean all=key.isEmpty();require(!all||b.optString("confirm").equals("清空"),"请先确认清空记录。");
                String filter=all?group(b.optString("group")):"id=?";
                args=all?new String[0]:new String[]{key};condition="history IN (SELECT id FROM history WHERE "+filter+")";
                exec("DELETE FROM jobs WHERE history IN (SELECT id FROM history WHERE "+filter+")",(Object[])args);
            }else{
                require(!busy(),"有任务进行中，请稍后清理。");
                boolean all=op.equals("clear_inputs");require(!all||b.optString("confirm").equals("清理"),"请先确认清理。");
                condition="history IS NULL"+(all?"":" AND id=?");args=all?new String[0]:new String[]{key};
            }
            JSONArray paths=many("SELECT path FROM files WHERE "+condition,args);
            for(int i=0;i<paths.length();i++)removed.add(new File(media,paths.getJSONObject(i).getString("path")));
            exec("DELETE FROM files WHERE "+condition,(Object[])args);
            if(op.equals("delete"))exec("DELETE FROM history WHERE "+(key.isEmpty()?group(b.optString("group")):"id=?"),(Object[])args);
            return true;
        });
        for(File f:removed)discard(f);return obj();
    }
    private JSONObject profile()throws Exception{
        if(!models.prefs.contains("uid"))models.prefs.edit().putLong("created",now()).putString("uid",id()).apply();
        return obj("id",models.prefs.getString("uid","phone"),"nickname",models.prefs.getString("nickname","我的手机"),
                "bio",models.prefs.getString("bio",""),"avatar",models.prefs.getString("avatar","青"),
                "is_owner",1,"local",true,"unlimited",true,"left",0,"used",0,"member_until",0,"login","",
                "created",models.prefs.getLong("created",now()));
    }
    JSONObject api(String op,JSONObject b)throws Exception{
        JSONObject cfg=obj("personal",true,"sms",false,"carrier",false,"pay",false,"share","","contact","","free_daily",0,"notice","");
        String key=b.optString("id",""),q=clip(b.optString("q").trim(),160),off=String.valueOf(Math.max(0,Math.min(1000000,b.optInt("offset"))));
        switch(op){
            case "config":return cfg;
            case "profile":return obj("user",profile(),"settings",cfg);
            case "edit_profile":
                String nick=input(b.optString("nickname"),40),avatar=input(b.optString("avatar","青"),4),bio=b.optString("bio").trim();
                require(bio.length()<=180,"介绍过长。");
                models.prefs.edit().putString("nickname",nick).putString("avatar",avatar).putString("bio",bio).apply();
                return obj("user",profile());
            case "stats":return obj("inputs",one("SELECT count(*) n,coalesce(sum(size),0) bytes FROM files WHERE history IS NULL"),
                    "outputs",one("SELECT count(*) n,coalesce(sum(size),0) bytes FROM files WHERE history IS NOT NULL"),"busy",busy());
            case "import_notes":case "import_materials":return atomic(()->importRows(items(b,"items"),op.equals("import_materials")));
            case "export_notes":return page(many("SELECT title,content body,kind,created,updated,favorite FROM history ORDER BY updated DESC,rowid DESC LIMIT 11 OFFSET ?",off),10);
            case "library":{
                String cat=b.optString("category");
                String where=" WHERE (?='' OR category=?) AND (instr(title,?)>0 OR instr(body,?)>0 OR instr(category,?)>0)";
                JSONObject result=page(many("SELECT * FROM materials"+where+" ORDER BY created DESC,rowid DESC LIMIT 41 OFFSET ?",cat,cat,q,q,q,off),40);
                JSONArray categories=new JSONArray();
                try(Cursor c=getReadableDatabase().rawQuery("SELECT category FROM materials GROUP BY category ORDER BY max(created) DESC,category",null)){
                    while(c.moveToNext())categories.put(c.getString(0));
                }
                return result.put("categories",categories).put("total",one("SELECT count(*) n FROM materials"+where,cat,cat,q,q,q).getInt("n"));
            }
            case "materials":return obj("items",many("SELECT * FROM materials ORDER BY created DESC,rowid DESC LIMIT 40"));
            case "material":{
                String category=input(b.optString("category"),20),title=input(b.optString("title"),80),body=input(b.optString("body"),10000);
                if(key.isEmpty())exec("INSERT INTO materials VALUES(?,?,?,?,?)",id(),category,title,body,now());
                else exec("UPDATE materials SET category=?,title=?,body=? WHERE id=?",category,title,body,key);
                return obj();
            }
            case "remove_material":exec("DELETE FROM materials WHERE id=?",key);return obj();
            case "history":
                String filter=group(b.optString("group","all"));
                return page(many("SELECT id,kind,title,substr(content,1,125) preview,length(content) length,created,updated,favorite FROM history "+
                        "WHERE (instr(title,?)>0 OR instr(content,?)>0) AND "+filter+" ORDER BY updated DESC,rowid DESC LIMIT 51 OFFSET ?",q,q,off),50);
            case "detail":return detail(key);
            case "save":return atomic(()->save(b));
            case "favorite":
                require(one("SELECT id FROM history WHERE id=?",key)!=null,"记录不存在。");
                exec("UPDATE history SET favorite=1-favorite WHERE id=?",key);return obj();
            case "delete":case "remove_input":case "clear_inputs":return purge(op,b);
            case "orders":return obj("items",arr());
            case "tickets":return obj("items",many("SELECT * FROM tickets ORDER BY updated DESC,rowid DESC LIMIT 100"));
            case "ticket":
                exec("INSERT INTO tickets VALUES(?,?,?,'',?,?)",id(),input(b.optString("kind"),32),input(b.optString("body"),4000),now(),now());return obj();
            default:throw new Failure("这项操作需要切换到电脑加速模式。");
        }
    }
    void backup(OutputStream out)throws Exception{
        backup(out,false);
    }
    void backup(OutputStream out,boolean library)throws Exception{
        String statement=library?"SELECT category,title,body FROM materials ORDER BY created DESC,rowid DESC":
                "SELECT title,content body,kind,created,updated,favorite FROM history ORDER BY updated DESC,rowid DESC";
        try(Cursor c=getReadableDatabase().rawQuery(statement,null)){
            out.write(utf("{\"version\":1,\"items\":["));
            while(c.moveToNext()){if(!c.isFirst())out.write(',');out.write(utf(row(c).toString()));}
            out.write(utf("]}"));
        }
    }
}
