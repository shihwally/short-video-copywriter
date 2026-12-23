'use strict';
// Runs only from the debug instrumentation. Click the actual local WebView controls.
window.qaViews=(()=>{
  function assert(condition,reason){if(!condition)throw Error(reason)}
  function hit(key,v,where=document){
    const b=Array.from(where.querySelectorAll('[data-act="'+key+'"]')).find(x=>v===undefined||x.dataset.value===v);
    assert(b&&!b.disabled&&b.getBoundingClientRect().width>0,'button '+key+' '+v);
    b.click()
  }
  function set(el,v){el.value=v;el.dispatchEvent(new Event('input',{bubbles:true}))}
  function width(){return Math.max(document.documentElement.scrollWidth,document.body.scrollWidth)-document.documentElement.clientWidth}
  function overview(){
    assert(phoneState.mode==='phone'&&me.local,'phone mode');
    const rows=[];
    for(const k of Object.keys(tools)){
      go('home');hit('tool',k);
      assert(width()<2,'overflow '+k);
      if(k==='write'||k==='continue')assert(route==='form'&&$('#field0'),'open '+k);
      else if(k==='materials')assert(route==='materials','materials');
      else{
        assert(route==='tool'&&arg===k&&$('[data-act="submitTool"]'),'open '+k);
        if(k.startsWith('link_')){
          const txt='分享文字 https://example.com/test.mp4';
          set($('#sourceText'),txt);hit('switchLink');assert(arg!==k&&val('sourceText')===txt,'switch '+k);
          hit('switchLink');assert(arg===k&&val('sourceText')===txt,'switch back '+k);
          hit('clear','sourceText');assert(!val('sourceText'),'clear link');
        }
        if(k==='translate'){
          for(const title of langs.slice(1)){
            toolPage('translate');hit('lang','target');hit('pickLanguage','target|'+title);
            assert($('[data-value="target"]').textContent===title,'language '+title)
          }
        }
      }
      rows.push(k)
    }
    go('home');hit('go','create');hit('category','全部');
    assert($$('.form-item').length===152,'catalog');
    return {tools:rows,languages:langs.length-1,device:deviceLabel(),space:document.documentElement.clientWidth,model:phoneState.usePlus?'4B':'2B'};
  }
  function visit(key,values,send){
    if(route!=='create'||!$('.form-item'))go('create');
    if(category!=='全部')hit('category','全部');
    hit('form',key);
    const f=forms.find(x=>x.key===key);
    assert(f&&route==='form'&&arg===key&&$('h1').textContent===f.title,'open '+key);
    assert($$('.field').length===f.fields.length,'field count');
    let options=0;
    f.fields.forEach((d,i)=>{
      const el=document.getElementById('field'+i),expected=values[d.name];
      assert(el&&el.getBoundingClientRect().width>0,d.name);
      if(d.type==='choice'){
        for(const value of d.options){
          const b=Array.from(el.children).find(item=>item.dataset.value===value);
          b.click();
          if(value==='自定义')set(document.getElementById(el.id+'_extra'),'短小自然');
          assert(choice(el.id)===(value==='自定义'?'短小自然':value),key+' '+value);options++
        }
        const pick=Array.from(el.children).find(item=>item.dataset.value===expected);
        if(pick)choose(pick);
        else {choose(Array.from(el.children).find(item=>item.dataset.value==='自定义'));set(document.getElementById(el.id+'_extra'),expected)}
      }else{
        if(d.type==='body'){hit('example',String(i));assert(el.value,'example '+i)}
        set(el,expected||'')
      }
    });
    const read=formData(),over=width();
    assert(Object.keys(read).length===Object.keys(values).length&&Object.keys(read).every(n=>values[n]===read[n]),'values '+key);
    assert(over<=1,'width '+key+' '+over);
    if(send)hit('submitForm');else back();
    return {number:f.number,key,title:f.title,fields:f.fields.length,options,screenOverflow:over};
  }
  function result(key){
    if(route==='result'&&latest&&$('#resultText')){
      assert(latest.request.key===key&&latest.kind==='create','wrong result '+key);
      const body=val('resultText');
      assert(body&&body===latest.content&&body.trim()!==latest.title&&!body.includes('<think>'),'empty/truncated '+key);
      assert(latest.details.engine==='phone','not local');
      return {done:true,model:latest.details.model,body,chars:body.length,input:latest.request};
    }
    if(route==='task'&&$('#progress')&&!$('#progress progress'))return {done:true,error:$('#progress').innerText};
    return {done:false,route,note:$('#toast').textContent.slice(0,100)}
  }
  return {overview,visit,result}
})();
