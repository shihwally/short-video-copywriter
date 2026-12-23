package studio.youguang.wenan;

import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import org.json.JSONObject;
import java.util.*;
import java.util.regex.*;
import java.io.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Refine ASR blocks into reading-length lines using model timings, or nearby acoustic pauses. */
final class PhoneCaptions {
    private static final Pattern TAG=Pattern.compile("[#＃]\\s*([一-鿿]{4,16})(?![一-鿿])");
    private static final Pattern TERM=Pattern.compile("(?<![一-鿿])[一-鿿]{4,16}(?![一-鿿])");
    private static final String BREAKS="。？！!?；;",PAUSE="，、,：: ";
    private final List<String> terms=new ArrayList<>();
    private final Set<String> used=new LinkedHashSet<>();
    private final JSONObject phonetic;
    private int edits;
    int count,aligned;
    static String tags(String input){
        Matcher m=TAG.matcher(clip(input,5000));List<String> list=new ArrayList<>();
        while(m.find()&&list.size()<24)list.add(m.group(1));
        return String.join(" ",list);
    }
    PhoneCaptions(PhoneModels models,String hints)throws Exception{
        Matcher m=TERM.matcher(clip(hints,1200));
        while(m.find()&&terms.size()<32)if(!terms.contains(m.group()))terms.add(m.group());
        terms.sort((a,b)->Integer.compare(b.length(),a.length()));
        phonetic=terms.isEmpty()?null:new JSONObject(asset(models.app,"term_codes.json"));
    }
    String note(){
        return edits==0?"":"已参考术语“"+String.join("、",used)+"”校正 "+edits+" 处同音字，请核对。";
    }
    String fix(String text){
        if(terms.isEmpty())return text;
        StringBuilder out=new StringBuilder();
        for(int at=0;at<text.length();){
            String candidate=null;boolean ambiguous=false;
            for(String term:terms){
                if(at+term.length()>text.length())continue;
                int changed=-1;
                for(int j=0;j<term.length();j++)if(term.charAt(j)!=text.charAt(at+j)){
                    if(changed!=-1){changed=-2;break;}
                    changed=j;
                }
                if(changed==-1){candidate=term;ambiguous=false;break;}
                if(changed<0)continue;
                int p=phonetic.optInt(String.valueOf(term.charAt(changed)),0);
                if(p==0||p!=phonetic.optInt(String.valueOf(text.charAt(at+changed)),0))continue;
                if(candidate!=null)ambiguous=true;
                candidate=term;
            }
            if(ambiguous||candidate==null){out.append(text.charAt(at++));continue;}
            if(!text.startsWith(candidate,at)){edits++;used.add(candidate);}
            out.append(candidate);at+=candidate.length();
        }
        return out.toString();
    }
    static String plain(OfflineRecognizerResult result){
        return result==null?"":result.getText().replaceAll("<\\|[^|]+\\|>","").trim();
    }
    private static int[] offsets(String raw,OfflineRecognizerResult result,int length){
        int[] map=new int[raw.length()+1];Arrays.fill(map,-1);
        float[] times=result.getTimestamps();String[] tokens=result.getTokens();
        if(times==null||tokens==null||tokens.length!=times.length)return map;
        String s=raw.toLowerCase(Locale.ROOT);int end=0,last=-1;
        if(s.length()!=raw.length())return map;
        for(int i=0;i<tokens.length;i++){
            String word=tokens[i].replace("▁","").replace("@@","").trim().toLowerCase(Locale.ROOT);
            if(word.isEmpty()||word.startsWith("<|"))continue;
            int pos=s.indexOf(word,end),ms=Math.round(times[i]*1000);
            if(pos<end||pos-end>10||ms<last||ms>=length||ms<0)continue;
            map[pos]=ms;last=ms;end=pos+word.length();
        }
        return map;
    }
    private static int pause(float[] samples,int guess,int min,int max){
        int start=Math.max(min,guess-290),end=Math.min(max,guess+290);
        int select=Math.max(min,Math.min(max,guess));double best=Double.MAX_VALUE;
        for(int ms=start;ms<=end;ms+=10){
            int offset=ms*16;
            if(offset<240||offset+240>samples.length)continue;
            double e=.001;
            for(int i=offset-240;i<offset+240;i+=2)e+=samples[i]*samples[i];
            double score=e*(1+Math.abs(ms-guess)/65.);
            if(score<best){best=score;select=ms;}
        }
        return select;
    }
    String write(OfflineRecognizerResult result,float[] samples,long start,long stop,OutputStream out)throws Exception{
        String raw=plain(result);if(raw.isEmpty())return "";
        String text=fix(raw);int n=text.length(),totalMs=(int)(stop-start),previous=0;
        int[] widths=new int[n+1];
        for(int i=0;i<n;i++)widths[i+1]=widths[i]+(text.charAt(i)<128?1:2);
        int[] times=offsets(raw,result,totalMs);
        for(int at=0;at<n;){
            int cut=n,best=Integer.MAX_VALUE;
            if(widths[n]-widths[at]>46&&totalMs-previous>=1400){
                for(int j=at+1;j<n;j++){
                    int w=widths[j]-widths[at];if(w>46)break;
                    char a=text.charAt(j-1),b=text.charAt(j);
                    if(w<15||widths[n]-widths[j]<12||Character.isLowSurrogate(b)||"，、。！？,.?!：；;”」".indexOf(b)>=0)continue;
                    int score=Math.abs(w-34);
                    if(BREAKS.indexOf(a)>=0)score-=28;
                    else if(PAUSE.indexOf(a)>=0)score-=16;
                    else if(a<128&&b<128&&Character.isLetterOrDigit(a)&&Character.isLetterOrDigit(b))score+=40;
                    if(score<best){cut=j;best=score;}
                }
            }
            int end=totalMs;
            if(cut<n){
                int guess=(int)((long)totalMs*widths[cut]/widths[n]),pos=cut;
                while(pos<Math.min(n,cut+2)&&Character.isWhitespace(raw.charAt(pos)))pos++;
                int time=times[pos];
                if(time>=previous+500&&time<=totalMs-500&&Math.abs(time-guess)<Math.max(950,totalMs*.18)){
                    end=time;aligned++;
                }else end=pause(samples,guess,previous+550,totalMs-550);
            }
            String line=text.substring(at,cut).trim();
            if(!line.isEmpty()){
                count++;
                out.write(utf(count+"\n"+PhoneSpeech.stamp(start+previous)+" --> "+PhoneSpeech.stamp(start+end)+"\n"+line+"\n\n"));
            }
            previous=end;at=cut;
        }
        return text;
    }
}
