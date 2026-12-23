package studio.youguang.wenan;

import android.content.Context;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.text.*;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import org.json.*;
import org.jsoup.Jsoup;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import static studio.youguang.wenan.PhoneIO.*;

final class PhoneDocuments {
    private static String pdf(Context context,File f,Progress p)throws Exception{
        PDFBoxResourceLoader.init(context);
        StringBuilder content=new StringBuilder();
        try(PDDocument doc=PDDocument.load(f,MemoryUsageSetting.setupMixed(20L<<20).setTempDir(context.getCacheDir()));
            ParcelFileDescriptor fd=ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer renderer=new PdfRenderer(fd);PhoneImages images=new PhoneImages()){
            int n=doc.getNumberOfPages();require(n>0&&n<=500,"每次最多读取 500 页 PDF。");
            PDFTextStripper stripper=new PDFTextStripper();stripper.setSortByPosition(true);
            for(int i=0;i<n;i++){
                p.set(10+i*82/n,"读取第 "+(i+1)+" / "+n+" 页");
                stripper.setStartPage(i+1);stripper.setEndPage(i+1);
                String s="";
                try{s=stripper.getText(doc).trim();}catch(IOException ignored){}
                if(s.length()<3||s.contains("\ufffd")){
                    try(PdfRenderer.Page page=renderer.openPage(i)){
                        float scale=Math.min(2.5f,2200f/Math.max(page.getWidth(),page.getHeight()));
                        Bitmap bitmap=Bitmap.createBitmap(Math.max(1,Math.round(page.getWidth()*scale)),
                                Math.max(1,Math.round(page.getHeight()*scale)),Bitmap.Config.ARGB_8888);
                        try{
                            bitmap.eraseColor(Color.WHITE);page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            String alt=images.ocr(bitmap);if(alt.length()>=s.length()||s.contains("\ufffd"))s=alt;
                        }finally{bitmap.recycle();}
                    }
                }
                if(content.length()>0)content.append("\n\n");
                for(int j=0;j<s.length();j++){
                    char ch=s.charAt(j);
                    if(ch>=0x2f00&&ch<=0x2fd5)content.append(java.text.Normalizer.normalize(String.valueOf(ch),java.text.Normalizer.Form.NFKC));
                    else content.append(ch);
                }
                require(content.length()<=200000,"请将文档分成 20 万字以内的片段。");
            }
        }
        return content.toString();
    }
    private static String docx(File f)throws Exception{
        try(ZipFile zip=new ZipFile(f)){
            ZipEntry entry=zip.getEntry("word/document.xml");
            require(entry!=null&&entry.getSize()>=0&&entry.getSize()<=32000000,"Word 正文太大或文件不完整。");
            StringBuilder out=new StringBuilder();
            try(InputStream in=zip.getInputStream(entry)){
                XmlPullParser parser=android.util.Xml.newPullParser();
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true);
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);
                parser.setInput(in,null);
                for(int token=parser.getEventType();token!=XmlPullParser.END_DOCUMENT;token=parser.nextToken()){
                    require(token!=XmlPullParser.DOCDECL,"文档包含不支持的声明。");
                    if(token!=XmlPullParser.START_TAG)continue;
                    switch(parser.getName()){
                        case "t":out.append(parser.nextText());break;
                        case "br":case "cr":case "p":out.append('\n');break;
                        case "tab":out.append('\t');break;
                    }
                    require(out.length()<=200000,"文档超过 20 万字，请分段。");
                }
            }
            return out.toString();
        }
    }
    private static String decode(byte[] raw)throws Exception{
        if(raw.length>1&&((raw[0]==-1&&raw[1]==-2)||(raw[0]==-2&&raw[1]==-1)))return new String(raw,StandardCharsets.UTF_16);
        for(String charset:new String[]{"UTF-8","GB18030","Big5","windows-1252"}){
            try{
                String str=Charset.forName(charset).newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
                return str.startsWith("\ufeff")?str.substring(1):str;
            }catch(CharacterCodingException ignored){}
        }
        throw new Failure("请将文本另存为 UTF-8。");
    }
    private static String rtf(String src)throws Exception{
        Pattern word=Pattern.compile("\\\\([a-zA-Z]+)(-?[0-9]{1,8})? ?|\\\\'([a-fA-F0-9]{2})|\\\\(.)|([{}])|([\\r\\n]+)|(.)");
        Matcher m=word.matcher(src);StringBuilder out=new StringBuilder();
        int uc=1,skip=0;boolean ignore=false;String encoding="windows-1252";
        Deque<int[]> stack=new ArrayDeque<>();ByteArrayOutputStream hexes=new ByteArrayOutputStream();
        while(m.find()){
            if(m.group(3)!=null){if(skip>0)skip--;else if(!ignore)hexes.write(Integer.parseInt(m.group(3),16));continue;}
            if(hexes.size()>0){out.append(hexes.toString(encoding));hexes.reset();}
            String t=m.group(1),symbol=m.group(4),brace=m.group(5);
            if(brace!=null){
                skip=0;
                if(brace.equals("{")){require(stack.size()<256,"RTF 嵌套过深。");stack.push(new int[]{uc,ignore?1:0});}
                else if(!stack.isEmpty()){int[] state=stack.pop();uc=state[0];ignore=state[1]==1;}
            }else if(symbol!=null){
                if(symbol.equals("*"))ignore=true;
                else if(skip>0)skip--;
                else if(!ignore&&"\\{}~".contains(symbol))out.append(symbol.equals("~")?" ":symbol);
            }else if(t!=null){
                if(t.matches("fonttbl|colortbl|stylesheet|info|pict|object|header|footer|fldinst|xmlnstbl|listtable|filetbl"))ignore=true;
                if(ignore)continue;
                int v=m.group(2)==null?0:Integer.parseInt(m.group(2));
                switch(t){
                    case "ansicpg":encoding=v==936?"GB18030":v==950?"Big5":v==65001?"UTF-8":"windows-1252";break;
                    case "par":case "line":out.append('\n');break;
                    case "tab":out.append('\t');break;
                    case "uc":uc=Math.min(16,Math.max(0,v));break;
                    case "u":out.append((char)v);skip=uc;break;
                    case "emdash":out.append("—");break;
                    case "endash":out.append("–");break;
                    case "bullet":out.append("•");break;
                }
            }else if(!ignore&&m.group(7)!=null){if(skip>0)skip--;else out.append(m.group(7));}
            require(out.length()<=200000,"文档超过 20 万字。");
        }
        if(hexes.size()>0)out.append(hexes.toString(encoding));
        return out.toString();
    }
    static Result document(Context context,File file,Progress p)throws Exception{
        String suffix=ext(file.getName());require(file.length()<=150L<<20,"文档最大 150 MB。");
        String data;
        try{
            if(suffix.equals(".pdf"))data=pdf(context,file,p);
            else if(suffix.equals(".docx"))data=docx(file);
            else try(RandomAccessFile in=new RandomAccessFile(file,"r")){
                if(suffix.equals(".doc")&&file.length()>=512&&in.readInt()==0xd0cf11e0)data=new LegacyWord(in).text();
                else{
                    require(file.length()<=8000000,"请拆分文本文件后再试。");
                    in.seek(0);byte[] bytes=new byte[(int)in.length()];in.readFully(bytes);data=decode(bytes);
                    if(data.startsWith("{\\rtf"))data=rtf(data);
                    else if(suffix.equals(".doc")&&data.contains("<"))data=Jsoup.parse(data).body().wholeText();
                    else require(data.indexOf(0)<0,"文件看起来是二进制数据，请确认格式。");
                }
            }
        }catch(Failure ex){throw ex;}
        catch(Exception e){throw new Failure("文档受保护、损坏或无法读取，请另存为 DOCX、PDF 或 TXT。");}
        data=data.replace("\r\n","\n").replace('\r','\n').replaceAll("[\\x00-\\x08\\x0b-\\x1f]","").trim();
        require(!data.isEmpty(),"文档里没有读到文字。");
        return new Result(input(data,200000));
    }
    static void export(JSONObject item,String fmt,OutputStream out)throws Exception{
        String text=item.getString("content");
        if(fmt.equals("txt")){out.write(utf("\ufeff"+text));return;}
        if(fmt.equals("docx")){wordExport(text,out);return;}
        require(fmt.equals("pdf"),"不支持此导出格式。");
        PdfDocument pdf=new PdfDocument();
        try{
            TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);paint.setTextSize(13.5f);paint.setColor(Color.rgb(26,42,45));
            StaticLayout layout=StaticLayout.Builder.obtain(text,0,text.length(),paint,495).setIncludePad(false)
                    .setLineSpacing(4f,1.16f).build();
            int line=0,page=0;
            while(line<layout.getLineCount()){
                int start=layout.getLineTop(line),end=line+1;
                while(end<layout.getLineCount()&&layout.getLineBottom(end)-start<=740)end++;
                PdfDocument.Page sheet=pdf.startPage(new PdfDocument.PageInfo.Builder(595,842,++page).create());
                Canvas canvas=sheet.getCanvas();canvas.save();canvas.translate(50,46-start);
                canvas.clipRect(0,start,495,layout.getLineBottom(end-1));layout.draw(canvas);canvas.restore();
                Paint label=new Paint(Paint.ANTI_ALIAS_FLAG);label.setColor(0xff668080);label.setTextSize(10);
                canvas.drawText(Integer.toString(page),286,818,label);pdf.finishPage(sheet);line=end;
            }
            pdf.writeTo(out);
        }finally{pdf.close();}
    }
    private static void entry(ZipOutputStream z,String key,String value)throws IOException{
        z.putNextEntry(new ZipEntry(key));z.write(utf(value));z.closeEntry();
    }
    private static void wordExport(String text,OutputStream out)throws Exception{
        try(ZipOutputStream z=new ZipOutputStream(new FilterOutputStream(out){@Override public void close()throws IOException{flush();}})){
            entry(z,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"+
                    "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"+
                    "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" "+
                    "ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
            entry(z,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"+
                    "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
            StringBuilder doc=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>");
            for(String line:text.replace("\r","").split("\n",-1))doc.append("<w:p><w:r><w:t xml:space=\"preserve\">")
                    .append(line.replaceAll("[\\x00-\\x08\\x0b-\\x1f]","").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;"))
                    .append("</w:t></w:r></w:p>");
            entry(z,"word/document.xml",doc.append("<w:sectPr/></w:body></w:document>").toString());
        }
    }
}
