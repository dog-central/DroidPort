// Run with node --test tests/browser-pointer.cjs
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const assets = __dirname + '/../app/src/main/assets/';
function viewer(width,height,videoWidth,videoHeight) {
  const elements = {}, sent = [];
  for (const [,id] of fs.readFileSync(assets+'index.html','utf8').matchAll(/id="(\w+)"/g))
    elements[id]={};
  const video=Object.assign(elements.screen,{
    videoWidth,videoHeight,setPointerCapture(){},
    getBoundingClientRect:()=>({left:17,top:51,width,height})
  });
  const context=vm.createContext({
    document:{getElementById:id=>elements[id],querySelectorAll:()=>[],addEventListener(){}},
    window:{addEventListener(){}},fetch:()=>new Promise(()=>{}),sent
  });
  vm.runInContext(fs.readFileSync(assets+'client.js','utf8'),context);
  vm.runInContext("channel={readyState:'open',send:msg=>sent.push(JSON.parse(msg))}",context);
  function click(x,y) {
    const e={clientX:17+x,clientY:51+y,pointerId:1,pointerType:'mouse',isPrimary:true,button:0,timeStamp:30};
    video.onpointerdown(e);
    video.onpointerup({...e,timeStamp:95});
  }
  return {click,sent};
}
for (const [width,height,vw,vh] of [[1920,1080,590,1280],[390,844,590,1280],[800,900,1280,590],[1000,750,590,1280]]) {
  test('pointer mapping '+[width,height,vw,vh].join('x'),()=>{
    const {click,sent}=viewer(width,height,vw,vh);
    const w=Math.min(width,height*vw/vh), h=Math.min(height,width*vh/vw);
    for(const x of [.1,.5,.9]) for(const y of [.1,.5,.9]) {
      click((width-w)/2+w*x,(height-h)/2+h*y);
      const p=sent.pop();
      assert.equal(p.key,'gesture');
      assert.ok(Math.abs(p.x-x)<1e-6 && Math.abs(p.y-y)<1e-6);
      assert.equal(p.toX,p.x);
      assert.equal(p.toY,p.y);
    }
    click((width-w)/2-1,height/2);
    click(width/2,(height-h)/2-1);
    assert.equal(sent.length,0);
  });
}
