package studio.youguang.wenan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.regex.Pattern;

/** Last resort after the two editorial passes. Remove at most one run of whole
 * middle sentences. Keep the lead, the ending and the order of the draft. */
final class DraftLength {
    private DraftLength() {}
    private static final Pattern STRUCTURED=Pattern.compile(
            "(?m)^[\\t ]*(?:[#>|•\\-*]|(?:[0-9]+|[一二三四五六七八九十]+)[.、)）]|【|第[一二三四五六七八九十0-9]+[条步章节])");
    private static final Pattern TIME=Pattern.compile(
            "(?:[〇零一二三四五六七八九十百千万两]+[年月日号点时分秒岁]|(?:周|星期|礼拜)[一二三四五六日天])");
    private static final String LEFT="“‘「『《（([【";
    private static final String RIGHT="”’」』》）)]】";

    static String condense(String text,int goal){
        int size=text.length();
        if(goal<20 || size<=goal+Math.max(12,goal*.22) || STRUCTURED.matcher(text).find())return text;
        ArrayList<Integer> cuts=new ArrayList<>();
        ArrayDeque<Character> closing=new ArrayDeque<>();
        boolean stop=false;
        for(int i=0;i<size;i++){
            char c=text.charAt(i);
            int open=LEFT.indexOf(c);
            if(open>=0)closing.push(RIGHT.charAt(open));
            else if(c=='"'){
                if(!closing.isEmpty() && closing.peek()==c)closing.pop();
                else closing.push(c);
            }else if(RIGHT.indexOf(c)>=0){
                if(closing.isEmpty() || closing.pop()!=c)return text;
            }
            boolean punctuation="。！？!?…".indexOf(c)>=0 || (c=='.' && i+1<size && Character.isWhitespace(text.charAt(i+1)));
            if(punctuation)stop=true;
            else if(RIGHT.indexOf(c)<0 && c!='"')stop=false;
            if(stop && closing.isEmpty() && i+1<size && "。！？!?…".indexOf(text.charAt(i+1))<0)cuts.add(i+1);
        }
        if(!closing.isEmpty() || cuts.size()<2)return text;
        int best=size-goal,from=-1,to=-1;
        // Only consider removals that reduce the length error. Do not discard
        // a quantity, date or numbered reference to meet a cosmetic target.
        for(int a=0;a+1<cuts.size();a++){
            int left=cuts.get(a),last=left;
            java.util.regex.Matcher times=TIME.matcher(text);
            int until=times.find(left)?times.start():size;
            for(int b=a+1;b<cuts.size();b++){
                int right=cuts.get(b);
                if(right>until)break;
                while(last<right && !Character.isDigit(text.charAt(last)))last++;
                if(last<right)break;
                int length=size-right+left;
                if(length<goal-Math.max(8,goal*.2))break;
                // Prefer keeping the second sentence which often introduces the subject.
                int score=Math.abs(length-goal)+(a==0 && cuts.size()>2?Math.min(14,goal/10):0);
                if(score<best){
                    best=score;
                    from=left;
                    to=right;
                }
                if(length<=goal)break;
            }
        }
        if(from<0)return text;
        return text.substring(0,from)+text.substring(to);
    }
}
