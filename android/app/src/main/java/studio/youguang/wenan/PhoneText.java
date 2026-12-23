package studio.youguang.wenan;

import android.icu.text.BreakIterator;
import org.json.*;
import java.util.*;
import java.util.regex.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Offline text analysis. Chinese word segmentation uses the ICU dictionary on Android. */
final class PhoneText {
    private static final Pattern TOKEN=Pattern.compile("[\\p{L}0-9_]+");
    static List<String> words(String s){
        List<String> out=new ArrayList<>();
        BreakIterator words=BreakIterator.getWordInstance(Locale.CHINA);
        words.setText(s);
        for(int a=words.first(),b=words.next();b!=BreakIterator.DONE;a=b,b=words.next()){
            if(b-a<2||b-a>40)continue;
            String w=s.substring(a,b).toLowerCase(Locale.ROOT);
            if(TOKEN.matcher(w).matches()&&!w.matches("[0-9]+"))out.add(w);
        }
        return out;
    }
    static String summary(String s,int n)throws Exception{
        List<String> sentences=new ArrayList<>();
        Matcher m=Pattern.compile("[^。！？!?\\n]+(?:[。！？!?]+|\\n|$)").matcher(s);
        while(m.find()&&sentences.size()<4000)if(!m.group().trim().isEmpty())sentences.add(m.group().trim());
        require(!sentences.isEmpty(),"没有找到可提取的句子。");
        if(sentences.size()<=n)return String.join("\n",sentences);
        ArrayList<Set<String>> bags=new ArrayList<>();
        Map<String,Integer> freq=new HashMap<>();
        for(String item:sentences){
            Set<String> bag=new HashSet<>(words(item));bags.add(bag);
            for(String w:bag)freq.merge(w,1,Integer::sum);
        }
        double[] scores=new double[bags.size()];
        for(int i=0;i<scores.length;i++){
            for(String w:bags.get(i))scores[i]+=1+Math.log(freq.get(w));
            scores[i]/=Math.pow(Math.max(1,bags.get(i).size()),.65);
        }
        TreeSet<Integer> selected=new TreeSet<>();Set<String> used=new HashSet<>();
        while(selected.size()<n){
            int at=-1;double best=-1;
            for(int i=0;i<scores.length;i++)if(!selected.contains(i)){
                int overlap=0;for(String w:bags.get(i))if(used.contains(w))overlap++;
                double val=scores[i]*(1-.55*overlap/Math.max(1,bags.get(i).size()))+.1/(i+1);
                if(val>best){best=val;at=i;}
            }
            selected.add(at);used.addAll(bags.get(at));
        }
        List<String> chosen=new ArrayList<>();for(int index:selected)chosen.add(sentences.get(index));
        return String.join("\n",chosen);
    }
    private static JSONArray scan(JSONObject rules,String text,JSONArray custom)throws Exception{
        require(custom.length()<=350,"请将自定义词表控制在 350 个词以内。");
        JSONObject groups=new JSONObject(rules.getJSONObject("risk").toString()).put("自定词表",custom);
        List<JSONObject> found=new ArrayList<>();int[] points=new int[text.length()+1];
        for(int i=0;i<text.length();i++)points[i+1]=points[i]+(Character.isLowSurrogate(text.charAt(i))?0:1);
        for(Iterator<String> it=groups.keys();it.hasNext()&&found.size()<2000;){
            String group=it.next();JSONArray list=groups.getJSONArray(group);HashSet<String> seen=new HashSet<>();
            for(int i=0;i<list.length()&&found.size()<2000;i++){
                String word=list.getString(i).trim();if(word.isEmpty()||!seen.add(word))continue;
                require(word.length()<=32,"自定义词每个最多 32 字。");
                Matcher match=Pattern.compile(Pattern.quote(word),Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE).matcher(text);
                while(found.size()<2000&&match.find()){
                    found.add(obj("group",group,"word",match.group(),"start",points[match.start()],"end",points[match.end()]));
                }
            }
        }
        Collections.sort(found,(a,b)->a.optInt("start")==b.optInt("start")?b.optInt("end")-a.optInt("end"):a.optInt("start")-b.optInt("start"));
        return new JSONArray(found);
    }
    private static final class Diff {
        final JSONArray changes=new JSONArray();
        final StringBuilder run=new StringBuilder();int current;
        long work=4500000;
        void flush(){
            if(run.length()>0){changes.put(arr(current,run.toString()));run.setLength(0);}
        }
        void append(int op,int[] seq,int a,int b){
            if(b<=a)return;
            if(op!=current)flush();current=op;
            run.append(new String(seq,a,b-a));
        }
        void compare(int[] a,int al,int ah,int[] b,int bl,int bh,int depth){
            int prefix=al,last=ah;
            while(al<ah&&bl<bh&&a[al]==b[bl]){al++;bl++;}
            append(0,a,prefix,al);
            while(ah>al&&bh>bl&&a[ah-1]==b[bh-1]){ah--;bh--;}
            int na=ah-al,nb=bh-bl;
            long cells=(long)(na+1)*(nb+1);
            if(na==0||nb==0){append(-1,a,al,ah);append(1,b,bl,bh);}
            else if(cells<=Math.min(work,1200000L)&&na<15000&&nb<15000){
                work-=cells;short[][] d=new short[na+1][nb+1];
                for(int i=na-1;i>=0;i--)for(int j=nb-1;j>=0;j--)
                    d[i][j]=(short)(a[al+i]==b[bl+j]?1+d[i+1][j+1]:Math.max(d[i+1][j],d[i][j+1]));
                int i=0,j=0;
                while(i<na&&j<nb){
                    if(a[al+i]==b[bl+j]){append(0,a,al+i,al+i+1);i++;j++;}
                    else if(d[i+1][j]>=d[i][j+1]){append(-1,a,al+i,al+i+1);i++;}
                    else{append(1,b,bl+j,bl+j+1);j++;}
                }
                append(-1,a,al+i,ah);append(1,b,bl+j,bh);
            }else{
                int anchorA=-1,anchorB=-1;
                if(depth<12&&na>=16&&nb>=16){
                    Map<String,Integer> map=new HashMap<>();
                    for(int i=bl;i<=bh-12;i+=4)map.put(new String(b,i,12),i);
                    int center=al+(na-12)/2;
                    for(int i=al;i<=ah-12;i++){
                        Integer j=map.get(new String(a,i,12));
                        if(j!=null&&(anchorA<0||Math.abs(center-i)<Math.abs(center-anchorA))){anchorA=i;anchorB=j;}
                    }
                }
                if(anchorA<0){append(-1,a,al,ah);append(1,b,bl,bh);}
                else{
                    compare(a,al,anchorA,b,bl,anchorB,depth+1);
                    append(0,a,anchorA,anchorA+12);
                    compare(a,anchorA+12,ah,b,anchorB+12,bh,depth+1);
                }
            }
            append(0,a,ah,last);
        }
        JSONArray diff(String text,String other)throws Exception{
            int[] a=text.codePoints().toArray(),b=other.codePoints().toArray();
            require(a.length<=50000&&b.length<=50000,"两份文本各限五万字。");
            compare(a,0,a.length,b,0,b.length,0);flush();
            if(changes.length()>6500)return arr(arr(-1,text),arr(1,other));
            return changes;
        }
    }
    static Result transform(JSONObject rules,String kind,String text,JSONObject opt)throws Exception{
        text=input(text,200000);
        if(kind.equals("censor"))return new Result(text,obj("matches",scan(rules,text,items(opt,"custom"))));
        if(kind.equals("compare")){
            String other=opt.optString("second");require(!other.trim().isEmpty(),"请输入对比内容。");
            return new Result(other,obj("diff",new Diff().diff(text,other)));
        }
        int n=opt.optInt("count",kind.equals("summary")?1:5);require(n>=1&&n<=30,"数量应为 1 至 30。");
        if(kind.equals("summary"))return new Result(summary(text,n));
        require(kind.equals("keywords"),"未找到所选工具。");
        List<String> terms=words(text);Map<String,Integer> freq=new LinkedHashMap<>();
        for(String w:terms)if(!has(rules.optJSONArray("stop"),w))freq.merge(w,1,Integer::sum);
        if(freq.isEmpty()){
            Matcher m=Pattern.compile("[\\p{L}0-9_]{1,20}").matcher(text);
            while(m.find())freq.merge(m.group(),1,Integer::sum);
        }
        require(!freq.isEmpty(),"没有找到可分析的词语。");
        terms=new ArrayList<>(freq.keySet());
        terms.sort((a,b)->Double.compare(freq.get(b)*(1+.09*Math.min(b.length(),5)),freq.get(a)*(1+.09*Math.min(a.length(),5))));
        List<String> top=terms.subList(0,Math.min(n,terms.size()));
        return new Result(String.join("、",top),obj("terms",new JSONArray(top)));
    }
}
