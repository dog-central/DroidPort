'use strict';
const $ = id => document.getElementById(id);
const video = $('screen');
let pc, channel, token, timer, start;
let watchdog, failures = 0, retryAt = 0, recoveryStarted = 0, retries = 0, checking = false;

async function post(path, body = '', keepalive = false) {
  const headers = {'X-DroidPort':'1'};
  if (token) headers.Authorization = 'Bearer ' + token;
  const abort = new AbortController();
  const timeout = setTimeout(() => abort.abort(), path === '/health' ? 4000 : 32000);
  let res;
  try {
    res = await fetch(path, {method:'POST', headers, body, keepalive, signal:abort.signal});
  } finally {
    clearTimeout(timeout);
  }
  if (!res.ok) throw new Error(res.status === 403 ?
    '비밀번호, 기존 접속 또는 로그인 시도 제한을 확인하세요.' : await res.text());
  return res.text();
}

function end(message) {
  clearTimeout(timer);
  clearInterval(watchdog);
  if (token) post('/end', '', true).catch(() => {});
  token = null;
  if (pc) {
    pc.onconnectionstatechange = null;
    pc.close();
    pc = null;
  }
  video.srcObject = null;
  $('viewer').hidden = true;
  $('connect').hidden = false;
  $('message').textContent = message;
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
    if (now - recoveryStarted >= 120000) return end('연결 복구 시간이 초과되었습니다.');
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
    checking = false;
  }
}

fetch('/auth').then(r => {
  if (!r.ok) throw new Error();
  return r.text();
}).then(value => {
  $('password').hidden = value === 'false';
  $('join').disabled = false;
  $('message').textContent = '';
}).catch(() => $('message').textContent = 'Tailnet 연결을 확인하세요.');

$('connect').onsubmit = async event => {
  event.preventDefault();
  $('join').disabled = true;
  $('message').textContent = '화면 연결 중…';
  try {
    token = await post('/login', $('password').value);
    $('password').value = '';
    pc = new RTCPeerConnection({iceServers:[], bundlePolicy:'max-bundle'});
    const stream = new MediaStream();
    video.srcObject = stream;
    pc.ontrack = event => stream.addTrack(event.track);
    const receiver = pc.addTransceiver('video', {direction:'recvonly'});
    const h264 = RTCRtpReceiver.getCapabilities('video').codecs.filter(c => c.mimeType.toLowerCase() === 'video/h264');
    if (!h264.length) throw new Error('H.264 지원 브라우저가 필요합니다.');
    receiver.setCodecPreferences(h264);
    pc.addTransceiver('audio', {direction:'recvonly'});
    channel = pc.createDataChannel('controls');
    channel.onmessage = event => {
      if (event.data === 'restart') {
        failures = 2;
        inspect(true);
      }
    };
    pc.onconnectionstatechange = () => {
      if (pc.connectionState === 'connected') {
        clearTimeout(timer);
        $('notice').textContent = '';
        $('connect').hidden = true;
        $('viewer').hidden = false;
        video.play().catch(() => $('notice').textContent = '소리 켜기를 눌러 재생하세요.');
      } else if (['disconnected','failed'].includes(pc.connectionState)) {
        $('notice').textContent = '연결 복구 대기 중…';
      }
    };
    await pc.setLocalDescription(await pc.createOffer());
    // The browser initiates ICE checks to the sole Android Tailnet candidate.
    const sdp = await post('/offer', pc.localDescription.sdp);
    timer = setTimeout(() => end('Tailnet 미디어 연결 시간이 초과되었습니다.'), 120000);
    await pc.setRemoteDescription({type:'answer', sdp});
    watchdog = setInterval(inspect, 5000);
  } catch (error) {
    $('join').disabled = Boolean(token);
    end(error.message);
  }
};

function send(command) {
  if (channel?.readyState === 'open') channel.send(JSON.stringify(command));
}
document.querySelectorAll('[data-key]').forEach(b => b.onclick = () => send({key:b.dataset.key}));
$('toggle').onclick = () => {
  $('toolbar').hidden = !$('toolbar').hidden;
  $('toggle').textContent = $('toolbar').hidden ? '버튼 표시' : '버튼 숨기기';
};
$('sound').onclick = async () => {
  video.muted = !video.muted;
  await video.play();
  $('sound').textContent = video.muted ? '소리 켜기' : '음소거';
  $('notice').textContent = video.srcObject.getAudioTracks().length ? '' : '폰에서 내부 소리를 켜세요.';
};
$('exit').onclick = () => end('공유를 종료했습니다.');
window.addEventListener('pagehide', () => end('공유를 종료했습니다.'));

function position(e) {
  const rect = video.getBoundingClientRect();
  if (!video.videoWidth) return;
  const scale = Math.min(rect.width / video.videoWidth, rect.height / video.videoHeight);
  const x = .5 + (e.clientX - rect.left - rect.width/2) / (scale * video.videoWidth);
  const y = .5 + (e.clientY - rect.top - rect.height/2) / (scale * video.videoHeight);
  if (x >= 0 && x <= 1 && y >= 0 && y <= 1) return {x,y};
}
video.oncontextmenu = e => e.preventDefault();
video.onpointerdown = e => {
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
