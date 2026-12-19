// IranUnlocked Windows — Frontend Logic
// Communicates with Go backend via Wails runtime bindings

let currentPage = null;
let connected = false;
let selectedId = null;
let profiles = [];
let durationTimer = null;

// ============ Initialization ============

document.addEventListener('DOMContentLoaded', async () => {
  await loadActivationInfo();
  await loadProfiles();
  await loadSettings();

  // Listen for VPN status events from Go backend
  if (window.runtime) {
    window.runtime.EventsOn('vpn:status', onVPNStatus);
    window.runtime.EventsOn('health:result', onHealthResult);
    window.runtime.EventsOn('health:done', onHealthDone);
  }
});

// ============ Activation ============

async function loadActivationInfo() {
  try {
    const info = await window.go.main.App.GetActivationInfo();
    updateActivationUI(info);
  } catch (e) {
    console.error('loadActivationInfo:', e);
  }
}

function updateActivationUI(info) {
  const badge = document.getElementById('activationBadge');
  const text = document.getElementById('activationText');
  if (info.activated) {
    badge.textContent = `${info.remaining} روز`;
    badge.classList.add('active');
    if (text) text.textContent = `✅ فعال تا ${info.expiry} — ${info.remaining} روز باقی‌مانده`;
  } else {
    badge.textContent = 'غیرفعال';
    badge.classList.remove('active');
    if (text) text.textContent = '❌ غیرفعال';
  }
}

async function activate() {
  const code = document.getElementById('activationCode').value.trim();
  if (!code) return;
  const result = document.getElementById('activationResult');
  result.textContent = 'در حال بررسی...';
  try {
    const res = await window.go.main.App.Activate(code);
    if (res.ok) {
      result.textContent = `✅ فعال شد — ${res.days} روز تا ${res.expiry}`;
      result.style.color = '#66BB6A';
      await loadActivationInfo();
    } else {
      result.textContent = `❌ ${res.message}`;
      result.style.color = '#EF5350';
    }
  } catch (e) {
    result.textContent = `❌ ${e}`;
    result.style.color = '#EF5350';
  }
}

// ============ VPN Connection ============

async function toggleConnect() {
  if (connected) {
    await window.go.main.App.Disconnect();
  } else {
    if (!selectedId) {
      alert('لطفاً ابتدا یک سرور انتخاب کنید');
      return;
    }
    await window.go.main.App.Connect(selectedId);
  }
}

function onVPNStatus(status) {
  connected = status.connected;
  const icon = document.getElementById('vpnIcon');
  const text = document.getElementById('vpnStatusText');
  const server = document.getElementById('vpnServerName');
  const btn = document.getElementById('connectBtn');
  const duration = document.getElementById('vpnDuration');

  if (status.connecting) {
    icon.className = 'vpn-icon connecting';
    text.textContent = 'در حال اتصال...';
    server.textContent = status.serverName || '';
    btn.textContent = 'لغو';
    btn.classList.add('connected');
    return;
  }

  if (status.connected) {
    icon.className = 'vpn-icon connected';
    text.textContent = 'متصل';
    server.textContent = status.serverName;
    btn.textContent = 'قطع اتصال';
    btn.classList.add('connected');
    startDurationTimer();
  } else {
    icon.className = 'vpn-icon disconnected';
    text.textContent = status.error ? `خطا: ${status.error}` : 'قطع شده';
    server.textContent = status.serverName || 'سرور انتخاب نشده';
    btn.textContent = 'اتصال';
    btn.classList.remove('connected');
    duration.textContent = '';
    stopDurationTimer();
  }
}

function startDurationTimer() {
  stopDurationTimer();
  const start = Date.now();
  const el = document.getElementById('vpnDuration');
  durationTimer = setInterval(() => {
    const secs = Math.floor((Date.now() - start) / 1000);
    const h = String(Math.floor(secs / 3600)).padStart(2, '0');
    const m = String(Math.floor((secs % 3600) / 60)).padStart(2, '0');
    const s = String(secs % 60).padStart(2, '0');
    el.textContent = `${h}:${m}:${s}`;
  }, 1000);
}

function stopDurationTimer() {
  if (durationTimer) { clearInterval(durationTimer); durationTimer = null; }
}

// ============ Profiles / Servers ============

async function loadProfiles() {
  try {
    profiles = await window.go.main.App.GetProfiles() || [];
    selectedId = await window.go.main.App.GetSelectedID();
    renderServerList();
    renderServersPage();
  } catch (e) {
    console.error('loadProfiles:', e);
  }
}

function renderServerList() {
  const list = document.getElementById('serverList');
  if (!profiles.length) {
    list.innerHTML = '<div class="empty-state">سروری اضافه نشده</div>';
    return;
  }
  // Show up to 5 servers on main page
  const show = profiles.slice(0, 5);
  list.innerHTML = show.map(p => `
    <div class="server-item ${p.id === selectedId ? 'selected' : ''}" onclick="selectServer('${p.id}')">
      <div class="server-dot ${p.engine}"></div>
      <span class="server-name">${esc(p.name)}</span>
      <span class="server-engine">${p.engine.toUpperCase()}</span>
    </div>
  `).join('');
}

function renderServersPage() {
  const list = document.getElementById('serversFullList');
  if (!profiles.length) {
    list.innerHTML = '<div class="empty-state">سروری اضافه نشده</div>';
    return;
  }
  list.innerHTML = profiles.map(p => `
    <div class="list-item">
      <div class="list-item-info">
        <div class="list-item-title">${esc(p.name)}</div>
        <div class="list-item-subtitle">${p.engine.toUpperCase()}${p.subId ? ' — اشتراک' : ''}</div>
      </div>
      <div class="list-item-actions">
        <button class="icon-btn" onclick="selectServer('${p.id}'); hidePage();" title="انتخاب">✓</button>
        <button class="icon-btn danger" onclick="deleteProfile('${p.id}')" title="حذف">✕</button>
      </div>
    </div>
  `).join('');
}

function selectServer(id) {
  selectedId = id;
  renderServerList();
  const p = profiles.find(x => x.id === id);
  if (p) {
    document.getElementById('vpnServerName').textContent = p.name;
  }
}

async function deleteProfile(id) {
  if (!confirm('آیا از حذف این سرور مطمئنید؟')) return;
  await window.go.main.App.DeleteProfile(id);
  await loadProfiles();
}

// ============ Subscriptions ============

async function loadSubs() {
  try {
    const subs = await window.go.main.App.GetSubscriptions() || [];
    const list = document.getElementById('subsList');
    if (!subs.length) {
      list.innerHTML = '<div class="empty-state">اشتراکی اضافه نشده</div>';
      return;
    }
    list.innerHTML = subs.map(s => `
      <div class="list-item">
        <div class="list-item-info">
          <div class="list-item-title">${esc(s.name)}</div>
          <div class="list-item-subtitle" dir="ltr" style="font-size:10px">${esc(s.url)}</div>
        </div>
        <div class="list-item-actions">
          <button class="icon-btn" onclick="updateSub('${s.id}')" title="بروزرسانی">🔄</button>
          <button class="icon-btn danger" onclick="deleteSub('${s.id}')" title="حذف">✕</button>
        </div>
      </div>
    `).join('');
  } catch (e) {
    console.error('loadSubs:', e);
  }
}

async function addSub() {
  const name = document.getElementById('subName').value.trim();
  const url = document.getElementById('subURL').value.trim();
  if (!name || !url) return;
  const res = await window.go.main.App.AddSubscription(name, url);
  if (res.ok) {
    document.getElementById('subName').value = '';
    document.getElementById('subURL').value = '';
    await loadSubs();
    await loadProfiles();
  } else {
    alert(res.message);
  }
}

async function updateSub(id) {
  const res = await window.go.main.App.UpdateSubscription(id);
  if (res.ok) {
    alert(`✅ ${res.count} سرور بروزرسانی شد`);
    await loadProfiles();
  } else {
    alert(`❌ ${res.message}`);
  }
}

async function deleteSub(id) {
  if (!confirm('آیا از حذف این اشتراک مطمئنید؟')) return;
  await window.go.main.App.DeleteSubscription(id);
  await loadSubs();
  await loadProfiles();
}

// ============ Settings ============

async function loadSettings() {
  try {
    const s = await window.go.main.App.GetSettings();
    document.getElementById('settEngine').value = s.engine;
    document.getElementById('settKillSwitch').checked = s.killSwitch;
    document.getElementById('settAutoReconnect').checked = s.autoReconnect;
    document.getElementById('settAutoStart').checked = s.autoStart;
  } catch (e) {
    console.error('loadSettings:', e);
  }
}

async function saveSettings() {
  const s = {
    engine: document.getElementById('settEngine').value,
    killSwitch: document.getElementById('settKillSwitch').checked,
    autoReconnect: document.getElementById('settAutoReconnect').checked,
    autoStart: document.getElementById('settAutoStart').checked,
    language: 'fa',
  };
  await window.go.main.App.SaveSettings(s);
  alert('✅ ذخیره شد');
}

// ============ Feedback ============

async function sendFeedback() {
  const msg = document.getElementById('feedbackMsg').value.trim();
  if (!msg) return;
  const result = document.getElementById('feedbackResult');
  result.textContent = 'در حال ارسال...';
  try {
    const res = await window.go.main.App.SendFeedback(msg);
    if (res.ok) {
      result.textContent = '✅ بازخورد ارسال شد';
      result.style.color = '#66BB6A';
      document.getElementById('feedbackMsg').value = '';
    } else {
      result.textContent = `❌ ${res.message}`;
      result.style.color = '#EF5350';
    }
  } catch (e) {
    result.textContent = `❌ ${e}`;
    result.style.color = '#EF5350';
  }
}

// ============ Downloads ============

async function loadDownloads() {
  const list = document.getElementById('downloadsList');
  list.innerHTML = '<div class="empty-state">در حال بارگذاری...</div>';
  try {
    const items = await window.go.main.App.GetDownloads();
    if (!items || !items.length) {
      list.innerHTML = '<div class="empty-state">فایلی برای دانلود نیست</div>';
      return;
    }
    list.innerHTML = items.map(d => `
      <div class="list-item">
        <div class="list-item-info">
          <div class="list-item-title">📄 ${esc(d.name)}</div>
          <div class="list-item-subtitle">${d.date || ''}</div>
        </div>
        <button class="icon-btn" onclick="downloadFile('${esc(d.url)}', '${esc(d.filename)}')" title="دانلود">⬇</button>
      </div>
    `).join('');
  } catch (e) {
    list.innerHTML = `<div class="empty-state">❌ ${e}</div>`;
  }
}

async function downloadFile(url, filename) {
  try {
    await window.go.main.App.DownloadFile(url, filename);
    alert('✅ دانلود شد');
  } catch (e) {
    alert(`❌ ${e}`);
  }
}

// ============ Health Check ============

async function startHealthCheck() {
  const container = document.getElementById('healthResults');
  if (!profiles.length) {
    container.innerHTML = '<div class="empty-state">سروری وجود ندارد</div>';
    return;
  }
  // Show all as pending
  container.innerHTML = profiles.map(p => `
    <div class="health-item" id="health-${p.id}">
      <div class="health-dot pending"></div>
      <span class="health-name">${esc(p.name)}</span>
      <span class="health-ping">...</span>
    </div>
  `).join('');

  const ids = profiles.map(p => p.id);
  await window.go.main.App.CheckServerHealth(ids);
}

function onHealthResult(result) {
  const el = document.getElementById(`health-${result.id}`);
  if (!el) return;
  const dot = el.querySelector('.health-dot');
  const ping = el.querySelector('.health-ping');
  if (result.ok) {
    dot.className = 'health-dot ok';
    ping.textContent = `${result.ping}ms`;
  } else {
    dot.className = 'health-dot fail';
    ping.textContent = result.error || 'خطا';
  }
}

function onHealthDone() {
  // All done
}

// ============ Page Navigation ============

function showPage(name) {
  if (currentPage) hidePage();
  const page = document.getElementById(`page-${name}`);
  if (!page) return;
  currentPage = page;
  page.classList.remove('hidden');
  requestAnimationFrame(() => page.classList.add('visible'));

  // Load data for the page
  if (name === 'subs') loadSubs();
  if (name === 'downloads') loadDownloads();
  if (name === 'servers') renderServersPage();
}

function hidePage() {
  if (!currentPage) return;
  currentPage.classList.remove('visible');
  currentPage.classList.add('hidden');
  currentPage = null;
}

// Close page on Escape key
document.addEventListener('keydown', e => {
  if (e.key === 'Escape' && currentPage) hidePage();
});

// ============ Utilities ============

function esc(s) {
  if (!s) return '';
  const d = document.createElement('div');
  d.textContent = s;
  return d.innerHTML;
}
