'use strict';
/* No audio is sent from the ordinary recording mode until the user submits it. */
const dictation=(()=>{
  let last=null,run=0;
  function ready(){
    if(!$('#liveMic')?.checked)return false;
    return true
  }
  function update(s){
    if(last!==s||!s.box.isConnected)return;
    s.box.readOnly=!s.done||s.count>0;
    s.copy.disabled=s.box.readOnly||!s.box.value.trim();
    s.status.textContent=s.failed?'部分片段未识别，请用下方整段录音重新转写。':
      s.count?'正在听写'+(s.count>1?'，还有 '+s.count+' 段':'')+'…':
      !s.done?'正在分段听写，请自然说话。':s.box.value?'听写结束，可直接修订。':'没有听清，请靠近麦克风说话或转写整段录音。'
  }
  function accept(id,pcm){
    const s=last;
    if(!s||s.id!==id||s.done||!s.box.isConnected)return;
    if(s.count>=5){s.failed=true;update(s);return}
    s.count++;update(s);
    s.chain=s.chain.then(async()=>{
      if(last!==s||me?.id!==s.user||!s.box.isConnected)return;
      const value=await api('dictate',{pcm});
      if(value.text&&last===s&&s.box.isConnected){
        s.box.value+=(s.box.value?'\n':'')+value.text;
        s.box.scrollTop=s.box.scrollHeight
      }
    }).catch(()=>{s.failed=true}).finally(()=>{s.count--;update(s)})
  }
  function begin(){
    const prev=last;
    if(prev&&prev.box.isConnected&&prev.count)throw new Error('请等上一次听写完成后再开始。');
    if(prev&&prev.box.isConnected&&prev.box.value.trim()&&prev.box.value!==prev.saved&&!confirm('开始新录音会替换当前听写文字，请确认已保存。'))return null;
    const check=$('#liveMic');
    if(check)check.disabled=true;
    const panel=$('#livePreview');if(panel)panel.hidden=!ready();
    if(!ready()){last=null;return {live:false}}
    const s=last={id:++run,chain:Promise.resolve(),user:me.id,count:0,done:false,box:$('#liveText'),
      copy:$('#saveLive'),status:$('#liveStatus'),failed:false,saved:''};
    s.box.value='';s.box.oninput=()=>update(s);update(s);
    return {live:true,session:s.id}
  }
  async function pipe(stream){
    const s=last;if(!s)return;
    if(!window.AudioContext||!window.AudioWorkletNode)throw new Error('此浏览器不支持分段听写。请关闭该选项后再录音。');
    const ctx=s.context=new AudioContext({sampleRate:16000});
    await ctx.audioWorklet.addModule('capture.js');
    if(ctx.sampleRate!==16000)throw new Error('请关闭分段听写，使用本机录音。');
    s.source=ctx.createMediaStreamSource(stream);
    const node=s.node=new AudioWorkletNode(ctx,'wenan-pcm',{numberOfInputs:1,numberOfOutputs:1,outputChannelCount:[1]});
    node.port.onmessage=e=>{
      if(!e.data){s.flushed?.();return}
      const bytes=new Uint8Array(e.data.buffer);
      let str='';
      for(let i=0;i<bytes.length;i+=16384)str+=String.fromCharCode(...bytes.subarray(i,i+16384));
      accept(s.id,btoa(str))
    };
    s.source.connect(node);
    // The worklet output is silent. The connection keeps capture active without microphone feedback.
    node.connect(ctx.destination);await ctx.resume()
  }
  async function end(abort=false){
    const s=last;
    if(s&&!s.done){
      if(s.node&&!abort){
        await new Promise(resolve=>{
          s.flushed=resolve;
          s.node.port.postMessage('end');
          setTimeout(resolve,650)
        })
      }
      if(s.context){
        s.source?.disconnect();s.node?.disconnect();await s.context.close().catch(()=>{})
      }
      s.done=true;update(s);
      if(abort&&s.box.isConnected)$('#livePreview').hidden=true
    }
    const check=$('#liveMic');if(check)check.disabled=false
  }
  async function save(){
    const s=last;if(!s||s.count||!s.done||!s.box.value.trim())throw new Error('请等听写完成后再保存。');
    const text=s.box.value;
    const entry=await api('save',{title:'语音听写',text,...(s.entry?{id:s.entry}:{})});
    s.entry=entry.id;s.saved=text;
    try{await putClip(text);toast('已复制并保存到文案草稿')}
    catch{toast('已保存到文案草稿。浏览器未允许复制，可以选中文字手动复制。')}
  }
  window.livePart=accept;
  return {ready,begin,pipe,end,save}
})();
