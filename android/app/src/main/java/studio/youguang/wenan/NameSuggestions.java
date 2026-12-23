package studio.youguang.wenan;

import java.util.*;
import java.util.regex.*;

/** Compose extra suggestions locally when a model returns duplicate names.
 * Pronunciations refer only to the given name. Family names can be polyphonic. */
final class NameSuggestions {
    private NameSuggestions() {}
    private static final Pattern FAMILY=Pattern.compile(
        "(?:姓氏|姓(?!名))[为是：:\\s]*([一-鿿]{1,2}?)(?=$|[，,。；;、\\s]|的[男孩女宝]|[男女]孩|[，,]?取名|宝宝|名字)");
    static String family(String text){
        Matcher m=FAMILY.matcher(text);
        return m.find()?m.group(1):"";
    }
    // One preferred reading for this sense, with a same-sound character for comparison.
    private static final class Word {
        final String c,reading,sense,echo,theme;
        Word(String spec,String theme){
            String[] parts=spec.split("/");
            c=parts[0];reading=parts[1];sense=parts[2];echo=parts[3];this.theme=theme;
        }
    }
    private static final List<Word> words=new ArrayList<>();
    private static void group(String theme,String terms){
        for(String word:terms.split(" "))words.add(new Word(word,theme));
    }
    static {
        group("山峰岩岭高远沉稳坚毅自然",
            "山/shān/山岳稳重/杉 岩/yán/岩石坚实/言 峰/fēng/高峰挺立/风 岳/yuè/山岳巍然/月 岑/cén/静谧山岭/涔 岚/lán/山间雾气/蓝 " +
            "峻/jùn/山势高峻/俊 岭/lǐng/层峦相接/领 远/yuǎn/目光长远/远 屿/yǔ/水中小岛/宇 崇/chóng/山高志远/重 峥/zhēng/山势峥嵘/征");
        group("水海河湖江泉雨清流自然开阔",
            "川/chuān/江河奔流/穿 江/jiāng/大江开阔/姜 泽/zé/润泽万物/则 清/qīng/清澈澄明/青 澄/chéng/澄澈明净/成 溪/xī/清溪流淌/西 " +
            "海/hǎi/海纳百川/海 泉/quán/清泉涌出/全 汐/xī/暮潮有信/希 沐/mù/雨露润泽/木 潇/xiāo/潇洒自在/萧 源/yuán/水流之始/原 " +
            "涵/hán/包容有度/寒 澜/lán/波澜壮阔/兰 渊/yuān/深水沉静/鸢 浩/hào/水势浩大/皓 沅/yuán/沅江清长/元 洵/xún/诚实守信/寻 泓/hóng/深广清水/宏 湛/zhàn/水深而清/站 洲/zhōu/水中陆地/舟");
        group("天星日月光晨明朗温暖朝阳秋冬",
            "星/xīng/星光明亮/兴 云/yún/云舒自在/匀 霁/jì/雨过天晴/记 晨/chén/清晨初光/辰 晓/xiǎo/天色初明/小 阳/yáng/温暖开朗/扬 " +
            "晖/huī/日光和暖/辉 曦/xī/清晨阳光/希 朗/lǎng/明朗豁达/朗 昕/xīn/晨光初现/心 月/yuè/明月清辉/悦 晴/qíng/晴空明净/情");
        group("草林木松竹植物花树春夏自然",
            "竹/zhú/竹有高节/逐 松/sōng/青松常绿/崧 桐/tóng/梧桐挺秀/同 森/sēn/林木繁盛/森 芷/zhǐ/芳草清芬/纸 兰/lán/幽兰淡雅/蓝 " +
            "若/ruò/杜若芳香/若 柏/bǎi/松柏坚韧/百 荷/hé/荷花清洁/和 芊/qiān/草木葱郁/千 榆/yú/榆木坚实/余 柳/liǔ/垂柳柔韧/柳");
        group("书文雅才诗古典志学聪慧智慧艺术音乐",
            "书/shū/书卷之气/舒 文/wén/文采与修养/闻 言/yán/言而有信/岩 知/zhī/求知明理/之 思/sī/认真思索/丝 诗/shī/诗意悠远/师 " +
            "墨/mò/笔墨书香/默 笙/shēng/笙音和鸣/生 弦/xián/弦上清音/贤 韵/yùn/音韵和谐/运 砚/yàn/砚台承墨/雁 章/zhāng/文理清晰/张");
        group("平安健康安静温柔清雅宁静从容善良幸福喜乐",
            "宁/níng/安宁平和/凝 安/ān/安稳自在/庵 舒/shū/舒展从容/书 和/hé/心平气和/河 悦/yuè/喜悦开朗/月 欣/xīn/欣欣向荣/新 " +
            "悠/yōu/悠然自得/优 恬/tián/恬静安然/田 怡/yí/和悦愉快/宜 嘉/jiā/美好可嘉/家 康/kāng/安康顺遂/慷 初/chū/不忘本心/出");
        group("志向勇气自由胸怀坚定远行豁达自信",
            "舟/zhōu/轻舟远行/周 恒/héng/坚持长久/衡 毅/yì/意志坚定/意 行/xíng/躬身实践/形 之/zhī/心之所向/知 启/qǐ/开启新程/起 " +
            "谦/qiān/谦虚有礼/千 修/xiū/修身自省/休 承/chéng/承担责任/成 立/lì/独立自持/力 飞/fēi/自由飞翔/非 帆/fān/扬帆前行/翻");
        group("美玉金玉品格珍贵优雅",
            "瑾/jǐn/美玉光泽/锦 瑜/yú/美玉无瑕/余 玥/yuè/珍贵明珠/月 琳/lín/美玉温润/林 珂/kē/白玉清润/科 瑞/ruì/吉祥如意/锐");
    }
    private static int score(Word w,String request,String style,String observed){
        int n=request.contains(w.c)?45:0;
        if(observed.contains(w.c))n+=4;
        for(int i=0;i<w.theme.length();i++)if(request.indexOf(w.theme.charAt(i))>=0)n+=10;
        if(style.equals("女生") && "岚汐清溪曦兰芷若晴诗悦琳珂欣恬悠怡".contains(w.c))n+=3;
        if(style.equals("男生") && "川峰峻远泽江泓渊岩舟浩朗承恒谦毅".contains(w.c))n+=3;
        return n;
    }
    private static void add(Map<String,String> out,String family,Word a,Word b){
        if(family.endsWith(a.c) || b!=null && (a==b || a.reading.equals(b.reading)))return;
        String name=family+a.c+(b==null?"":b.c);
        if(out.containsKey(name))return;
        String reading=a.reading+(b==null?"":" "+b.reading);
        String sense=a.sense+(b==null?"":"，"+b.sense);
        Word last=b==null?a:b;
        String note=last.c.equals(last.echo)?"连姓读一遍，留意方言发音":"「"+last.c+"」与「"+last.echo+"」同音，留意连读";
        out.put(name,name+"（"+(family.isEmpty()?"":"名读 ")+reading+"）｜"+sense+"｜"+note);
    }
    static void complete(Map<String,String> out,String surname,int width,int count,String topic,String style){
        if(out.size()>=count || width<2 || width>3 || width<=surname.length())return;
        String request=FAMILY.matcher(topic).replaceFirst("");
        String observed=String.join("",out.keySet());
        List<Word> sorted=new ArrayList<>(words);
        Collections.rotate(sorted,request.hashCode()%words.size());
        Map<Word,Integer> rank=new HashMap<>();
        for(Word w:words)rank.put(w,score(w,request,style,observed));
        sorted.sort((a,b)->Integer.compare(rank.get(b),rank.get(a)));
        String common="林沈许江周何陈苏叶陆徐简方余程柳顾夏吴唐陶";
        int pool=sorted.size(), offset=Math.floorMod(request.hashCode(),common.length());
        // Cycle the imagery and supporting characters independently so large sets
        // remain varied, instead of changing only the final syllable.
        int focus=0;
        while(focus<pool && rank.get(sorted.get(focus))>=10)focus++;
        if(focus==0)focus=Math.min(pool,24);
        List<Word> companion=new ArrayList<>();
        for(Word w:sorted)if(!sorted.subList(0,focus).contains(w))companion.add(w);
        if(companion.isEmpty())companion.addAll(sorted);
        for(int i=0;i<pool*2 && out.size()<count;i++){
            String family=surname.isEmpty()?String.valueOf(common.charAt((i+offset)%common.length())):surname;
            if(width-family.length()==1){
                add(out,family,sorted.get(i%pool),null);
            }else{
                Word a=sorted.get(i%focus),b=companion.get((i+i/focus)%companion.size());
                add(out,family,i%2==0?a:b,i%2==0?b:a);
            }
        }
    }
}
