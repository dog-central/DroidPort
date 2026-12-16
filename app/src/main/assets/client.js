'use strict';
const $ = id => document.getElementById(id);
const video = $('screen');
let pc, channel, token, timer, start;
let suspended = false, reconnectTimer, paused = false, needsPassword = true;
let watchdog, failures = 0, retryAt = 0, recoveryStarted = 0, retries = 0, checking = false;

async function post(path, body = '', keepalive = false) {
  const headers = {'X-DroidPort':'1'};
  if (token) headers.Authorization = 'Bearer ' + token;
  const abort = new AbortController();
  const timeout = setTimeout(() => abort.abort(), path === '/health' ? 4000 : 32000);
  let res;
  try {
    res = await fetch(path, {method:'POST', headers, body, keepalive, signal:abort.signal});
  } catch (cause) {
    throw Object.assign(new Error('네트워크 연결을 확인하세요.'), {retryable:true, cause});
  } finally {
    clearTimeout(timeout);
  }
  if (res.status === 404 && ['/health','/resume','/login'].includes(path)) {
    // Locking the phone can replace the sharing portal with standby mid-session.
    const standby = await fetch('/wake.js', {cache:'no-store'}).catch(() => null);
    if (standby?.ok) location.reload();
    throw new Error('공유가 종료되었습니다. 대기 페이지를 다시 여세요.');
  }
  if (res.status === 403 && token) throw Object.assign(new Error('세션이 만료되었습니다. 다시 로그인하세요.'), {expired:true});
  if (res.status === 409 || res.status === 503) throw Object.assign(new Error('연결 준비 중'), {retryable:true});
  if (!res.ok) throw new Error(res.status === 403 ?
    '비밀번호, 기존 접속 또는 로그인 시도 제한을 확인하세요.' : await res.text());
  return res.text();
}

function end(message, stop = false) {
  showMenu();
  setSidebar(true);
  suspended = false;
  dropPeer();
  if (stop && token) post('/end', '', true).catch(() => {});
  paused = false;
  $('stopSharing').hidden = true;
  $('password').hidden = !needsPassword;
  $('join').textContent = '연결하기';
  $('join').disabled = stop;
  token = null;
  $('viewer').hidden = true;
  $('connect').hidden = false;
  $('message').textContent = message;
}

async function disconnect(message = '연결을 끊었습니다. 공유가 유지되는 동안 다시 연결할 수 있습니다.') {
  if (!token || paused) return;
  paused = true;
  suspended = false;
  dropPeer();
  showMenu();
  $('viewer').hidden = true;
  $('connect').hidden = false;
  $('password').hidden = true;
  $('stopSharing').hidden = false;
  $('join').textContent = '다시 연결';
  $('join').disabled = true;
  $('message').textContent = '연결을 끊는 중…';
  const current = token;
  try {
    await post('/disconnect', '', true);
  } catch (error) {
    if (current !== token) return;
    if (error.expired) return end(error.message);
    message = '연결을 닫았습니다. 네트워크가 복구되면 다시 연결하세요.';
  }
  if (current !== token) return;
  $('message').textContent = message;
  $('join').disabled = false;
}

async function inspect(force = false) {
  const current = pc;
  if (!current || checking || !token) return;
  checking = true;
  try {
    const online = await post('/health').then(text => text === 'ok', () => false);
    if (current !== pc) return;
    if (!force && online && current.connectionState === 'connected' && channel.readyState === 'open') {
      if (failures) $('notice').textContent = '';
      failures = retries = retryAt = recoveryStarted = 0;
      return;
    }
    const now = performance.now();
    recoveryStarted ||= now;
    if (now - recoveryStarted >= 120000) return disconnect('연결 복구 시간이 초과되었습니다. 다시 연결하세요.');
    failures++;
    if (failures < 2) return;
    $('notice').textContent = '연결 복구 대기 중…';
    if (!online || failures < 3 || now < retryAt) return;
    retryAt = now + [15000, 30000, 60000, 120000][Math.min(retries++, 3)];
    // Keep the authenticated session and replace only the ICE credentials.
    if (current.signalingState === 'have-local-offer') {
      await current.setLocalDescription({type:'rollback'});
    }
    await current.setLocalDescription(await current.createOffer({iceRestart:true}));
    const sdp = await post('/offer', current.localDescription.sdp);
    if (pc === current) await current.setRemoteDescription({type:'answer', sdp});
  } catch {
    if (pc === current) $('notice').textContent = '연결 재시도 중…';
  } finally {
    if (pc === current) checking = false;
  }
}

fetch('/auth').then(r => {
  if (!r.ok) throw new Error();
  return r.text();
}).then(value => {
  needsPassword = value !== 'false';
  $('password').hidden = !needsPassword;
  $('join').disabled = false;
  $('message').textContent = '';
}).catch(() => $('message').textContent = 'Tailnet 연결을 확인하세요.');

$('connect').onsubmit = async event => {
  event.preventDefault();
  $('join').disabled = true;
  $('message').textContent = '화면 연결 중…';
  try {
    const returning = paused && !!token;
    if (!returning) token = await post('/login', $('password').value);
    paused = false;
    $('stopSharing').hidden = true;
    $('password').value = '';
    if (document.hidden) suspend();
    else await openPeer(returning);
  } catch (error) {
    if (token && !error.expired) return disconnect(error.message);
    end(error.message);
  }
};

function dropPeer() {
  closeClipboard();
  clearTimeout(timer);
  clearTimeout(reconnectTimer);
  clearInterval(watchdog);
  start = null;
  checking = false;
  failures = retries = retryAt = recoveryStarted = 0;
  if (pc) {
    pc.onconnectionstatechange = pc.ontrack = null;
    if (channel) channel.onmessage = null;
    pc.close();
    pc = channel = null;
  }
  video.srcObject = null;
}

function suspend() {
  if (!token || suspended || paused) return;
  suspended = true;
  dropPeer();
  $('notice').textContent = '복귀 대기 중…';
}

function resume() {
  if (!suspended || document.hidden || !token) return;
  suspended = false;
  $('notice').textContent = '화면 다시 연결 중…';
  openPeer(true).catch(error => error.expired ? end(error.message) : disconnect(error.message));
}

async function openPeer(resuming) {
  const current = pc = new RTCPeerConnection({iceServers:[], bundlePolicy:'max-bundle'});
  try {
    const stream = new MediaStream();
    video.srcObject = stream;
    pc.ontrack = event => stream.addTrack(event.track);
    const receiver = pc.addTransceiver('video', {direction:'recvonly'});
    const h264 = RTCRtpReceiver.getCapabilities('video').codecs.filter(c => c.mimeType.toLowerCase() === 'video/h264');
    if (!h264.length) throw new Error('H.264 지원 브라우저가 필요합니다.');
    receiver.setCodecPreferences(h264);
    pc.addTransceiver('audio', {direction:'recvonly'});
    channel = pc.createDataChannel('controls');
    channel.onclose = () => { if (current === pc) closeClipboard(); };
    channel.onmessage = event => {
      if (current === pc && event.data !== 'restart') receiveClipboard(event.data);
      if (current === pc && event.data === 'restart') {
        failures = 2;
        inspect(true);
      }
    };
    pc.onconnectionstatechange = () => {
      if (pc !== current) return;
      if (pc.connectionState === 'connected') {
        clearTimeout(timer);
        $('notice').textContent = '';
        $('connect').hidden = true;
        $('viewer').hidden = false;
        video.play().catch(async () => {
          if (pc !== current) return;
          video.muted = true;
          $('sound').textContent = '소리 켜기';
          try { await video.play(); }
          catch { if (pc === current) { showMenu(); $('notice').textContent = '소리 켜기를 눌러 재생하세요.'; } }
        });
      } else if (['disconnected','failed'].includes(pc.connectionState)) {
        $('notice').textContent = '연결 복구 대기 중…';
      }
    };
    await pc.setLocalDescription(await pc.createOffer());
    // The browser initiates ICE checks to the sole Android Tailnet candidate.
    if (pc !== current) return;
    const sdp = await post(resuming ? '/resume' : '/offer', current.localDescription.sdp);
    if (pc !== current) return;
    timer = setTimeout(() => disconnect('Tailnet 미디어 연결 시간이 초과되었습니다.'), 120000);
    await pc.setRemoteDescription({type:'answer', sdp});
    if (pc === current) watchdog = setInterval(inspect, 5000);
  } catch (error) {
    if (pc !== current) return;
    if (!resuming || !error.retryable) throw error;
    dropPeer();
    suspended = true;
    $('notice').textContent = '네트워크 연결 대기 중…';
    reconnectTimer = setTimeout(resume, 3000);
  }
}

document.addEventListener('visibilitychange', () => document.hidden ? suspend() : resume());
window.addEventListener('pagehide', suspend);
window.addEventListener('pageshow', resume);
window.addEventListener('online', resume);

function send(command) {
  if (channel?.readyState === 'open') channel.send(JSON.stringify(command));
}
document.querySelectorAll('[data-key]').forEach(b => b.onclick = () => send({key:b.dataset.key}));
let hintTimer, sidebarWasVisible = true;
function setSidebar(visible) {
  $('toolbar').hidden = !visible;
  $('toggle').setAttribute('aria-expanded', String(visible));
  $('toggle').textContent = visible ? '사이드바 숨기기' : '사이드바 표시';
}
$('toggle').onclick = () => setSidebar($('toolbar').hidden);
$('hideAll').onclick = () => {
  start = null;
  sidebarWasVisible = !$('toolbar').hidden;
  $('toolbar').hidden = $('menu').hidden = true;
  $('hint').hidden = false;
  hintTimer = setTimeout(() => $('hint').hidden = true, 3500);
};
function showMenu() {
  start = null;
  if (!$('menu').hidden) return;
  clearTimeout(hintTimer);
  $('hint').hidden = true;
  $('menu').hidden = false;
  setSidebar(sidebarWasVisible);
}
window.addEventListener('keydown', e => {
  if (e.key === 'Escape' && $('menu').hidden) showMenu();
});
$('sound').onclick = async () => {
  video.muted = !video.muted;
  if (!video.srcObject) return;
  await video.play();
  if (!video.srcObject) return;
  $('sound').textContent = video.muted ? '소리 켜기' : '음소거';
  $('notice').textContent = video.srcObject.getAudioTracks().length ? '' : '폰에서 내부 소리를 켜세요.';
};
$('disconnect').onclick = () => disconnect();
$('stopSharing').onclick = $('exit').onclick = () => end('공유를 종료했습니다.', true);


function position(e) {
  const rect = video.getBoundingClientRect();
  if (!video.videoWidth) return;
  const scale = Math.min(rect.width / video.videoWidth, rect.height / video.videoHeight);
  const x = .5 + (e.clientX - rect.left - rect.width/2) / (scale * video.videoWidth);
  const y = .5 + (e.clientY - rect.top - rect.height/2) / (scale * video.videoHeight);
  if (x >= 0 && x <= 1 && y >= 0 && y <= 1) return {x,y};
}
video.oncontextmenu = e => {
  e.preventDefault();
  if ($('menu').hidden) showMenu();
};
video.onpointerdown = e => {
  // Cancel the first pending tap so the menu gesture never reaches Android.
  if (e.pointerType === 'touch' && !e.isPrimary) {
    start = null;
    if ($('menu').hidden) showMenu();
    return;
  }
  if (!e.isPrimary || e.button !== 0) return;
  const p = position(e);
  if (!p) return;
  video.setPointerCapture(e.pointerId);
  start = {...p, id:e.pointerId, time:e.timeStamp};
};
video.onpointercancel = () => start = null;
video.onpointerup = e => {
  if (start?.id !== e.pointerId) return;
  const p = position(e);
  if (p) send({key:'gesture', x:start.x, y:start.y, toX:p.x, toY:p.y, ms:Math.round(e.timeStamp-start.time)});
  start = null;
};

const dialog = $('clipDialog'), clipText = $('clipText'), clipStatus = $('clipStatus');
let clipSequence = 0, pendingClip, clipTimeout;
function clipDone(message) {
  clearTimeout(clipTimeout);
  pendingClip = null;
  clipText.readOnly = false;
  for (const id of ['clipRead','clipWrite','clipType','clipCopy']) $(id).disabled = false;
  clipStatus.textContent = message;
}
function closeClipboard() {
  if (dialog.open) dialog.close();
  clipText.value = '';
  clipDone('');
}
$('clips').onclick = () => {
  start = null;
  clipDone('텍스트 최대 8 KiB · 창을 닫으면 내용이 지워집니다.');
  dialog.showModal();
};
$('clipClose').onclick = closeClipboard;
dialog.oncancel = closeClipboard;
function requestClip(action) {
  if (pendingClip) return;
  if (channel?.readyState !== 'open') return clipDone('연결 후 다시 시도하세요.');
  const text = action === 'read' ? undefined : clipText.value;
  if (text !== undefined && (!text || new TextEncoder().encode(text).length > 8192))
    return clipDone('비어 있지 않은 8 KiB 이하 텍스트를 입력하세요.');
  const id = ++clipSequence;
  pendingClip = {id,action};
  clipText.readOnly = true;
  for (const key of ['clipRead','clipWrite','clipType','clipCopy']) $(key).disabled = true;
  clipStatus.textContent = 'Android 응답 대기 중…';
  clipTimeout = setTimeout(() => clipDone('응답이 없습니다. Android에서 결과를 확인하세요.'), 8000);
  try { send({key:'clipboard',id,action,text}); }
  catch { clipDone('전송하지 못했습니다. 연결을 확인하세요.'); }
}
function receiveClipboard(data) {
  if (!dialog.open || !pendingClip || typeof data !== 'string') return;
  let msg;
  try { msg = JSON.parse(data); } catch { return; }
  if (msg?.key !== 'clipboard' || msg.id !== pendingClip.id) return;
  if (msg.status === 'read' && pendingClip.action === 'read' && typeof msg.text === 'string') {
    clipText.value = msg.text;
    return clipDone('가져왔습니다. 내 기기에 복사를 누르세요.');
  }
  clipDone(({
    disabled:'Android에서 비밀번호 보호, 원격 제어, 클립보드 공유와 접근성 설정을 확인하세요.',
    empty:'Android에서 읽을 수 있는 텍스트가 없습니다.',
    invalid:'텍스트만 최대 8 KiB까지 공유할 수 있습니다.',
    busy:'처리 중입니다. 잠시 후 다시 시도하세요.',
    written:'Android에 복사했습니다. 입력란을 길게 눌러 붙여넣으세요.',
    typed:'입력을 요청했습니다. Android 화면에서 확인하세요.',
    focus:'Android 입력란을 먼저 선택하거나 클립보드로 보내세요.',
    unsupported:'바로 입력은 Android 13 이상에서 지원합니다.'
  })[msg.status] || '처리하지 못했습니다. 잠금과 권한을 확인하세요.');
}
$('clipRead').onclick = () => requestClip('read');
$('clipWrite').onclick = () => requestClip('write');
$('clipType').onclick = () => requestClip('type');
$('clipCopy').onclick = async () => {
  if (!clipText.value) return clipDone('복사할 내용이 없습니다.');
  try {
    await navigator.clipboard.writeText(clipText.value);
    if (dialog.open) clipStatus.textContent = '내 기기에 복사했습니다.';
  } catch {
    if (!dialog.open) return;
    clipText.focus();
    clipText.select();
    clipStatus.textContent = '선택된 텍스트를 직접 복사하세요.';
  }
};
