'use strict';
/* Local text-only migration shared by the workstation and the administrator. */
const migration=(()=>{
  let pendingRows=[],sending=false;
  function groups(rows){
    const encoder=new TextEncoder(),result=[];
    let group=[],bytes=2;
    for(const row of rows){
      const size=encoder.encode(JSON.stringify(row)).byteLength+1;
      if(size+2>1550000)throw new Error('单篇文案太大，请将正文分成多篇。');
      if(group.length===500||bytes+size>1550000){
        result.push(group);group=[];bytes=2
      }
      group.push(row);bytes+=size
    }
    if(group.length)result.push(group);
    return result
  }
  function csv(text,delimiter=','){
    const rows=[],row=[];let value='',quoted=false;
    for(let i=0;i<text.length;i++){
      const c=text[i];
      if(c==='"'){
        if(quoted&&text[i+1]==='"'){value+='"';i++}
        else quoted=!quoted;
      }else if(quoted)value+=c;
      else if(c===delimiter){row.push(value);value=''}
      else if(c==='\n'||c==='\r'){
        if(c==='\r'&&text[i+1]==='\n')i++;
        row.push(value);value='';
        if(row.some(s=>s.trim()))rows.push(row.splice(0));else row.length=0
      }else value+=c
    }
    if(quoted)throw new Error('CSV 的双引号没有成对出现。');
    row.push(value);if(row.some(s=>s.trim()))rows.push(row);
    const cols=(rows.shift()||[]).map(t=>t.trim().toLowerCase());
    const title=cols.findIndex(t=>['标题','title','名称','name'].includes(t));
    const body=cols.findIndex(t=>['正文','内容','body','content','text','文案'].includes(t));
    const cat=cols.findIndex(t=>['分类','category','类别','类型'].includes(t));
    if(title<0||body<0)throw new Error('CSV 第一行需有「标题」和「正文」列，可加「分类」列。');
    return rows.map((r,i)=>{
      if(r.length!==cols.length)throw new Error('CSV 第 '+(i+2)+' 行列数不同。含英文逗号或换行的字段请用双引号包围。');
      return {title:r[title],body:r[body],category:r[cat]}
    })
  }
  function parse(text,name){
    text=text.replace(/^\ufeff/,'').replace(/\r\n?/g,'\n');
    if(/\.(csv|tsv)$/i.test(name))return csv(text,/\.tsv$/i.test(name)?'\t':',');
    if(/\.json$/i.test(name)){
      let data;
      try{data=JSON.parse(text)}catch{throw new Error('JSON 无法读取，请检查文件。')}
      const rows=Array.isArray(data)?data:data?.items;
      if(!Array.isArray(rows))throw new Error('JSON 需为记录数组，或带有 items 的导出文件。');
      return rows.map(x=>({title:x?.title||x?.标题||x?.name,body:x?.body||x?.content||x?.text||x?.正文||x?.内容,category:x?.category||x?.分类,favorite:x?.favorite}))
    }
    if(!/\.(txt|md)$/i.test(name))throw new Error('支持 CSV、TSV、JSON、TXT 和 Markdown。');
    const base=name.replace(/\.[^.]+$/,'');
    return text.split(/\n---+\n/g).map((part,i)=>({title:base+(i?' · '+(i+1):''),body:part.trim(),category:'导入素材'})).filter(r=>r.body)
  }
  async function prepare(files,material){
    if(sending)throw new Error('上一批还在导入，请稍候。');
    pendingRows=[];
    if(files.reduce((n,f)=>n+f.size,0)>16*1024*1024)throw new Error('一次最多读取 16 MB，请分批导入。');
    const batch=[];let bytes=0;
    for(const file of files){
      let text;
      const buf=await file.arrayBuffer();
      bytes+=buf.byteLength;
      if(bytes>16*1024*1024)throw new Error('一次最多读取 16 MB，请分批导入。');
      try{
        const byte=new Uint8Array(buf,0,Math.min(buf.byteLength,2));
        const enc=byte[0]===255&&byte[1]===254?'utf-16le':byte[0]===254&&byte[1]===255?'utf-16be':'utf-8';
        text=new TextDecoder(enc,{fatal:true}).decode(buf)
      }catch{text=new TextDecoder('gb18030',{fatal:true}).decode(buf)}
      const portion=parse(text,file.name);
      for(const row of portion)batch.push(row)
    }
    if(!batch.length)throw new Error('文件里没有可以导入的记录。');
    const clean=batch.map((x,i)=>{
      const normalize=s=>typeof s==='string'?s.trim():'';
      const row={title:normalize(x.title),body:normalize(x.body)};
      if(material)row.category=normalize(x.category)||'导入素材';
      else if(env&&mobileLocal()&&(x.favorite===true||x.favorite===1))row.favorite=1;
      if(!row.title||!row.body)throw new Error('第 '+(i+1)+' 条缺少标题或正文。');
      if(Array.from(row.title).length>(material?80:90)||Array.from(row.category||'').length>20||Array.from(row.body).length>(material?10000:200000))
        throw new Error('第 '+(i+1)+' 条过长，请缩短标题、分类或正文。');
      return row
    });
    pendingRows=groups(clean);
    return clean
  }
  async function choose(material){
    const types='.csv,.tsv,.json,.txt,.md';
    async function show(files){
      if(!files.length)return;
      try{
        const clean=await prepare(files,material);
        dialog('核对 '+clean.length+' 条'+(material?(env?'手机素材':'工作室素材'):'个人文案'),
          `<p class="hint">${material?(env?'写入本机素材库。':'所有已连接的用户都能看到导入的素材。'):'只写入当前草稿。'}${pendingRows.length>1?'将自动分为 '+pendingRows.length+' 批导入。':''}重复的记录会跳过。下方预览前五条。</p>`+
          clean.slice(0,5).map(x=>`<div class="panel"><h3>${esc(x.title)}</h3><div class="hint">${esc(x.category||'个人草稿')} · ${Array.from(x.body).length} 字</div><p class="note">${esc(x.body.slice(0,100))}</p></div>`).join('')+
          '<div class="actions import-confirm">'+btn('dismiss','取消','outline')+btn('importNow','确认导入','primary')+'</div>')
      }catch(e){toast(e.message)}
    }
    if(env){
      const files=await bridge('pick',{type:types,multi:true,notes:true});
      if(files.some(f=>!/\.(csv|tsv|txt|md|json)$/i.test(f.name)))throw new Error('请选择 CSV、TSV、JSON、TXT 或 Markdown 文本。');
      return show(files.map(f=>({...f,arrayBuffer:async()=>{
        const res=await fetch('/texts/'+f.id,{cache:'no-store'});
        if(!res.ok)throw new Error('文件不可读，请选择 CSV、TSV、JSON、TXT 或 Markdown 文本。');
        return res.arrayBuffer()
      }})))
    }
    const input=document.createElement('input');
    input.type='file';input.multiple=true;input.accept=types;
    input.onchange=()=>show(Array.from(input.files));
    input.click()
  }
  function save(name,body,type='application/json'){
    const link=document.createElement('a');
    link.download=name;link.href=URL.createObjectURL(new Blob([body],{type:type+';charset=utf-8'}));
    link.click();setTimeout(()=>URL.revokeObjectURL(link.href),10000)
  }
  function template(){
    if(env)return download('template.csv','文案导入模板.csv');
    save('文案导入模板.csv','\ufeff分类,标题,正文\r\n旅行,清晨的车站,"列车进站时，天刚好亮起来。"\r\n','text/csv')
  }
  function help(material){
    dialog(material?'批量导入文案素材':'导入个人文案',`<p>支持 CSV、TSV、JSON、TXT 和 Markdown。CSV 首行使用「分类、标题、正文」三个列名。TXT 和 Markdown 用文件名作为标题，每个文件一条，或用单独一行 --- 分隔。</p><p class="hint">可一次选择合计 16 MB 以内的文件，超过 500 条或每批大小限制时自动分批。${env?'手机每次可选 64 个文件。':''}${material?(env?'存到手机素材库，不会发给电脑。':'素材会同步给全部工作室用户。'):'历史正文会作为新草稿保存，不迁移音视频附件。'}</p><div class="actions">${btn('templateFile','示例模板','outline')+btn('pickImport','选择文件','primary')}</div>`)
  }
  async function commit(send){
    if(sending)throw new Error('正在导入，请稍候。');
    if(!pendingRows.length)throw new Error('请先选择文件。');
    const list=pendingRows,confirm=document.querySelector('[data-act="importNow"]');
    const count=list.length;
    let added=0,skipped=0;
    sending=true;
    try{
      // Both stores insert from the end and list newest first. Process later blocks first as well.
      while(list.length){
        if(pendingRows!==list||(confirm&&!confirm.isConnected))throw new Error('已停止后续批次。');
        if(confirm&&count>1)confirm.textContent='导入中 '+(count-list.length+1)+' / '+count;
        const r=await send({items:list[list.length-1]});
        added+=r.added;skipped+=r.skipped;list.pop()
      }
      if(!confirm||confirm.isConnected)hide();
      toast('导入 '+added+' 条，跳过 '+skipped+' 条重复记录。')
    }catch(error){
      if(confirm&&confirm.isConnected)confirm.textContent='重试剩余批次';
      const note=added||skipped?'已导入 '+added+' 条，跳过 '+skipped+' 条。':'';
      throw new Error(note+(error.message||'导入失败，请重试。'))
    }finally{sending=false}
  }
  async function downloadAll(fetchPage,title){
    const data=[];let more=true;
    while(more){
      const rows=await fetchPage({offset:data.length});
      if(!rows.items.length)break;
      data.push(...rows.items);more=rows.more;
    }
    if(!data.length)return toast('还没有可导出的内容。');
    save(title+'-'+fileDate()+'.json',JSON.stringify({version:1,items:data},null,2));
    toast('已导出 '+data.length+' 条正文。')
  }
  return {help,choose,commit,template,downloadAll,parse,prepare,clear:()=>{pendingRows=[]}}
})();
