/* Desktop AudioWorklet. Streaming fragments are independent of the full MediaRecorder copy. */
class WenanPCM extends AudioWorkletProcessor {
  constructor(){
    super();
    this.buf=new Int16Array(16000*7);
    this.n=0;this.quiet=0;
    this.port.onmessage=e=>{
      if(e.data==='end'){
        this.finish=true;
        this.flush();this.port.postMessage(null)
      }
    }
  }
  flush(){
    if(this.n>=1600)this.port.postMessage(this.buf.slice(0,this.n));
    this.n=0;this.quiet=0
  }
  process(input){
    if(this.finish)return false;
    const row=input[0]?.[0];
    if(row)for(const s of row){
      const x=Math.round(Math.max(-1,Math.min(1,s))*32767);
      this.buf[this.n++]=x;
      this.quiet=Math.abs(x)<450?this.quiet+1:0;
      if(this.n===this.buf.length||(this.n>=56000&&this.quiet>=6000))this.flush()
    }
    return true
  }
}
registerProcessor('wenan-pcm',WenanPCM);
