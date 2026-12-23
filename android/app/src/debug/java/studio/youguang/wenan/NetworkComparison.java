package studio.youguang.wenan;

import android.util.Base64;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;
import okhttp3.*;
import org.json.JSONObject;
import static studio.youguang.wenan.PhoneIO.*;

/** QA only. Compare HTTPS handshakes to the fixed publishers over normal system
 * and public DNS. No user data, no account, no custom trust store or proxy.
 * Never receives a post URL, never records addresses, never counts a download. */
final class NetworkComparison {
    private static final String[] DOMAINS={
        "www.bilibili.com","channels.weixin.qq.com","mp.weixin.qq.com","www.youtube.com","youtu.be",
        "www.instagram.com","www.tiktok.com","www.facebook.com","www.threads.com","x.com",
        "player.vimeo.com","www.dailymotion.com","www.reddit.com","clips.twitch.tv","www.pinterest.com"
    };
    private static final String[] PROVIDERS={"dns.alidns.com","doh.pub","dns.google"};
    private final OkHttpClient client=new OkHttpClient.Builder()
        .dns(host->PhoneLinks.publicAnswers(Dns.SYSTEM.lookup(host))).proxy(Proxy.NO_PROXY)
        .followRedirects(false).followSslRedirects(false).cookieJar(CookieJar.NO_COOKIES)
        .callTimeout(9,TimeUnit.SECONDS).connectTimeout(5,TimeUnit.SECONDS).readTimeout(6,TimeUnit.SECONDS).build();

    private static void name(DataInputStream input)throws IOException{
        for(int i=0;i<128;i++){
            int n=input.readUnsignedByte();
            if(n==0)return;
            if((n&0xc0)==0xc0){input.readUnsignedByte();return;}
            if(n>63||input.skipBytes(n)!=n)throw new IOException("label");
        }
        throw new IOException("name");
    }
    private List<InetAddress> lookup(String resolver,String host)throws Exception{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream query=new DataOutputStream(bytes)){
            for(int n:new int[]{0,0x100,1,0,0,0})query.writeShort(n);
            for(String label:host.split("\\.")){
                query.writeByte(label.length());
                query.write(label.getBytes(StandardCharsets.US_ASCII));
            }
            query.writeByte(0);query.writeShort(1);query.writeShort(1);
        }
        String param=Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP|Base64.URL_SAFE|Base64.NO_PADDING);
        Request request=new Request.Builder().url("https://"+resolver+"/dns-query?dns="+param)
            .header("Accept","application/dns-message").build();
        try(Response reply=client.newCall(request).execute()){
            if(reply.code()!=200||reply.body()==null||
                    !reply.header("Content-Type","").startsWith("application/dns-message"))
                throw new IOException("invalid DNS reply");
            byte[] b=bounded(reply.body().byteStream(),8192);
            DataInputStream data=new DataInputStream(new ByteArrayInputStream(b));
            if(data.readUnsignedShort()!=0||(data.readUnsignedShort()&0x820f)!=0x8000||data.readUnsignedShort()!=1)
                throw new IOException("dns header");
            int count=data.readUnsignedShort();
            data.readInt();name(data);
            if(data.readUnsignedShort()!=1||data.readUnsignedShort()!=1)throw new IOException("dns question");
            List<InetAddress> addresses=new ArrayList<>();
            for(int i=0;i<Math.min(32,count);i++){
                name(data);
                int type=data.readUnsignedShort(),cls=data.readUnsignedShort();data.readInt();
                int length=data.readUnsignedShort();
                if(type==1&&cls==1&&length==4){
                    byte[] ip=new byte[4];data.readFully(ip);
                    addresses.add(InetAddress.getByAddress(host,ip));
                }else if(data.skipBytes(length)!=length)throw new IOException("dns entry");
            }
            return PhoneLinks.publicAnswers(addresses);
        }
    }
    private JSONObject trial(String host,String resolver)throws Exception{
        JSONObject report=obj("domain",host,"dns",resolver,"tls",false);
        try{
            List<InetAddress> replies=resolver.equals("system")?PhoneLinks.publicAnswers(Dns.SYSTEM.lookup(host)):lookup(resolver,host);
            report.put("answers",replies.size());
            OkHttpClient direct=client.newBuilder().connectionPool(new ConnectionPool()).dns(key->{
                if(!key.equals(host))throw new UnknownHostException();
                return replies;
            }).build();
            try(Response res=direct.newCall(new Request.Builder().head().url("https://"+host+"/").build()).execute()){
                report.put("tls",res.handshake()!=null).put("status",res.code());
            }finally{direct.connectionPool().evictAll();}
        }catch(Exception e){report.put("error",e.getClass().getSimpleName());}
        return report;
    }
    void run(File folder)throws Exception{
        List<String> dns=new ArrayList<>();dns.add("system");
        JSONObject probe=obj();
        for(String provider:PROVIDERS){
            try{lookup(provider,DOMAINS[0]);dns.add(provider);probe.put(provider,true);}
            catch(Exception e){probe.put(provider,e.getClass().getSimpleName());}
        }
        ExecutorService pool=Executors.newFixedThreadPool(4);
        try{
            List<Future<JSONObject>> results=new ArrayList<>();
            for(String resolver:dns)for(String host:DOMAINS)results.add(pool.submit(()->trial(host,resolver)));
            org.json.JSONArray rows=new org.json.JSONArray();
            for(Future<JSONObject> f:results)rows.put(f.get(160,TimeUnit.SECONDS));
            try(FileOutputStream save=new FileOutputStream(new File(folder,"network-comparison.json"))){
                save.write(utf(obj("resolvers",probe,"trials",rows).toString()));
            }
        }finally{pool.shutdownNow();}
    }
}
