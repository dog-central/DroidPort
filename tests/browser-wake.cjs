// Run with node --test tests/browser-wake.cjs
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

test('standby wakes only on explicit submission and never starts capture', async () => {
  const elements = {}, calls = [];
  const assets = __dirname + '/../app/src/main/assets/';
  for (const [, id] of fs.readFileSync(assets+'wake.html','utf8').matchAll(/id="(\w+)"/g))
    elements[id] = {};
  let poll, reloads = 0, status = 403, response = '';
  const fetch = async (path, options) => {
    calls.push({path,options});
    return {status, ok:status === 200, text:async () => response};
  };
  vm.runInNewContext(fs.readFileSync(assets+'wake.js','utf8'), {
    document:{getElementById:id => elements[id]}, window:{addEventListener(){}},
    location:{reload(){ reloads++; }}, fetch, AbortController, setTimeout,clearTimeout,
    setInterval(callback){poll=callback;}
  });
  assert.equal(calls.length,0);
  await poll();
  assert.equal(reloads,0);
  for (const [code,body,expected] of [[403,'',/비밀번호/],[429,'',/30초/],
      [503,'blocked',/확인하지 못/],[503,'accessibility',/접근성/],[200,'awake',/켜져/]]) {
    status = code;
    response = body;
    elements.secret.value = 'wake password';
    await elements.wake.onsubmit({preventDefault(){}});
    const {path, options} = calls.at(-1);
    assert.equal(path,'/wake');
    assert.equal(options.method,'POST');
    assert.equal(options.headers['X-DroidPort'],'1');
    assert.equal(options.body,'wake password');
    assert.equal(elements.secret.value,'');
    assert.equal(elements.submitWake.disabled,false);
    assert.match(elements.result.textContent,expected);
  }
  assert.equal(reloads,0);
  await poll();
  assert.equal(reloads,1);
  assert.ok(calls.every(c => ['/auth','/wake'].includes(c.path)));
});

test('a locked phone returns the old viewer to standby without replaying credentials', async () => {
  const assets = __dirname + '/../app/src/main/assets/';
  const elements = {}, requests = [];
  let reloads = 0;
  for (const [,id] of fs.readFileSync(assets+'index.html','utf8').matchAll(/id="(\w+)"/g))
    elements[id] = {};
  const context = vm.createContext({
    document:{getElementById:id => elements[id],querySelectorAll:()=>[],addEventListener(){}},
    window:{addEventListener(){}},location:{reload(){reloads++;}},
    AbortController,setTimeout,clearTimeout,
    fetch:async (path, options) => {
      requests.push({path,options});
      return {status:path === '/health' ? 404 : 200, ok:path !== '/health',text:async ()=>'true'};
    }
  });
  vm.runInContext(fs.readFileSync(assets+'client.js','utf8'),context);
  await assert.rejects(vm.runInContext("token='old'; post('/health')",context), /종료/);
  assert.equal(reloads,1);
  assert.deepEqual(requests.map(r=>r.path),['/auth','/health','/wake.js']);
  assert.equal(requests.at(-1).options.headers, undefined);
});
