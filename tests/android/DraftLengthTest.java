package studio.youguang.wenan;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;

public class DraftLengthTest {
    static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
    public static void main(String[] args) throws Exception {
        String first="图书馆搬走那天，所有人都借回了一本书。";
        String close="原来，书籍从不因搬家而消散，它们只是换了一个地方继续讲述。";
        String story=first+"  \n他们知道，这并非一场简单的搬迁，而是对知识与记忆的一次重新定义。每一页都承载着过往的思索，每一本都见证过无数个清晨与夜晚的阅读时光。有人选择将书页翻至新的篇章，也有人在归还时轻轻抚摸封面，仿佛在确认自己曾拥有的重量。而那些被遗忘的角落，却悄然生长出属于自己的故事。"+close;
        check(story.length()==183,"regression seed");
        String result=DraftLength.condense(story,100);
        check(result.startsWith(first)&&result.endsWith(close),"opening and ending");
        check(result.length()>=78&&result.length()<=122,"100-character request got "+result.length());
        check(result.equals(DraftLength.condense(result,100)),"stable pass");
        check(story.equals(DraftLength.condense(story,160)),"in range");
        check(story.equals(DraftLength.condense(story,800)),"never pad");
        check(story.equals(DraftLength.condense(story,0)),"no target");
        String details="上午 10:20 在教学楼门口集合，共 36 人。";
        String numbered=first+details+story.substring(first.length());
        check(DraftLength.condense(numbered,105).contains(details),"preserve dates and numbers");
        String meeting=first+"我们周五下午三点在馆外集合。"+story.substring(first.length());
        check(DraftLength.condense(meeting,102).contains("周五下午三点"),"preserve Chinese meeting time");
        String quote="她说：“可以坐在这儿吗？我想读完它。别急着熄灯。”";
        String full=first+quote+story.substring(first.length());
        String edited=DraftLength.condense(full,105);
        check(edited.contains(quote)||(!edited.contains("坐在")&&!edited.contains("读完")&&!edited.contains("熄灯")),"unbroken dialogue");
        String noBreak="🎬"+"街边的树影".repeat(38)+"。";
        check(DraftLength.condense(noBreak,50).equals(noBreak),"no arbitrary split");
        String list="1. "+first+"\n2. "+story+"\n3. "+close;
        check(DraftLength.condense(list,110).equals(list),"structured answer");
        System.out.println("Library story "+story.length()+" -> "+result.length()+"; all checks passed");
        for(int i=0;i<args.length;i+=2){
            String raw=Files.readString(Path.of(args[i]),StandardCharsets.UTF_8);
            int goal=Integer.parseInt(args[i+1]);
            String v=DraftLength.condense(raw,goal);
            check(Math.abs(goal-v.length())<=Math.abs(goal-raw.length()),args[i]);
            System.out.println(Path.of(args[i]).getFileName()+" "+raw.length()+" -> "+v.length());
        }
    }
}
