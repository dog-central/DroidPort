'use strict';
const secret = document.getElementById('secret');
const button = document.getElementById('submitWake');
const result = document.getElementById('result');
document.getElementById('wake').onsubmit = async event => {
  event.preventDefault();
  if (button.disabled) return;
  button.disabled = true;
  result.textContent = 'Android 화면 상태 확인 중…';
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), 12000);
  try {
    const request = fetch('/wake', {method:'POST', headers:{'X-DroidPort':'1'},
      body:secret.value, signal:abort.signal});
    secret.value = '';
    const response = await request;
    const body = await response.text();
    if (response.status === 409 || response.status === 404) return location.reload();
    if (response.status === 429) result.textContent = '잠시 후 다시 시도하세요. 5회 실패하면 30초간 제한됩니다.';
    else if (response.status === 403) result.textContent = '깨우기 비밀번호와 Android 설정을 확인하세요.';
    else if (response.ok && body === 'awake') result.textContent = 'Android 화면이 켜져 있습니다. 화면 공유 승인 대기 중입니다.';
    else if (body === 'accessibility') result.textContent = 'Android에서 DroidPort 접근성 서비스를 켜세요.';
    else result.textContent = '화면 켜기를 확인하지 못했습니다. Android 백그라운드 실행 설정을 확인하세요.';
  } catch {
    result.textContent = '응답이 없습니다. Tailnet 연결을 확인하세요.';
  } finally {
    clearTimeout(timer);
    button.disabled = false;
  }
};
window.addEventListener('pagehide', () => { secret.value = ''; });
setInterval(async () => {
  if (document.hidden || button.disabled) return;
  try {
    if ((await fetch('/auth', {cache:'no-store'})).ok) location.reload();
  } catch { /* Keep the form available during temporary network loss. */ }
}, 15000);
