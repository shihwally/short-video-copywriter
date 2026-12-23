package studio.youguang.wenan;

import org.json.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Phone generation uses the same field names, ranges, examples and individual task directives as the desktop. */
final class PhoneWriter {
    private final PhoneModels models;
    private final JSONObject rules;
    private final Progress progress;
    private final boolean enhanced;
    private final String base,system;
    private final Pattern facts;
    private final int threads=Math.min(4,Math.max(2,Runtime.getRuntime().availableProcessors()-1));
    PhoneWriter(PhoneModels db,Progress p) {
        models=db;rules=db.rules;progress=p;enhanced=db.plus();
        facts=Pattern.compile(rules.optString("facts"));
        base=rules.optString("base");system=rules.optString("system");
    }
    String engine(){return enhanced?"手机 4B":"手机 2B";}
    String chat(String role,String prompt,byte[] image,int budget,float temp)throws Exception{
        require(prompt.length()+role.length()<=14500,"单次输入太长，请分段提交。");
        File weights=models.weights(false,enhanced,progress);
        String eye=image==null?"":models.weights(true,enhanced,progress).getPath();
        progress.set(20,engine()+(image==null?" 正在创作":" 正在看图"));
        try{
            byte[] result=OnDeviceModel.predict(utf(weights.getPath()),utf(eye),utf(role),utf(prompt),image,budget,temp,threads,16384);
            String answer=new String(result,StandardCharsets.UTF_8).replaceFirst("(?s)^\\s*<think>.*?</think>\\s*","").trim();
            require(!answer.isEmpty()&&!answer.contains("<think>"),"没有生成完整内容，请调整输入后重试。");
            return answer;
        }catch(IllegalStateException e){
            switch(String.valueOf(e.getMessage())){
                case "cancelled":throw new Failure("已取消。");
                case "context":throw new Failure("手机模型一次无法处理这么长的材料，请分段输入。");
                case "truncated":throw new Failure("本次输出过长，未取得完整稿件。");
                case "weights":case "projector":throw new Failure("未能加载手机模型，请确认离线包安装完整。");
                case "memory":throw new Failure("可用内存不足，请关闭其他应用后再试。");
                default:throw new Failure("手机模型处理失败，请缩短输入或更换图片。");
            }
        }
    }
    static final class Form {
        String prompt,key,body,tone,title;int goal;
        final Map<String,String> fields=new LinkedHashMap<>();
        int budget(){return goal==0?2300:Math.min(4000,Math.max(1200,2*goal+250));}
    }
    static Form validate(PhoneModels models,JSONObject data)throws Exception{
        Form out=new Form();
        out.key=data.optString("key");out.tone=clip(data.optString("tone").trim(),380);
        JSONObject form=models.forms.get(out.key),values=data.optJSONObject("fields");
        require(form!=null&&values!=null,"请选择创作工具。");out.title=form.getString("title");
        JSONArray fields=form.getJSONArray("fields");
        List<String> bodies=new ArrayList<>(),args=new ArrayList<>();
        HashSet<String> allowed=new HashSet<>();
        for(int i=0;i<fields.length();i++){
            JSONObject f=fields.getJSONObject(i);String name=f.getString("name"),type=f.getString("type");
            allowed.add(name);
            String v=values.optString(name,"").trim();
            if(type.equals("choice")){
                JSONArray opts=f.getJSONArray("options");
                if(v.isEmpty())v=opts.getString(0);
                require(!v.equals("自定义")&&(has(opts,v)||(has(opts,"自定义")&&v.codePointCount(0,v.length())<=f.optInt("customMax",20))),"请检查"+name);
            }else if(type.equals("number")&&!v.isEmpty()){
                boolean decimal=name.contains("体重")||name.contains("身高");
                require(v.matches(decimal?"[0-9]{1,4}(\\.[0-9]{1,2})?":"[0-9]{1,4}")&&
                        Double.parseDouble(v)>0&&Double.parseDouble(v)<=f.getDouble("limit"),name+"超出范围，请检查。");
                if(name.contains("字数"))out.goal=Integer.parseInt(v);
            }else{
                if(type.equals("body")){require(!v.isEmpty(),"请填写"+name);bodies.add(v);}
                require(v.codePointCount(0,v.length())<=f.getInt("limit"),name+"超出上限，请分段。");
            }
            if(!v.isEmpty()){out.fields.put(name,v);args.add(name+"："+v);}
        }
        for(Iterator<String> it=values.keys();it.hasNext();)require(allowed.contains(it.next()),"表单包含未知字段。");
        out.body=String.join("\n",bodies);
        out.prompt="创作任务："+out.title+"\n"+models.rules.getJSONObject("tasks").getString(out.key)+"\n输入材料与要求\n"+String.join("\n",args);
        if(out.goal>0)out.prompt+="\n正文约 "+out.goal+" 字，严格遵循指定篇幅，不要解释字数。"+
                (out.goal>=850?"请写约 "+Math.round(out.goal/220f)+" 个自然段，每段 200 至 250 字，前后衔接。":"");
        if(!out.tone.isEmpty())out.prompt+="\n附加编辑偏好："+out.tone;
        return out;
    }
    private static boolean any(String v,String... keys){return Arrays.asList(keys).contains(v);}
    private static Set<String> collect(Pattern regex,String s){
        Set<String> all=new LinkedHashSet<>();Matcher m=regex.matcher(s.replace("星期","周").replace("礼拜","周"));
        while(m.find())all.add(m.group());return all;
    }
    private String outline(Form form){
        List<String> now=new ArrayList<>(),plans=new ArrayList<>();
        for(String v:form.body.split("[，,；;。\\n]+")){
            v=v.trim();if(v.isEmpty())continue;
            if(v.matches("^(拟|计划|将|准备|预计|下一步|下周|下月|下季度|明年|后续|待).*"))plans.add(v);
            else now.add(v);
        }
        String template=rules.optJSONObject("recovery").optString(form.key);
        if(template.isEmpty())return form.body;
        String past=now.isEmpty()?"现有材料只说明了后续计划，完成情况仍待核实。":String.join("。\n",now)+"。";
        String future=plans.isEmpty()?"建议先确认尚待跟进的问题，与相关人员商定分工和复核时间。":String.join("。\n",plans)+"。";
        String title=form.fields.getOrDefault("类型",form.title);
        return template.replace("{title}",title.isEmpty()?form.title:title)
                .replace("{past}",past).replace("{future}",future).replace("{source}",form.body.trim().replaceFirst("。+$","")+"。");
    }
    static String formulaResult(String answer){
        Matcher m=Pattern.compile("(?im)^[ `*]*=\\s*AVERAGEIF\\s*\\(\\s*(\\$?[A-Z]{1,3}\\$?\\d{1,7}:\\$?[A-Z]{1,3}\\$?\\d{1,7})\\s*[,;]\\s*(\"[^\"\\r\\n]*\")\\s*\\)[ `*]*$").matcher(answer);
        if(!m.find())return answer;
        return "=AVERAGEIF("+m.group(1)+","+m.group(2)+")\n\n引用范围为 "+m.group(1)+"，筛选条件为 "+m.group(2)+"。没有符合条件的数值时，Excel 会返回 #DIV/0!。";
    }
    private String checkFacts(Form f,String answer)throws Exception{
        String s=f.body.trim();
        Set<String> known=collect(facts,s);
        for(int i=0;i<2;i++){
            String clean=answer.replaceAll("(?m)^\\s*\\**(?:第?\\d{1,2}[、.)．]|[（(]\\d{1,2}[)）])\\s*","");
            Set<String> extra=collect(facts,clean);extra.removeAll(known);
            Set<String> missing=new LinkedHashSet<>(known);missing.removeAll(collect(facts,clean));
            boolean drop=!missing.isEmpty()&&s.length()<=240;
            boolean duplicateDate=false;
            if(any(f.key,"article_main","summary")&&s.length()<=240){
                for(String word:known){
                    if(word.matches("周[一二三四五六日天末]")&&clean.split(word,-1).length>s.split(word,-1).length)duplicateDate=true;
                }
            }
            if(f.key.equals("annual_summary")&&(answer.length()<80||!answer.matches("(?s).*(谢|致敬).*"))){
                drop=true;extra.add("省略了开场、感谢和新年寄语");
            }
            if(f.key.equals("resume_opt")&&answer.contains("待确认")&&!s.contains("待确认")){
                drop=true;extra.add("占位符或材料没有提及的经历");
            }
            if(extra.isEmpty()&&!drop&&!duplicateDate)break;
            if(i==0){
                answer=chat(system,f.prompt+"\n严格核对。必须保留材料中的日期、数字及时间，不许增加时间、原因、统计或未给出的细节。"+
                    "\n每个时段只在对应事项上写一次。原文事实："+String.join("、",known)+"\n请删掉没有依据的内容："+String.join("、",extra),null,f.budget(),.02f);
            }else{
                String source=s.replaceFirst("[。]+$","")+"。";
                switch(f.key){
                    case "resume_opt":answer=s.replaceFirst("^担任(?=.{1,25}[，,])","").replaceFirst("。+$","")+"。";break;
                    case "notice_tell":answer="公告\n\n"+source+"请提前做好安排，感谢理解。\n\n[发布单位]\n[发布日期]";break;
                    case "notification":answer="通知\n\n"+source+"请大家留意，有疑问请联系[联系人]。\n\n[发布人]\n[日期]";break;
                    case "meeting_min":answer="会议纪要\n\n会议决定\n"+source+"\n\n行动项\n"+PhoneText.summary(s,3);break;
                    case "article_main":answer="内容提要\n"+PhoneText.summary(s,2)+(s.length()>150?"\n\n关键事实\n"+PhoneText.summary(s,5):"");break;
                    case "summary":answer=PhoneText.summary(s,Math.min(4,Math.max(1,s.length()/160)));break;
                    default:answer=outline(f);
                }
            }
        }
        if(f.key.equals("notice_tell")){
            for(String issuer:new String[]{"物业管理处","物业管理公司","物业服务中心","居委会","业主委员会","社区管理处","行政部"})
                if(!s.contains(issuer))answer=answer.replace(issuer,"[发布单位]");
        }
        if(f.key.equals("resume_opt")&&!s.contains("待确认")){
            answer=answer.replaceAll("(?m)^.*?\\[待确认\\].*$","").trim();
            if(answer.isEmpty())answer=s;
        }
        if(any(f.key,"news_making","network_hotspots")){
            answer=answer.replaceAll("(?m)^\\s*(?:[#*]+\\s*)?(?:新闻标题|标题|导语|正文)[：:]\\s*","")
                    .replaceAll("(?m)^.*?(?:待确认|待核实|待补充|未提供|时间待定).*?$","").trim();
            String brief=s.replaceFirst("[，,]素材仅含[^。]+$","").replaceFirst("[。]+$","")+"。";
            if(f.key.equals("network_hotspots")){
                if(answer.isEmpty()||answer.equals(s))answer=brief;
                if(!answer.contains("？")&&!answer.contains("?"))answer+="\n这件事会改变你的日常安排吗？你最想了解哪一点？";
            }else{
                String[] blocks=answer.split("\\n+",2);
                String headline=blocks[0].replaceAll("^[#* ]+|[。* ]+$","").trim();
                String article=blocks.length>1?blocks[1].trim():brief;
                if(article.length()<s.length()*.6||!collect(facts,article).containsAll(known))article=brief;
                if(headline.length()<3||headline.length()>48||headline.equals(article.replaceFirst("。$",""))){
                    headline=clip(s.split("[，,。；;\\n]",2)[0],38);
                    if(headline.equals(article.replaceFirst("。$","")))headline="消息速递｜"+headline;
                }
                answer=headline+"\n\n"+article;
            }
        }
        return answer.isEmpty()?s:answer;
    }
    private String candidates(Form f)throws Exception{
        boolean names=f.key.equals("give_name");
        String type=names?"组数":"生成数量";
        int count=Integer.parseInt(f.fields.getOrDefault(type,"3"));
        String family=names?NameSuggestions.family(f.body):"",width=f.fields.getOrDefault("字数","2");
        boolean standard=names&&width.matches("[23]");
        int length=standard?Integer.parseInt(width):0;
        require(!standard||family.length()<length,"姓名总字数应多于姓氏字数，复姓可选三字。");
        Map<String,String> lines=new LinkedHashMap<>();
        // Large sets often collapse to the same names on the mobile model.
        // Keep its distinct proposals, then vary meaningful characters locally.
        int attempts=standard?Math.min(3,1+(count+5)/6):(count+5)/6+6;
        for(int round=0;round<attempts&&lines.size()<count;round++){
            int n=Math.min(6,count-lines.size());
            String prompt=f.prompt.replaceAll(type+"：\\d+",type+"："+n)+"\n严格返回 "+n+" 行，从 1. 开始编号，每行一个成品，无前后说明。";
            if(!lines.isEmpty())prompt+="\n避开已有候选："+String.join("、",lines.keySet());
            if(names)prompt+="\n格式为姓名（拼音）｜寓意｜谐音提醒。必须以姓名开头。每个姓名连姓共"+width+"字。"+
                    (!family.isEmpty()?"每项均姓"+family+"，不要在姓名前写其他文字。":"");
            if(standard&&!family.isEmpty())prompt+="\n姓名格式为"+family+(length-family.length()==1?"某":"某某")+"，请用合适汉字替换某。";
            String answer;
            try{answer=chat(base,prompt,null,Math.max(560,160*n),.46f+.04f*Math.min(round,9));}
            catch(Failure e){
                if(standard&&e.getMessage().matches(".*(过长|没有生成完整内容).*"))continue;
                throw e;
            }
            for(String row:answer.split("\\n+")){
                String line=row.trim().replace("**","").replaceFirst("^\\s*[-*•]?\\s*(?:\\d{1,2}[、.．)\\s])?\\s*","").trim();
                if(line.isEmpty()||line.length()>180)continue;
                String identity=line.replaceAll("[^\\p{L}\\p{N}]","").toLowerCase(Locale.ROOT);
                if(names){
                    Matcher m=Pattern.compile("^(?:姓名[：:]?\\s*)?[「【“《]?\\s*([一-鿿·]{2,10})").matcher(line);
                    if(!m.find())continue;
                    identity=m.group(1);
                    if(!identity.startsWith(family)||identity.contains("某")||standard&&identity.length()!=length)continue;
                    // Start the saved row at the name even when the model adds "姓名：" or markup.
                    line=identity+line.substring(m.end(1)).replaceFirst("^[」】”》]","");
                }else if(line.endsWith("：")||line.startsWith("以下是"))continue;
                if(!identity.isEmpty())lines.putIfAbsent(identity,line);
                if(lines.size()==count)break;
            }
        }
        if(standard&&lines.size()<count){
            progress.set(90,"正在核对姓名的字数、读音和重复项");
            NameSuggestions.complete(lines,family,length,count,f.body,f.fields.getOrDefault("性别",""));
        }
        require(lines.size()==count,"候选条目不足，请换一组关键词重试。");
        StringBuilder result=new StringBuilder();int i=1;
        for(String v:lines.values())result.append(i++).append(". ").append(v).append('\n');
        return result.toString().trim();
    }
    private String expandMiddle(Form f,String text)throws Exception{
        for(double fraction:new double[]{.56,.32,.72,.45}){
            int need=f.goal-text.length();if(need<=f.goal*.13)break;
            int at=-1;double best=text.length();
            Matcher stop=Pattern.compile("[。！？!?\\n][”」』】）]?|(?<=\\w)\\.(?=\\s)").matcher(text);
            while(stop.find()){
                int p=stop.end();if(p<=text.length()*.12||p>=text.length()*.88)continue;
                double diff=Math.abs(p-text.length()*fraction);
                if(diff<best){at=p;best=diff;}
            }
            if(at<0)break;
            String before=text.substring(0,at).trim(),after=text.substring(at).trim();
            String bridge="在现有文稿的指定位置补一段正文，保持叙事视角和语气。只写需插入的段落，不要复述两侧的句子，不要加标题、序号、导语或结局。沿用已有信息，不添加人名、数据或事实。\n原任务\n"+
                    clip(f.prompt,2200)+"\n上文末尾\n"+before.substring(Math.max(0,before.length()-550))+"\n接续下文\n"+clip(after,400)+
                    "\n写出这两段之间的具体经过，约 "+Math.min(need,650)+" 字。只输出补写的正文。";
            String extra;
            try{extra=chat(base,bridge,null,Math.min(1800,2*need+380),.42f);}
            catch(Failure e){if(!e.getMessage().contains("过长"))throw e;continue;}
            if(extra.isEmpty()||text.contains(extra)||extra.matches("(?s)^(以下是|补写|插入位置|上文|下文).*"))continue;
            if((before.length()>36&&extra.contains(before.substring(before.length()-36)))||
                    (after.length()>36&&extra.contains(after.substring(0,36))))continue;
            if(extra.length()>need+f.goal*.14){
                Matcher ends=Pattern.compile("[。！？!?][”」』】）]?").matcher(extra);int cut=-1;
                while(ends.find()&&ends.end()<=need+f.goal*.12){
                    if(cut<0||Math.abs(need-ends.end())<Math.abs(need-cut))cut=ends.end();
                }
                if(cut<0)continue;
                extra=extra.substring(0,cut);
            }
            String candidate=before+"\n\n"+extra+"\n\n"+after;
            if(Math.abs(f.goal-candidate.length())<need)text=candidate;
        }
        return text;
    }
    private String fitLength(Form f,String answer)throws Exception{
        if(f.goal<20)return answer;
        if(f.goal>=850&&answer.length()<f.goal*.8)answer=expandMiddle(f,answer);
        for(int i=0;i<2;i++){
            int before=answer.length();
            if(Math.abs(f.goal-before)<=Math.max(12,f.goal*.22))break;
            String instruction=f.goal>before?"丰富中间细节、动作或情节，避免重复。":"删除冗词、空泛评价和次要铺垫。";
            String edit=f.prompt+"\n初稿如下\n"+answer+"\n初稿共 "+before+" 字。"+instruction+"只交付修订后的完整成品，目标 "+f.goal+" 字。";
            if(edit.length()>12500)break;
            String v=chat(base,edit,null,f.budget(),.34f);
            if(Math.abs(v.length()-f.goal)<Math.abs(before-f.goal))answer=v;
        }
        if(f.goal>=850&&answer.length()<f.goal*.8)answer=expandMiddle(f,answer);
        return DraftLength.condense(answer,f.goal);
    }
    Result create(JSONObject data)throws Exception{
        Form f=validate(models,data);
        String k=f.key,answer;
        boolean careful=has(rules.optJSONArray("careful"),k);
        if(k.equals("translate")&&f.tone.isEmpty()){
            String language=f.fields.getOrDefault("语言","中文");
            switch(language){
                case "中文":language="简体中文";break;
                case "英文":language="英语";break;
                case "韩文":language="韩语";break;
                case "俄罗斯语":language="俄语";break;
            }
            return transform("translate",f.body,obj("source","自动识别","target",language));
        }
        if(any(k,"rewrites","rewrites_wenan"))return transform("rewrite",f.body,obj("style",f.tone.isEmpty()?"自然":f.tone,
                "mode",k.equals("rewrites_wenan")?"advanced":"basic"));
        if(any(k,"give_name","wananchi_title"))answer=candidates(f);
        else{
            if(has(rules.optJSONArray("work"),k))f.prompt+="\n没有日期就省略日期。把明确完成的事项和未来计划分开。未写明结果的事项不得写成已完成或已验证。";
            if(careful)f.prompt+="\n只使用明确的事实，逐字保留日期、星期、时间、数字和单位。不添加原因、采访、业绩、地名或推断。未给出信息省略或写[待确认]。";
            if(any(k,"network_hotspots","news_making"))f.prompt+="\n直接写可发布的成稿，省略未知信息和说明，不写待确认。";
            if(k.equals("news_making"))f.prompt+="\n首行写事件标题。空一行，另起一段写完整消息正文。";
            if(k.equals("notice_tell"))f.prompt+="\n没有给出落款就写[发布单位]和[发布日期]。";
            if(any(k,"resume_opt","polishing","article_main","summary"))f.prompt+="\n只压缩或润色，省略未知内容，不加占位或评论。";
            answer="";
            for(int attempt=0;attempt<2;attempt++){
                try{
                    answer=chat(careful?system:base,f.prompt,null,f.budget(),attempt>0||careful||any(k,"excel","translate")?.12f:.5f);
                    if(k.equals("polishing")&&answer.trim().equals(f.body.trim())){
                        String revision=chat(system,f.prompt+"\n调整句式或删去多余的字词，让原意更清楚。边界和事实要保留。",null,f.budget(),.25f);
                        if(numbers(revision).equals(numbers(f.body))&&revision.length()<=Math.max(32,f.body.length()*1.4))answer=revision;
                    }
                    if(f.goal>0)answer=fitLength(f,answer);
                    if(has(rules.optJSONArray("reports"),k))answer=checkFacts(f,answer);
                    if(k.equals("excel"))answer=formulaResult(answer);
                    Map<String,Integer> lines=new HashMap<>();
                    for(String s:answer.split("\n"))if(s.trim().length()>=20)
                        require(lines.merge(s.trim(),1,Integer::sum)<3,"稿件包含重复，请调整描述。");
                    break;
                }catch(Failure ex){
                    if(attempt>0||!ex.getMessage().matches(".*(过长|重复|完整内容).*"))throw ex;
                    f.prompt+="\n重新创作，精简语言，省去空洞和重复细节，直接交付完整作品。";
                }
            }
        }
        return new Result(input(answer,200000),obj("ai",true,"model",engine()));
    }
    private static List<String> numbers(String s){
        Matcher m=Pattern.compile("[0-9]+(?:[.][0-9]+)?%?").matcher(s);List<String> nums=new ArrayList<>();
        while(m.find())nums.add(m.group());Collections.sort(nums);return nums;
    }
    Result transform(String kind,String text,JSONObject options)throws Exception{
        text=input(text,40000);
        if(kind.equals("translate"))return new PhoneTranslator(models,this,progress).run(text,options);
        String directive=
                (options.optString("mode").equals("advanced")?"重要事实提前，换一个开场，调整句子顺序。":"逐句润色，调整措辞，信息顺序不变。")+
                        "风格为"+clip(options.optString("style","自然"),50)+"。只改写已有事实，保留姓名、地点、数字、限定、署名和引文。不得添加推测、原因、感受、承诺、号召。";
        List<String> chunks=split(text,1650),result=new ArrayList<>();int i=0;
        for(String s:chunks){
            progress.set(15+70*i/chunks.size(),"正在处理第 "+(++i)+" / "+chunks.size()+" 段");
            String prompt=directive+"\n原文如下\n"+s;
            for(int attempt=0;;attempt++){
                String a=chat(system,prompt,null,4096,attempt==0?.32f:.12f);
                if(numbers(a).equals(numbers(s))&&a.length()>=s.length()*.48&&a.length()<=Math.max(28,s.length()*1.65)){
                    result.add(a);break;
                }
                require(attempt<2,"改写后数字或篇幅变化过大，请分成较短段落重试。");
                prompt+="\n逐句核对，成稿约"+s.length()+"字。阿拉伯数字、百分号都要原样保留，不添加序号。";
            }
        }
        return new Result(String.join("\n",result),obj("ai",true,"model",engine()));
    }
}
