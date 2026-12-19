/* IranUnlocked Windows — Frontend Logic */
/* Wails runtime bindings: window.go.main.App.MethodName() */

// ========== State ==========
let vpnState = 'off'; // 'off' | 'connecting' | 'on'
let timerInterval = null;
let connectTime = 0;
let currentProtocol = 'v2ray'; // 'v2ray' | 'openvpn'
let selectedServerID = '';
let profiles = [];
let subscriptions = [];

// ========== Init ==========
document.addEventListener('DOMContentLoaded', async () => {
  await loadSettings();
  await loadActivation();
  await loadProfiles();
  await loadSubs();
  await checkStatus();

  // Listen for VPN status events from Go backend
  if (window.runtime) {
    window.runtime.EventsOn('vpn:status', (status) => {
      handleStatusUpdate(status);
    });
  }
});

// ========== VPN Connection ==========
async function toggleConnect() {
  if (vpnState === 'on') {
    setVpnState('off');
    try {
      await window.go.main.App.Disconnect();
    } catch (e) {
      showToast('خطا: ' + e);
    }
    return;
  }

  if (!selectedServerID) {
    const profs = await window.go.main.App.GetProfiles();
    if (profs && profs.length > 0) {
      selectedServerID = profs[0].id;
    } else {
      showToast('سروری انتخاب نشده');
      return;
    }
  }

  setVpnState('connecting');
  try {
    const result = await window.go.main.App.Connect(selectedServerID);
    if (result.error) {
      setVpnState('off');
      showToast(result.error);
    }
  } catch (e) {
    setVpnState('off');
    showToast('خطا در اتصال');
  }
}

function handleStatusUpdate(status) {
  if (status.connected) {
    setVpnState('on');
    if (status.serverName) {
      document.getElementById('serverDetail').textContent = status.serverName;
    }
  } else if (status.connecting) {
    setVpnState('connecting');
  } else {
    setVpnState('off');
    if (status.error) {
      showToast(status.error);
    }
  }
}

function setVpnState(state) {
  vpnState = state;
  document.body.className = 'state-' + state;

  const statusEl = document.getElementById('statusText');
  const timerEl = document.getElementById('timer');

  if (state === 'on') {
    statusEl.textContent = 'متصل شد';
    startTimer();
  } else if (state === 'connecting') {
    statusEl.textContent = 'در حال اتصال...';
    timerEl.textContent = '';
    stopTimer();
  } else {
    statusEl.textContent = 'قطع شده';
    timerEl.textContent = '· 00:00:00';
    stopTimer();
    connectTime = 0;
    resetStats();
  }
}

async function checkStatus() {
  try {
    const status = await window.go.main.App.GetStatus();
    if (status.connected) {
      setVpnState('on');
      connectTime = Math.floor(Date.now() / 1000) - (status.duration || 0);
      selectedServerID = await window.go.main.App.GetSelectedID();
      if (status.serverName) {
        document.getElementById('serverDetail').textContent = status.serverName;
      }
    }
  } catch (e) { /* first run */ }
}

// ========== Timer ==========
function startTimer() {
  stopTimer();
  if (connectTime === 0) connectTime = Math.floor(Date.now() / 1000);
  timerInterval = setInterval(updateTimer, 1000);
}

function stopTimer() {
  if (timerInterval) {
    clearInterval(timerInterval);
    timerInterval = null;
  }
}

function updateTimer() {
  const elapsed = Math.floor(Date.now() / 1000) - connectTime;
  const h = String(Math.floor(elapsed / 3600)).padStart(2, '0');
  const m = String(Math.floor((elapsed % 3600) / 60)).padStart(2, '0');
  const s = String(elapsed % 60).padStart(2, '0');
  document.getElementById('timer').textContent = `· ${h}:${m}:${s}`;
}

// ========== Traffic Stats ==========
function updateStats(dl, ul, ping) {
  document.getElementById('dlValue').textContent = formatBytes(dl);
  document.getElementById('ulValue').textContent = formatBytes(ul);
  document.getElementById('pingValue').textContent = ping > 0 ? ping + ' ms' : '— ms';

  // wave bars
  const dlWave = document.querySelector('.wave-dl .wave-inner');
  const ulWave = document.querySelector('.wave-ul .wave-inner');
  if (dlWave) dlWave.style.width = Math.min(dl / 10000000 * 100, 100) + '%';
  if (ulWave) ulWave.style.width = Math.min(ul / 5000000 * 100, 100) + '%';

  // ping bars
  const bars = document.querySelectorAll('#pingBars span');
  const level = ping <= 0 ? 0 : ping < 50 ? 5 : ping < 100 ? 4 : ping < 200 ? 3 : ping < 400 ? 2 : 1;
  bars.forEach((bar, i) => {
    bar.style.background = i < level ? 'var(--ping-color)' : '#333';
  });
}

function resetStats() {
  updateStats(0, 0, 0);
}

function formatBytes(bytes) {
  if (bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  let i = 0;
  let val = bytes;
  while (val >= 1024 && i < units.length - 1) {
    val /= 1024;
    i++;
  }
  return val.toFixed(i === 0 ? 0 : 1) + ' ' + units[i];
}

// ========== Auto Connect ==========
async function autoConnect() {
  if (vpnState === 'on') {
    showToast('قبلاً متصل هستید');
    return;
  }
  const profs = await window.go.main.App.GetProfiles();
  if (!profs || profs.length === 0) {
    showToast('سروری اضافه نشده');
    return;
  }
  // pick first profile matching current protocol engine
  const engine = currentProtocol === 'openvpn' ? 'openvpn' : 'xray';
  const match = profs.find(p => p.engine === engine) || profs[0];
  selectedServerID = match.id;
  setVpnState('connecting');
  try {
    const result = await window.go.main.App.Connect(selectedServerID);
    if (result.error) {
      setVpnState('off');
      showToast(result.error);
    }
  } catch (e) {
    setVpnState('off');
    showToast('خطا در اتصال خودکار');
  }
}

// ========== Refresh Subs ==========
async function refreshSubs() {
  const fab = document.getElementById('refreshSubFab');
  fab.style.animation = 'spin-ring 1s linear infinite';

  try {
    const subs = await window.go.main.App.GetSubscriptions();
    let total = 0;
    for (const sub of subs) {
      try {
        const r = await window.go.main.App.UpdateSubscription(sub.id);
        if (r.ok) total += r.count;
      } catch (e) { /* skip failed */ }
    }
    showToast(total > 0 ? `${total} سرور بروزرسانی شد` : 'سابی اضافه نشده');
    await loadProfiles();
  } catch (e) {
    showToast('خطا در بروزرسانی');
  }

  fab.style.animation = '';
}

// ========== Protocol ==========
function showProtoSheet() {
  document.getElementById('protoOverlay').classList.add('open');
  document.getElementById('protoSheet').classList.add('open');
}
function closeProtoSheet() {
  document.getElementById('protoOverlay').classList.remove('open');
  document.getElementById('protoSheet').classList.remove('open');
}
function setProtocol(proto) {
  currentProtocol = proto;
  document.getElementById('protoLabel').textContent = proto === 'openvpn' ? 'OpenVPN' : 'V2Ray';
  closeProtoSheet();
}

// ========== Menu Sheet ==========
function openMenu() {
  document.getElementById('menuOverlay').classList.add('open');
  document.getElementById('menuSheet').classList.add('open');
}
function closeMenu() {
  document.getElementById('menuOverlay').classList.remove('open');
  document.getElementById('menuSheet').classList.remove('open');
}

// ========== Sub Pages ==========
function openPage(pageId) {
  document.getElementById(pageId).classList.add('open');
  // load page content
  if (pageId === 'serversPage') loadServersList();
  if (pageId === 'subsPage') renderSubs();
  if (pageId === 'activationPage') loadActivationPage();
  if (pageId === 'settingsPage') loadSettingsPage();
  if (pageId === 'downloadsPage') loadDownloads();
}
function closePage(pageId) {
  document.getElementById(pageId).classList.remove('open');
}

// ========== Servers Page ==========
async function loadProfiles() {
  try {
    profiles = await window.go.main.App.GetProfiles() || [];
    selectedServerID = await window.go.main.App.GetSelectedID();
    updateServerCard();
  } catch (e) {
    profiles = [];
  }
}

function updateServerCard() {
  const p = profiles.find(p => p.id === selectedServerID);
  if (p) {
    document.getElementById('serverFlag').textContent = getFlag(p.name);
    document.getElementById('serverDetail').textContent = p.name;
  } else {
    document.getElementById('serverFlag').textContent = '🌐';
    document.getElementById('serverDetail').textContent = 'سرور انتخاب نشده';
  }
}

function loadServersList() {
  const container = document.getElementById('serversList');
  if (profiles.length === 0) {
    container.innerHTML = '<div class="empty-msg">سروری اضافه نشده<br>ابتدا ساب اضافه کنید</div>';
    return;
  }

  const engine = currentProtocol === 'openvpn' ? 'openvpn' : 'xray';
  const filtered = profiles.filter(p => p.engine === engine);

  if (filtered.length === 0) {
    container.innerHTML = `<div class="empty-msg">سرور ${engine === 'openvpn' ? 'OpenVPN' : 'V2Ray'} موجود نیست</div>`;
    return;
  }

  container.innerHTML = filtered.map(p => `
    <div class="server-item ${p.id === selectedServerID ? 'selected' : ''}" onclick="selectServer('${p.id}')">
      <span class="si-flag">${getFlag(p.name)}</span>
      <div class="si-info">
        <div class="si-name">${escHTML(p.name)}</div>
        <div class="si-detail">${p.engine}</div>
      </div>
    </div>
  `).join('');
}

function selectServer(id) {
  selectedServerID = id;
  updateServerCard();
  closePage('serversPage');
  showToast('سرور انتخاب شد');
}

// ========== Subscriptions Page ==========
async function loadSubs() {
  try {
    subscriptions = await window.go.main.App.GetSubscriptions() || [];
  } catch (e) {
    subscriptions = [];
  }
}

function renderSubs() {
  const container = document.getElementById('subsList');
  if (subscriptions.length === 0) {
    container.innerHTML = '<div class="empty-msg">ساب‌اسکریپشنی اضافه نشده</div>';
    return;
  }
  container.innerHTML = subscriptions.map(s => `
    <div class="sub-item">
      <span class="sub-name">${escHTML(s.name)}</span>
      <button class="sub-update-btn" onclick="updateSub('${s.id}')">بروزرسانی</button>
      <button class="sub-delete-btn" onclick="deleteSub('${s.id}')">حذف</button>
    </div>
  `).join('');
}

async function addSub() {
  const name = document.getElementById('subName').value.trim();
  const url = document.getElementById('subUrl').value.trim();
  if (!name || !url) {
    showToast('نام و لینک را وارد کنید');
    return;
  }
  try {
    const r = await window.go.main.App.AddSubscription(name, url);
    if (r.ok) {
      showToast('ساب اضافه شد');
      document.getElementById('subName').value = '';
      document.getElementById('subUrl').value = '';
      await loadSubs();
      renderSubs();
    } else {
      showToast(r.message);
    }
  } catch (e) {
    showToast('خطا');
  }
}

async function updateSub(id) {
  showToast('در حال بروزرسانی...');
  try {
    const r = await window.go.main.App.UpdateSubscription(id);
    if (r.ok) {
      showToast(`${r.count} سرور بروزرسانی شد`);
      await loadProfiles();
    } else {
      showToast(r.message);
    }
  } catch (e) {
    showToast('خطا');
  }
}

async function deleteSub(id) {
  try {
    await window.go.main.App.DeleteSubscription(id);
    showToast('ساب حذف شد');
    await loadSubs();
    renderSubs();
    await loadProfiles();
  } catch (e) {
    showToast('خطا');
  }
}

// ========== Activation Page ==========
async function loadActivation() {
  try {
    const info = await window.go.main.App.GetActivationInfo();
    const row = document.getElementById('activationRow');
    const actText = document.getElementById('actText');
    if (info.activated) {
      row.classList.add('active');
      actText.textContent = `فعال · ${info.remaining} روز`;
    } else {
      row.classList.remove('active');
      actText.textContent = 'فعال نشده';
    }
  } catch (e) { /* first run */ }
}

async function loadActivationPage() {
  try {
    const code = await window.go.main.App.GetDeviceCode();
    document.getElementById('deviceCode').textContent = code || '---';
  } catch (e) {
    document.getElementById('deviceCode').textContent = '---';
  }

  try {
    const info = await window.go.main.App.GetActivationInfo();
    const statusEl = document.getElementById('actStatus');
    if (info.activated) {
      statusEl.textContent = `فعال تا ${info.expiry} · ${info.remaining} روز`;
      statusEl.style.color = 'var(--good)';
    } else {
      statusEl.textContent = 'فعال نشده';
      statusEl.style.color = 'var(--bad)';
    }
  } catch (e) { /* ignore */ }
}

function copyDeviceCode() {
  const code = document.getElementById('deviceCode').textContent;
  if (code && code !== '---') {
    if (window.runtime) {
      window.runtime.ClipboardSetText(code);
    } else {
      navigator.clipboard.writeText(code);
    }
    showToast('کپی شد');
  }
}

function openBot() {
  if (window.runtime) {
    window.runtime.BrowserOpenURL('https://t.me/IranUnlockedBot');
  } else {
    window.open('https://t.me/IranUnlockedBot');
  }
}

async function pasteCode() {
  try {
    let text = '';
    if (window.runtime) {
      text = await window.runtime.ClipboardGetText();
    } else {
      text = await navigator.clipboard.readText();
    }
    if (text) {
      document.getElementById('actInput').value = text.trim();
    }
  } catch (e) {
    showToast('دسترسی به کلیپبورد ممکن نشد');
  }
}

async function activateCode() {
  const code = document.getElementById('actInput').value.trim();
  if (!code) {
    showToast('کد را وارد کنید');
    return;
  }
  try {
    const r = await window.go.main.App.Activate(code);
    if (r.ok) {
      showToast(`فعال شد · ${r.days} روز`);
      await loadActivation();
      await loadActivationPage();
    } else {
      showToast(r.message);
    }
  } catch (e) {
    showToast('خطا در فعال‌سازی');
  }
}

// ========== Settings Page ==========
async function loadSettings() {
  try {
    const s = await window.go.main.App.GetSettings();
    currentProtocol = s.engine === 'openvpn' ? 'openvpn' : 'v2ray';
    document.getElementById('protoLabel').textContent = currentProtocol === 'openvpn' ? 'OpenVPN' : 'V2Ray';
  } catch (e) { /* ignore */ }
}

function loadSettingsPage() {
  window.go.main.App.GetSettings().then(s => {
    document.getElementById('setKillSwitch').checked = s.killSwitch;
    document.getElementById('setAutoReconnect').checked = s.autoReconnect;
    document.getElementById('setAutoStart').checked = s.autoStart;
  }).catch(() => {});
}

async function saveSettings() {
  const s = {
    killSwitch: document.getElementById('setKillSwitch').checked,
    autoReconnect: document.getElementById('setAutoReconnect').checked,
    autoStart: document.getElementById('setAutoStart').checked,
    engine: currentProtocol === 'openvpn' ? 'openvpn' : 'xray',
    language: 'fa',
  };
  try {
    await window.go.main.App.SaveSettings(s);
    showToast('تنظیمات ذخیره شد');
    closePage('settingsPage');
  } catch (e) {
    showToast('خطا');
  }
}

// ========== Downloads Page ==========
async function loadDownloads() {
  const container = document.getElementById('downloadsList');
  container.innerHTML = '<div class="empty-msg">در حال بارگذاری...</div>';

  try {
    const downloads = await window.go.main.App.GetDownloads();
    if (!downloads || downloads.length === 0) {
      container.innerHTML = '<div class="empty-msg">فایلی موجود نیست</div>';
      return;
    }
    container.innerHTML = downloads.map(d => `
      <div class="dl-item">
        <span class="dl-name">${escHTML(d.name || d.filename)}</span>
        <span class="dl-size">${formatBytes(d.size || 0)}</span>
        <button onclick="downloadFile('${escAttr(d.url)}', '${escAttr(d.filename)}')">دانلود</button>
      </div>
    `).join('');
  } catch (e) {
    container.innerHTML = '<div class="empty-msg">خطا در بارگذاری</div>';
  }
}

async function downloadFile(url, filename) {
  showToast('در حال دانلود...');
  try {
    await window.go.main.App.DownloadFile(url, filename);
    showToast('دانلود شد');
  } catch (e) {
    showToast('خطا در دانلود');
  }
}

// ========== Feedback ==========
async function sendFeedback() {
  const msg = document.getElementById('fbMessage').value.trim();
  if (!msg) {
    showToast('پیام خالی است');
    return;
  }
  try {
    const r = await window.go.main.App.SendFeedback(msg);
    if (r.ok) {
      showToast('بازخورد ارسال شد');
      document.getElementById('fbMessage').value = '';
      closePage('feedbackPage');
    } else {
      showToast(r.message);
    }
  } catch (e) {
    showToast('خطا');
  }
}

// ========== Helpers ==========
function showToast(msg) {
  const el = document.getElementById('toast');
  el.textContent = msg;
  el.classList.add('show');
  setTimeout(() => el.classList.remove('show'), 2500);
}

function escHTML(str) {
  const d = document.createElement('div');
  d.textContent = str || '';
  return d.innerHTML;
}

function escAttr(str) {
  return (str || '').replace(/'/g, "\\'").replace(/"/g, '\\"');
}

// Map country names/keywords to flag emoji
function getFlag(name) {
  if (!name) return '🌐';
  const n = name.toLowerCase();
  const flags = {
    'us': '🇺🇸', 'united states': '🇺🇸', 'america': '🇺🇸',
    'uk': '🇬🇧', 'united kingdom': '🇬🇧', 'england': '🇬🇧',
    'de': '🇩🇪', 'germany': '🇩🇪',
    'fr': '🇫🇷', 'france': '🇫🇷',
    'nl': '🇳🇱', 'netherlands': '🇳🇱',
    'ca': '🇨🇦', 'canada': '🇨🇦',
    'jp': '🇯🇵', 'japan': '🇯🇵',
    'sg': '🇸🇬', 'singapore': '🇸🇬',
    'au': '🇦🇺', 'australia': '🇦🇺',
    'se': '🇸🇪', 'sweden': '🇸🇪',
    'fi': '🇫🇮', 'finland': '🇫🇮',
    'tr': '🇹🇷', 'turkey': '🇹🇷',
    'ir': '🇮🇷', 'iran': '🇮🇷',
    'ru': '🇷🇺', 'russia': '🇷🇺',
    'in': '🇮🇳', 'india': '🇮🇳',
    'kr': '🇰🇷', 'korea': '🇰🇷',
    'hk': '🇭🇰', 'hong kong': '🇭🇰',
    'it': '🇮🇹', 'italy': '🇮🇹',
    'es': '🇪🇸', 'spain': '🇪🇸',
    'br': '🇧🇷', 'brazil': '🇧🇷',
    'ch': '🇨🇭', 'switzerland': '🇨🇭',
    'at': '🇦🇹', 'austria': '🇦🇹',
    'pl': '🇵🇱', 'poland': '🇵🇱',
    'ie': '🇮🇪', 'ireland': '🇮🇪',
    'ae': '🇦🇪', 'uae': '🇦🇪', 'emirates': '🇦🇪',
  };

  for (const [key, flag] of Object.entries(flags)) {
    if (n.includes(key)) return flag;
  }
  return '🌐';
}
