// Run with node --test tests/browser-resume.cjs. No network or browser required.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const tick = () => new Promise(resolve => setImmediate(resolve));

test('returning to the same tab reuses authentication, not the old peer', async () => {
  const sent = [], copied = [];
  const events = {}, elements = {}, requests = [], peers = [];
  const assets = __dirname + '/../app/src/main/assets/';
  for (const [, id] of fs.readFileSync(assets + 'index.html','utf8').matchAll(/id="(\w+)"/g)) {
    elements[id] = {value:'',showModal(){this.open=true;},close(){this.open=false;},setAttribute(){}, async play(){}};
  }
  const listen = (name, handler) => events[name] = handler;
  const document = {hidden:false, addEventListener:listen, getElementById:id => elements[id], querySelectorAll:() => []};
  class Peer {
    constructor() { peers.push(this); }
    addTransceiver() { return {setCodecPreferences(){}}; }
    createDataChannel() { return this.dc = {readyState:'open',send:data => sent.push(JSON.parse(data))}; }
    async createOffer() { return {sdp:'offer'}; }
    async setLocalDescription(description) { this.localDescription = description; }
    async setRemoteDescription() {
      this.connectionState = 'connected';
      this.onconnectionstatechange();
    }
    close() { this.closed = true; }
  }
  const fetch = async (path, options) => {
    requests.push(path);
    if (path === '/resume') assert.equal(options.headers.Authorization, 'Bearer test-session');
    return {ok:true, status:200, text:async () => path === '/login' ? 'test-session' : 'answer'};
  };
  vm.runInNewContext(fs.readFileSync(assets + 'client.js','utf8'), {
    document, TextEncoder, navigator:{clipboard:{writeText:async text => copied.push(text)}}, window:{addEventListener:listen}, fetch, AbortController, MediaStream:class {},
    RTCPeerConnection:Peer, RTCRtpReceiver:{getCapabilities:()=>({codecs:[{mimeType:'video/H264'}]})},
    setTimeout(){}, clearTimeout(){}, setInterval(){}, clearInterval(){}
  });
  await elements.connect.onsubmit({preventDefault(){}});
  const e = elements, dc = peers[0].dc;
  const receive = msg => dc.onmessage({data:JSON.stringify({key:'clipboard', ...msg})});
  e.clips.onclick();
  assert.equal(sent.length,0);
  e.clipRead.onclick();
  const {id} = sent[0];
  assert.deepEqual(sent[0],{key:'clipboard',action:'read',id});
  receive({id:id+1,status:'read',text:'stale'});
  assert.equal(e.clipText.value,'');
  const value = '안녕📋\n두 번째 줄';
  receive({id,status:'read',text:value});
  assert.equal(e.clipText.value,value);
  assert.equal(copied.length,0);
  await e.clipCopy.onclick();
  assert.deepEqual(copied,[value]);
  e.clipText.value = '한'.repeat(2731);
  e.clipWrite.onclick();
  assert.equal(sent.length,1);
  e.clipText.value = value;
  e.clipWrite.onclick();
  assert.deepEqual(sent[1],{key:'clipboard',action:'write',id:id+1,text:value});
  receive({id:id+1,status:'disabled'});
  assert.match(e.clipStatus.textContent,/원격 제어/);
  e.clipType.onclick();
  assert.equal(sent[2].action,'type');
  receive({id:id+2,status:'typed'});
  e.clipRead.onclick();
  e.clipClose.onclick();
  e.clips.onclick();
  receive({id:sent[3].id,status:'read',text:'late'});
  assert.equal(e.clipText.value,'');
  e.clipText.value = value;
  for (let i = 0; i < 2; i++) {
    document.hidden = true;
    events.visibilitychange();
    events.pagehide();
    assert.equal(e.clipText.value,'');
    assert.equal(e.clipDialog.open,false);
    assert.equal(peers[i].closed, true);
    assert.equal(elements.screen.srcObject, null);
    assert.ok(!requests.includes('/end'));
    document.hidden = false;
    events.pageshow();
    events.visibilitychange();
    await tick();
    assert.equal(peers.length, i+2);
    assert.ok(elements.screen.srcObject);
  }
  await elements.disconnect.onclick();
  assert.ok(peers[2].closed);
  assert.equal(elements.screen.srcObject, null);
  assert.equal(elements.join.textContent, '다시 연결');
  assert.equal(elements.join.disabled, false);
  assert.equal(elements.stopSharing.hidden, false);
  events.pagehide();
  events.pageshow();
  events.online();
  assert.equal(peers.length,3);
  await elements.connect.onsubmit({preventDefault(){}});
  assert.equal(peers.length,4);
  assert.equal(elements.viewer.hidden,false);
  assert.deepEqual(requests, ['/auth','/login','/offer','/resume','/resume','/disconnect','/resume']);
  await elements.disconnect.onclick();
  elements.stopSharing.onclick();
  assert.deepEqual(requests.slice(-2), ['/disconnect','/end']);
});
