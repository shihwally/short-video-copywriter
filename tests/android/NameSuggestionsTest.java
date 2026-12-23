package studio.youguang.wenan;

import java.util.*;

public class NameSuggestionsTest {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args) {
        String story="姓林，名字里想有山或水的意象";
        String[] families={"林","陈","周","欧阳","上官","秦","魏","邱","朱","王","宋","顾","吴","陆","叶","杨","汪","江","安","张","沈"};
        String[] wishes={"山水","书香诗意","温柔开朗","松竹花草","安静","天空和日月","音乐","清雅","身体健康","古典","海风",""};
        int n=0;
        for(String family:families)for(String style:new String[]{"男生","女生","中性"})for(String topic:wishes){
            for(int size=family.length()+1;size<=3;size++){
                Map<String,String> offers=new LinkedHashMap<>();
                NameSuggestions.complete(offers,family,size,30,"姓"+family+"，"+topic,style);
                check(offers.size()==30,family+topic+size);
                for(Map.Entry<String,String> row:offers.entrySet()){
                    String name=row.getKey(),comment=row.getValue();
                    check(name.startsWith(family)&&name.length()==size&&comment.startsWith(name+"（"),name);
                    check(!name.contains("某")&&!name.contains("null")&&comment.split("｜").length==3,comment);
                    check(comment.indexOf('\n')==-1 && comment.length()<180,comment);
                }
                n++;
            }
        }
        Map<String,String> named=new LinkedHashMap<>();
        named.put("林云洲","林云洲｜模型原文");
        NameSuggestions.complete(named,"林",3,30,story,"男生");
        check(named.get("林云洲").equals("林云洲｜模型原文"),"model row changed");
        check(named.keySet().stream().allMatch(x->x.matches(".*[山川泽江清澄溪海泉汐沐潇涵源澜渊浩沅洵泓湛云洲峰岳峻屿岭岚岩崇岑峥峤远].*")),"topic");
        String before=named.toString();
        NameSuggestions.complete(named,"林",3,30,story,"男生");
        check(before.equals(named.toString()),"idempotence");
        Map<String,String> other=new LinkedHashMap<>();
        NameSuggestions.complete(other,"",2,30,"希望有春天的感觉","女生");
        check(other.size()==30,"no family supplied");
        check(NameSuggestions.family("姓氏：欧阳，想要古风").equals("欧阳"),"family");
        check(NameSuggestions.family("我姓周，希望有秋天的意境").equals("周"),"one character surname");
        check(NameSuggestions.family("姓李的男孩，名字三字").equals("李"),"no punctuation");
        check(NameSuggestions.family("想取个有温暖感觉的名字").isEmpty(),"no surname");
        System.out.println(n+" combinations checked");
        named.values().stream().limit(6).forEach(System.out::println);
    }
}
