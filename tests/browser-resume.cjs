// Run with node --test tests/browser-resume.cjs. No network or browser required.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const tick = () => new Promise(resolve => setImmediate(resolve));

test('returning to the same tab reuses authentication, not the old peer', async () => {
  const events = {}, elements = {}, requests = [], peers = [];
  const assets = __dirname + '/../app/src/main/assets/';
  for (const [, id] of fs.readFileSync(assets + 'index.html','utf8').matchAll(/id="(\w+)"/g)) {
    elements[id] = {setAttribute(){}, async play(){}};
  }
  const listen = (name, handler) => events[name] = handler;
  const document = {hidden:false, addEventListener:listen, getElementById:id => elements[id], querySelectorAll:() => []};
  class Peer {
    constructor() { peers.push(this); }
    addTransceiver() { return {setCodecPreferences(){}}; }
    createDataChannel() { return {}; }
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
    document, window:{addEventListener:listen}, fetch, AbortController, MediaStream:class {},
    RTCPeerConnection:Peer, RTCRtpReceiver:{getCapabilities:()=>({codecs:[{mimeType:'video/H264'}]})},
    setTimeout(){}, clearTimeout(){}, setInterval(){}, clearInterval(){}
  });
  await elements.connect.onsubmit({preventDefault(){}});
  for (let i = 0; i < 2; i++) {
    document.hidden = true;
    events.visibilitychange();
    events.pagehide();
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
  elements.exit.onclick();
  assert.deepEqual(requests, ['/auth','/login','/offer','/resume','/resume','/end']);
});
