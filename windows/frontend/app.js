/* IranUnlocked Windows — Frontend Logic */
/* Wails runtime bindings: window.go.main.App.MethodName() */

// ========== State ==========
let vpnState = 'off'; // 'off' | 'connecting' | 'on'
let timerInterval = null;
let connectTime = 0;
let currentProtocol = 'openvpn'; // 'v2ray' | 'openvpn'
let selectedServerID = '';
let profiles = [];
let subscriptions = [];
let currentLang = 'fa'; // 'fa' | 'en'
let currentTheme = 'dark'; // 'dark' | 'light'
let statsInterval = null;
let freeSubsEnabled = false;
let freeSubs = []; // individual free subs list
const pingCache = {}; // { serverID: { ms: number, time: timestamp } }
const PING_CACHE_TTL = 5 * 60 * 1000; // 5 minutes
let sortByPing = false;
let autoConnectMode = 'first'; // 'first' | 'best'
let isPingingAll = false;

// ========== i18n ==========
const i18n = {
  fa: {
    disconnected: 'قطع شده',
    connected: 'متصل شد',
    connecting: 'در حال اتصال...',
    no_server: 'سرور انتخاب نشده',
    change: 'تغییر',
    refresh_sub: 'بروزرسانی ساب',
    refresh_subs: 'بروزرسانی ساب',
    auto_connect: 'اتصال خودکار',
    not_activated: 'فعال نشده',
    menu: 'منو',
    servers: 'سرورها',
    subscriptions: 'ساب‌اسکریپشن‌ها',
    activation: 'فعال‌سازی',
    settings: 'تنظیمات',
    downloads: 'دانلودها',
    feedback: 'ارسال بازخورد',
    telegram_channel: 'کانال تلگرام',
    help: 'راهنما',
    share_app: 'اشتراک‌گذاری',
    share_app_sub: 'معرفی به دوستان',
    protocol: 'پروتکل',
    appearance: 'ظاهر',
    language: 'زبان',
    theme: 'تم',
    connection: 'اتصال',
    bypass_iran: 'عبور ترافیک ایران',
    bypass_iran_desc: 'ترافیک سایت‌های ایرانی از VPN عبور نمی‌کند',
    block_quic: 'مسدود کردن QUIC',
    block_quic_desc: 'ترافیک QUIC را مسدود می‌کند تا از VPN عبور کند',
    block_ads: 'مسدود کردن تبلیغات',
    auto_reconnect: 'اتصال مجدد خودکار',
    auto_reconnect_desc: 'در صورت قطع اتصال، دوباره متصل می‌شود',
    kill_switch_desc: 'در صورت قطع VPN، اینترنت قطع می‌شود',
    auto_start: 'اجرا در استارت‌آپ',
    auto_start_desc: 'برنامه با روشن شدن ویندوز اجرا می‌شود',
    auto_update_subs: 'بروزرسانی خودکار ساب‌ها',
    advanced: 'پیشرفته',
    dns_servers: 'سرورهای DNS',
    ping_url: 'آدرس پینگ',
    about: 'درباره',
    update_notify: 'اطلاع‌رسانی بروزرسانی',
    check_update: 'بررسی بروزرسانی',
    save: 'ذخیره',
    download: 'دانلود',
    upload: 'آپلود',
    ping: 'پینگ',
    device_code: 'کد دستگاه',
    copy: 'کپی',
    get_code: 'دریافت کد از ربات',
    paste: 'پیست',
    activate: 'فعال‌سازی',
    activate_btn: 'فعال‌سازی',
    free_subs: 'ساب‌های رایگان',
    act_help: 'کد دستگاه خود را کپی کنید و در ربات تلگرام وارد کنید تا کد فعال‌سازی دریافت کنید.',
    act_placeholder: 'کد فعال‌سازی را اینجا وارد کنید',
    sub_name: 'نام ساب',
    sub_url: 'لینک ساب',
    add: 'افزودن',
    update: 'بروزرسانی',
    update_v2ray: 'بروزرسانی V2Ray',
    update_ovpn: 'بروزرسانی OpenVPN',
    v2ray_subs: 'ساب‌های V2Ray',
    ovpn_subs: 'ساب‌های OpenVPN',
    delete: 'حذف',
    no_server_added: 'سروری اضافه نشده',
    add_sub_first: 'ابتدا ساب اضافه کنید',
    no_sub: 'ساب‌اسکریپشنی اضافه نشده',
    no_file: 'فایلی موجود نیست',
    loading: 'در حال بارگذاری...',
    fb_placeholder: 'پیام خود را بنویسید...',
    send: 'ارسال',
    // Toasts
    copied: 'کپی شد',
    saved: 'تنظیمات ذخیره شد',
    sub_added: 'ساب اضافه شد',
    sub_deleted: 'ساب حذف شد',
    server_selected: 'سرور انتخاب شد',
    already_connected: 'قبلاً متصل هستید',
    no_server_to_connect: 'سروری اضافه نشده',
    connect_error: 'خطا در اتصال',
    auto_connect_error: 'خطا در اتصال خودکار',
    updating: 'در حال بروزرسانی...',
    downloading: 'در حال دانلود...',
    downloaded: 'دانلود شد',
    fb_sent: 'بازخورد ارسال شد',
    fb_empty: 'پیام خالی است',
    enter_name_url: 'نام و لینک را وارد کنید',
    enter_code: 'کد را وارد کنید',
    act_error: 'خطا در فعال‌سازی',
    clipboard_error: 'دسترسی به کلیپبورد ممکن نشد',
    no_v2ray: 'سرور V2Ray موجود نیست',
    no_openvpn: 'سرور OpenVPN موجود نیست',
    all: 'همه',
    n_servers: 'سرور',
    error: 'خطا',
    servers_updated: ' سرور بروزرسانی شد',
    no_sub_added: 'سابی اضافه نشده',
    update_error: 'خطا در بروزرسانی',
    activated_days: 'فعال شد · {0} روز',
    active_until: 'فعال تا {0} · {1} روز',
    active_days: 'فعال · {0} روز',
    up_to_date: 'نسخه شما بروز است',
    new_version: 'نسخه جدید موجود است: {0}',
    checking_update: 'در حال بررسی...',
    // Help
    help_intro: 'راهنمای کامل کار با IranUnlocked. اگه جایی گیر کردی، این بخش رو بخون.',
    help_q1: 'دو موتور: V2Ray و OpenVPN',
    help_a1: 'این برنامه دو موتور داره. از نوار پایینِ صفحه‌ی اصلی بین V2Ray و OpenVPN جابه‌جا شو. هر موتور سرورها و ساب‌های خودش رو داره و جدا مدیریت می‌شه.',
    help_q2: 'فعال‌سازی',
    help_a2: 'برای استفاده باید برنامه رو با کد فعال‌سازی فعال کنی. هر کد مدت اعتبار مشخصی داره و بعد از انقضا باید دوباره فعال کنی. اگه تلگرام فیلتره، قبل از فعال‌سازی از بخش «پروکسی تلگرام» کمک بگیر.',
    help_q3: 'سرورها و اتصال خودکار',
    help_a3: 'تو صفحه‌ی سرورها می‌تونی سرور انتخاب کنی یا «اتصال خودکار» بزنی. دو حالت داره: «اولین پاسخ» سریع‌ترین سروری که جواب بده رو وصل می‌کنه، و «بهترین پینگ» همه رو تست و کم‌پینگ‌ترین رو انتخاب می‌کنه.',
    help_q4: 'افزودن کانفیگ',
    help_a4: 'کانفیگ رو از چند راه می‌تونی اضافه کنی: چسباندن متن کانفیگ، وارد کردن فایل (ovpn/conf/json) یا افزودن لینک ساب. کانفیگ‌های V2Ray، OpenVPN و WireGuard پشتیبانی می‌شن.',
    help_q5: 'ساب‌ها',
    help_a5: 'صفحه‌ی ساب‌ها دو بخش جدا داره: V2Ray و OpenVPN. هرکدوم دکمه‌ی به‌روزرسانی خودش رو داره تا جداگانه تازه بشن. ساب‌های رایگان به‌صورت پیش‌فرض خاموش‌ان و می‌تونی روشنشون کنی.',
    help_q6: 'پروکسی تلگرام',
    help_a6: 'چون تلگرام فیلتره و قبل از اتصال VPN لازمه، از بخش «پروکسی تلگرام» یه پروکسی سالم انتخاب کن. برنامه پینگ می‌گیره و بر اساس پینگ مرتب می‌کنه؛ با زدن روی هر پروکسی مستقیم تو تلگرام باز می‌شه.',
    help_q7: 'تنظیمات',
    help_a7: 'در تنظیمات می‌تونی این‌ها رو روشن/خاموش کنی: Kill Switch (قطع اینترنت هنگام قطع ناگهانی تونل)، اتصال مجدد خودکار، عبور ترافیک ایران، مسدود کردن QUIC و مسدود کردن تبلیغات.',
    help_q8: 'به‌روزرسانی برنامه',
    help_a8: 'برنامه به‌صورت خودکار وجود نسخه‌ی جدید رو بررسی می‌کنه. اگه نسخه‌ی تازه‌ای باشه بهت خبر می‌ده تا دانلود و نصب کنی.',
    telegram_proxy: 'پروکسی تلگرام',
    need_proxy_for_telegram: 'تلگرام باز نمی‌شود؟ پروکسی تلگرام',
    tg_proxy_loading: 'در حال دریافت پروکسی‌ها...',
    tg_proxy_empty: 'پروکسی‌ای یافت نشد',
    tg_proxy_pinging: 'در حال پینگ...',
    tg_proxy_timeout: 'بدون پاسخ',
    tg_proxy_ms: '{0} ms',
    cred_title: 'اطلاعات ورود OpenVPN',
    cred_user: 'نام کاربری',
    cred_pass: 'رمز عبور',
    cred_save: 'ذخیره و اتصال',
    cred_cancel: 'لغو',
    auth_failed: 'خطای احراز هویت — لطفاً نام کاربری و رمز عبور را بررسی کنید',
    first_responder: 'اولین پاسخ',
    best_ping: 'بهترین پینگ',
    ping_all: 'پینگ همه',
    sort_by_ping: 'مرتب‌سازی بر اساس پینگ',
    sort_default: 'ترتیب پیش‌فرض',
    refresh_servers: 'بروزرسانی سرورها',
    delete_failed: 'حذف سرورهای خراب',
    delete_all_servers: 'حذف همه سرورها',
    delete_server: 'حذف سرور',
    no_failed: 'سرور خرابی یافت نشد',
    deleted_n: '{0} سرور حذف شد',
    pinging: 'در حال پینگ...',
    auto_first: 'اولین سرور پاسخ‌دهنده',
    auto_best: 'بهترین پینگ',
    connecting_auto: 'اتصال خودکار...',
    no_responding: 'هیچ سروری پاسخ نداد',
    close_title: 'بستن برنامه',
    close_desc: 'برنامه بسته شود یا در پس‌زمینه اجرا شود؟',
    close_background: 'اجرا در پس‌زمینه',
    close_exit: 'خروج کامل',
    close_cancel: 'انصراف',
    version_label: 'نسخه',
  },
  en: {
    disconnected: 'Disconnected',
    connected: 'Connected',
    connecting: 'Connecting...',
    no_server: 'No server selected',
    change: 'Change',
    refresh_sub: 'Refresh Subs',
    refresh_subs: 'Refresh Subs',
    auto_connect: 'Auto Connect',
    not_activated: 'Not activated',
    menu: 'Menu',
    servers: 'Servers',
    subscriptions: 'Subscriptions',
    activation: 'Activation',
    settings: 'Settings',
    downloads: 'Downloads',
    feedback: 'Send Feedback',
    telegram_channel: 'Telegram Channel',
    help: 'Help',
    share_app: 'Share',
    share_app_sub: 'Invite friends',
    protocol: 'Protocol',
    appearance: 'Appearance',
    language: 'Language',
    theme: 'Theme',
    connection: 'Connection',
    bypass_iran: 'Bypass Iran Traffic',
    bypass_iran_desc: 'Iranian sites traffic bypasses VPN',
    block_quic: 'Block QUIC',
    block_quic_desc: 'Blocks QUIC traffic to go through VPN',
    block_ads: 'Block Ads',
    auto_reconnect: 'Auto Reconnect',
    auto_reconnect_desc: 'Reconnects automatically on disconnect',
    kill_switch_desc: 'Cuts internet if VPN disconnects',
    auto_start: 'Run at Startup',
    auto_start_desc: 'App launches with Windows startup',
    auto_update_subs: 'Auto Update Subs',
    advanced: 'Advanced',
    dns_servers: 'DNS Servers',
    ping_url: 'Ping URL',
    about: 'About',
    update_notify: 'Update Notification',
    check_update: 'Check Update',
    save: 'Save',
    download: 'Download',
    upload: 'Upload',
    ping: 'Ping',
    device_code: 'Device Code',
    copy: 'Copy',
    get_code: 'Get code from bot',
    paste: 'Paste',
    activate: 'Activate',
    activate_btn: 'Activate',
    free_subs: 'Free Subscriptions',
    act_help: 'Copy your device code and enter it in the Telegram bot to receive an activation code.',
    act_placeholder: 'Enter activation code here',
    sub_name: 'Sub name',
    sub_url: 'Sub link',
    add: 'Add',
    update: 'Update',
    update_v2ray: 'Update V2Ray',
    update_ovpn: 'Update OpenVPN',
    v2ray_subs: 'V2Ray Subs',
    ovpn_subs: 'OpenVPN Subs',
    delete: 'Delete',
    no_server_added: 'No servers added',
    add_sub_first: 'Add a subscription first',
    no_sub: 'No subscriptions added',
    no_file: 'No files available',
    loading: 'Loading...',
    fb_placeholder: 'Write your message...',
    send: 'Send',
    copied: 'Copied',
    saved: 'Settings saved',
    sub_added: 'Subscription added',
    sub_deleted: 'Subscription deleted',
    server_selected: 'Server selected',
    already_connected: 'Already connected',
    no_server_to_connect: 'No servers added',
    connect_error: 'Connection error',
    auto_connect_error: 'Auto connect error',
    updating: 'Updating...',
    downloading: 'Downloading...',
    downloaded: 'Downloaded',
    fb_sent: 'Feedback sent',
    fb_empty: 'Message is empty',
    enter_name_url: 'Enter name and URL',
    enter_code: 'Enter the code',
    act_error: 'Activation error',
    clipboard_error: 'Clipboard access denied',
    no_v2ray: 'No V2Ray servers',
    no_openvpn: 'No OpenVPN servers',
    all: 'All',
    n_servers: 'servers',
    error: 'Error',
    servers_updated: ' servers updated',
    no_sub_added: 'No subscriptions added',
    update_error: 'Update error',
    activated_days: 'Activated · {0} days',
    active_until: 'Active until {0} · {1} days',
    active_days: 'Active · {0} days',
    up_to_date: 'You are up to date',
    new_version: 'New version available: {0}',
    checking_update: 'Checking...',
    help_intro: 'Complete guide for using IranUnlocked. If you get stuck anywhere, read this section.',
    help_q1: 'Two Engines: V2Ray & OpenVPN',
    help_a1: 'This app has two engines. Switch between V2Ray and OpenVPN from the bottom bar on the main page. Each engine has its own servers and subscriptions, managed separately.',
    help_q2: 'Activation',
    help_a2: 'You need to activate the app with an activation code. Each code has a validity period and you\'ll need to reactivate after it expires. If Telegram is filtered, use the "Telegram Proxy" section first.',
    help_q3: 'Servers & Auto Connect',
    help_a3: 'On the servers page you can select a server or use "Auto Connect". It has two modes: "First Response" connects the fastest responding server, and "Best Ping" tests all and picks the lowest ping.',
    help_q4: 'Adding Configs',
    help_a4: 'You can add configs in several ways: paste config text, import a file (ovpn/conf/json) or add a subscription link. V2Ray, OpenVPN and WireGuard configs are supported.',
    help_q5: 'Subscriptions',
    help_a5: 'The subscriptions page has two separate sections: V2Ray and OpenVPN. Each has its own refresh button to update independently. Free subscriptions are off by default and can be toggled on.',
    help_q6: 'Telegram Proxy',
    help_a6: 'Since Telegram is filtered and you need it before connecting VPN, pick a working proxy from the "Telegram Proxy" section. The app pings and sorts them by latency; tapping opens it directly in Telegram.',
    help_q7: 'Settings',
    help_a7: 'In settings you can toggle: Kill Switch (cut internet if tunnel drops), auto reconnect, bypass Iran traffic, block QUIC, and block ads.',
    help_q8: 'App Updates',
    help_a8: 'The app automatically checks for new versions. If a new version is available, it will notify you to download and install it.',
    telegram_proxy: 'Telegram Proxy',
    need_proxy_for_telegram: 'Telegram won\'t open? Telegram Proxy',
    tg_proxy_loading: 'Loading proxies...',
    tg_proxy_empty: 'No proxies found',
    tg_proxy_pinging: 'Pinging...',
    tg_proxy_timeout: 'Timeout',
    tg_proxy_ms: '{0} ms',
    cred_title: 'OpenVPN Credentials',
    cred_user: 'Username',
    cred_pass: 'Password',
    cred_save: 'Save & Connect',
    cred_cancel: 'Cancel',
    auth_failed: 'Authentication failed — please check your credentials',
    first_responder: 'First Responder',
    best_ping: 'Best Ping',
    ping_all: 'Ping All',
    sort_by_ping: 'Sort by Ping',
    sort_default: 'Default Order',
    refresh_servers: 'Refresh Servers',
    delete_failed: 'Delete Failed',
    delete_all_servers: 'Delete All',
    delete_server: 'Delete Server',
    no_failed: 'No failed servers found',
    deleted_n: '{0} servers deleted',
    pinging: 'Pinging...',
    auto_first: 'First responding server',
    auto_best: 'Best ping server',
    connecting_auto: 'Auto connecting...',
    no_responding: 'No servers responded',
    close_title: 'Close App',
    close_desc: 'Close the app or keep running in background?',
    close_background: 'Run in Background',
    close_exit: 'Full Exit',
    close_cancel: 'Cancel',
    version_label: 'Version',
  }
};

function t(key) {
  return (i18n[currentLang] && i18n[currentLang][key]) || (i18n.fa[key]) || key;
}

function applyLanguage() {
  const isRTL = currentLang === 'fa';
  document.documentElement.lang = currentLang;
  document.documentElement.dir = isRTL ? 'rtl' : 'ltr';
  document.body.style.direction = isRTL ? 'rtl' : 'ltr';

  // Update all data-i18n elements
  document.querySelectorAll('[data-i18n]').forEach(el => {
    const key = el.getAttribute('data-i18n');
    el.textContent = t(key);
  });

  // Update specific static elements
  const changeBtn = document.getElementById('changeBtn');
  if (changeBtn) changeBtn.textContent = t('change');

  const fabLabels = document.querySelectorAll('.fab-label');
  if (fabLabels.length >= 2) {
    fabLabels[0].textContent = t('refresh_subs');
    fabLabels[1].textContent = t('auto_connect');
  }

  // Stats labels
  const statLabels = document.querySelectorAll('.stat-label');
  if (statLabels.length >= 3) {
    statLabels[0].textContent = t('download');
    statLabels[1].textContent = t('upload');
    statLabels[2].textContent = t('ping');
  }

  // Activation page
  const actHelp = document.querySelector('.act-help');
  if (actHelp) actHelp.textContent = t('act_help');
  const actInput = document.getElementById('actInput');
  if (actInput) actInput.placeholder = t('act_placeholder');

  // Sub inputs
  const subName = document.getElementById('subName');
  const subUrl = document.getElementById('subUrl');
  if (subName) subName.placeholder = t('sub_name');
  if (subUrl) subUrl.placeholder = t('sub_url');

  // Feedback
  const fbMsg = document.getElementById('fbMessage');
  if (fbMsg) fbMsg.placeholder = t('fb_placeholder');

  // Update toggle highlights
  const langFa = document.getElementById('langFa');
  const langEn = document.getElementById('langEn');
  if (langFa && langEn) {
    langFa.classList.toggle('active', currentLang === 'fa');
    langEn.classList.toggle('active', currentLang === 'en');
  }

  // Update status text based on current vpn state
  const statusEl = document.getElementById('statusText');
  if (vpnState === 'on') statusEl.textContent = t('connected');
  else if (vpnState === 'connecting') statusEl.textContent = t('connecting');
  else statusEl.textContent = t('disconnected');

  // Re-render activation row (bilingual)
  loadActivation();

  // Update server card
  updateServerCard();
}

function toggleLanguage() {
  currentLang = currentLang === 'fa' ? 'en' : 'fa';
  applyLanguage();
}

function toggleTheme() {
  currentTheme = currentTheme === 'dark' ? 'light' : 'dark';
  applyTheme();
}

function applyTheme() {
  if (currentTheme === 'light') {
    document.body.classList.add('theme-light');
  } else {
    document.body.classList.remove('theme-light');
  }
  const themeDark = document.getElementById('themeDark');
  const themeLight = document.getElementById('themeLight');
  if (themeDark && themeLight) {
    themeDark.classList.toggle('active', currentTheme === 'dark');
    themeLight.classList.toggle('active', currentTheme === 'light');
  }
}

// ========== Init ==========
document.addEventListener('DOMContentLoaded', async () => {
  await loadSettings();
  await loadActivation();
  await loadProfiles();
  await loadSubs();
  await checkStatus();
  await loadVersion();
  applyLanguage();
  applyTheme();
  setProtocol(currentProtocol); // ensure UI matches default protocol

  // Listen for events from Go backend
  if (window.runtime) {
    window.runtime.EventsOn('vpn:status', (status) => {
      handleStatusUpdate(status);
    });
    window.runtime.EventsOn('profiles:updated', async () => {
      await loadProfiles();
    });
    window.runtime.EventsOn('navigate', (page) => {
      openPage(page);
    });
    window.runtime.EventsOn('ovpn:auth-failed', (data) => {
      showToast(t('auth_failed'));
      if (data && data.profileId) {
        showCredDialog(data.profileId);
      }
    });
    window.runtime.EventsOn('close-requested', () => {
      showCloseDialog();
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
      showToast(t('error') + ': ' + e);
    }
    return;
  }

  if (!selectedServerID) {
    const profs = await window.go.main.App.GetProfiles();
    if (profs && profs.length > 0) {
      selectedServerID = profs[0].id;
    } else {
      showToast(t('no_server_to_connect'));
      return;
    }
  }

  // Check if OpenVPN profile needs auth-user-pass credentials
  try {
    const needsAuth = await window.go.main.App.CheckNeedsAuth(selectedServerID);
    if (needsAuth) {
      const creds = await window.go.main.App.GetCredentials(selectedServerID);
      if (!creds || !creds.username) {
        showCredDialog(selectedServerID);
        return;
      }
    }
  } catch (_) { /* not openvpn or method unavailable */ }

  setVpnState('connecting');
  try {
    const result = await window.go.main.App.Connect(selectedServerID);
    if (result.error) {
      setVpnState('off');
      showToast(result.error);
    }
  } catch (e) {
    setVpnState('off');
    showToast(t('connect_error'));
  }
}

function handleStatusUpdate(status) {
  if (status.connected) {
    setVpnState('on');
    // Keep showing country + protocol (not server name) on main card
    updateServerCard();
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
  document.body.className = 'state-' + state + (currentTheme === 'light' ? ' theme-light' : '');

  const statusEl = document.getElementById('statusText');
  const timerEl = document.getElementById('timer');

  if (state === 'on') {
    statusEl.textContent = t('connected');
    startTimer();
    startStatsPolling();
    updateActiveFlag();
  } else if (state === 'connecting') {
    statusEl.textContent = t('connecting');
    timerEl.textContent = '';
    stopTimer();
    stopStatsPolling();
  } else {
    statusEl.textContent = t('disconnected');
    timerEl.textContent = '· 00:00:00';
    stopTimer();
    stopStatsPolling();
    connectTime = 0;
    resetStats();
    hideActiveFlag();
  }
}

async function checkStatus() {
  try {
    const status = await window.go.main.App.GetStatus();
    if (status.connected) {
      setVpnState('on');
      connectTime = Math.floor(Date.now() / 1000) - (status.duration || 0);
      selectedServerID = await window.go.main.App.GetSelectedID();
      // Keep showing country + protocol (not server name) on main card
      updateServerCard();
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

// ========== Traffic Stats (Animated Water + Bars) ==========
const waterState = { dl: { level: 0, target: 0, phase: 0 }, ul: { level: 0, target: 0, phase: Math.PI }, ping: { phase: 0, envelope: 0.18, color: '#888' } };
let statsAnimFrame = null;

function updateStats(dl, ul, ping) {
  document.getElementById('dlValue').textContent = formatBytes(dl);
  document.getElementById('ulValue').textContent = formatBytes(ul);
  document.getElementById('pingValue').textContent = ping > 0 ? ping + ' ms' : '— ms';
  // Always show at least 15% water level when there's any traffic, so it's visible from the start
  waterState.dl.target = dl > 0 ? Math.max(0.15, Math.min(dl / 500000000, 1)) : 0;
  waterState.ul.target = ul > 0 ? Math.max(0.15, Math.min(ul / 100000000, 1)) : 0;
  waterState.ping.envelope = ping <= 0 ? 0.18 : Math.min(Math.max(ping / 1500, 0.18), 1);
  waterState.ping.color = ping <= 0 ? '#888' : ping < 400 ? '#1D9E75' : ping < 1000 ? '#EF9F27' : '#E24B4A';
  if (!statsAnimFrame) statsAnimFrame = requestAnimationFrame(drawStatsFrame);
}

function drawStatsFrame() {
  drawWaterCanvas('dlWater', waterState.dl, '#2E7DD1');
  drawWaterCanvas('ulWater', waterState.ul, '#9C27B0');
  drawPingCanvas('pingCanvas', waterState.ping);
  statsAnimFrame = requestAnimationFrame(drawStatsFrame);
}

function drawWaterCanvas(id, ws, baseColor) {
  const c = document.getElementById(id);
  if (!c) return;
  const ctx = c.getContext('2d');
  const w = c.offsetWidth; const h = c.offsetHeight;
  c.width = w * devicePixelRatio; c.height = h * devicePixelRatio;
  ctx.scale(devicePixelRatio, devicePixelRatio);
  ctx.clearRect(0, 0, w, h);
  ws.level += (ws.target - ws.level) * 0.08;
  ws.phase += 0.06;
  const surfaceY = h * (1 - ws.level);
  const amp = 3;
  ctx.beginPath();
  ctx.moveTo(0, surfaceY);
  for (let x = 0; x <= w; x += 4) {
    ctx.lineTo(x, surfaceY + amp * Math.sin((x / w) * 4 * Math.PI + ws.phase));
  }
  ctx.lineTo(w, h); ctx.lineTo(0, h); ctx.closePath();
  ctx.fillStyle = baseColor + '55';
  ctx.fill();
  // Brighter surface line
  ctx.beginPath();
  ctx.moveTo(0, surfaceY);
  for (let x = 0; x <= w; x += 4) {
    ctx.lineTo(x, surfaceY + amp * Math.sin((x / w) * 4 * Math.PI + ws.phase));
  }
  ctx.strokeStyle = baseColor + 'AA';
  ctx.lineWidth = 1.5;
  ctx.stroke();
}

function drawPingCanvas(id, ps) {
  const c = document.getElementById(id);
  if (!c) return;
  const ctx = c.getContext('2d');
  const w = c.offsetWidth; const h = c.offsetHeight;
  c.width = w * devicePixelRatio; c.height = h * devicePixelRatio;
  ctx.scale(devicePixelRatio, devicePixelRatio);
  ctx.clearRect(0, 0, w, h);
  ps.phase += 0.12;
  const n = 5; const gap = 3; const bw = (w - gap * (n - 1)) / n;
  ctx.fillStyle = ps.color;
  for (let i = 0; i < n; i++) {
    const a = 0.5 + 0.5 * Math.sin(ps.phase + i * 0.9);
    const bh = Math.max(h * ps.envelope * (0.45 + 0.55 * a), 3);
    const x = i * (bw + gap);
    ctx.beginPath();
    ctx.roundRect(x, h - bh, bw, bh, 2);
    ctx.fill();
  }
}

function resetStats() { updateStats(0, 0, 0); }

function startStatsPolling() {
  stopStatsPolling();
  pollStats();
  statsInterval = setInterval(pollStats, 2000);
}

function stopStatsPolling() {
  if (statsInterval) {
    clearInterval(statsInterval);
    statsInterval = null;
  }
}

async function pollStats() {
  try {
    const s = await window.go.main.App.GetTrafficStats();
    if (s) updateStats(s.download || 0, s.upload || 0, s.ping || 0);
  } catch (_) {}
}

function updateActiveFlag() {
  const p = profiles.find(p => p.id === selectedServerID);
  const card = document.getElementById('serverCard');
  if (p && card) {
    const cc = getCountryCode(p.name, p.country);
    const colors = cc ? (countryColors[cc] || ['#333','#555']) : ['#333','#555'];
    card.style.background = `linear-gradient(135deg, ${colors[0]}cc, ${colors[1] || colors[0]}cc)`;
  }
}

function hideActiveFlag() {
  const card = document.getElementById('serverCard');
  if (card) card.style.background = '';
}

function formatBytes(bytes) {
  if (bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  let i = 0;
  let val = bytes;
  while (val >= 1024 && i < units.length - 1) { val /= 1024; i++; }
  return val.toFixed(i === 0 ? 0 : 1) + ' ' + units[i];
}

// ========== Auto Connect ==========
async function autoConnect() {
  if (vpnState === 'on') {
    showToast(t('already_connected'));
    return;
  }
  const profs = await window.go.main.App.GetProfiles();
  if (!profs || profs.length === 0) {
    showToast(t('no_server_to_connect'));
    return;
  }
  const engine = currentProtocol === 'openvpn' ? 'openvpn' : 'xray';
  const candidates = profs.filter(p => p.engine === engine);
  if (candidates.length === 0) {
    showToast(t('no_server_to_connect'));
    return;
  }

  setVpnState('connecting');

  // "First Response" mode: ping all, connect to first that responds
  const pingPromises = candidates.map(async (p) => {
    try {
      const ms = await window.go.main.App.PingProfile(p.id);
      return { id: p.id, ping: ms };
    } catch (_) {
      return { id: p.id, ping: -1 };
    }
  });

  try {
    const results = await Promise.all(pingPromises);
    const reachable = results.filter(r => r.ping > 0).sort((a, b) => a.ping - b.ping);
    const best = reachable.length > 0 ? reachable[0] : results[0];
    selectedServerID = best.id;

    const result = await window.go.main.App.Connect(selectedServerID);
    if (result.error) {
      setVpnState('off');
      showToast(result.error);
    }
  } catch (e) {
    setVpnState('off');
    showToast(t('auto_connect_error'));
  }
}

// ========== Refresh Subs ==========
async function refreshSubs() {
  const fab = document.getElementById('refreshSubFab');
  fab.style.animation = 'spin-ring 1s linear infinite';
  try {
    // Update only the current engine's subs (like Android app)
    const engine = currentProtocol === 'openvpn' ? 'openvpn' : 'v2ray';
    const r = await window.go.main.App.UpdateEngineSubs(engine);
    if (r.ok) {
      showToast(r.count > 0 ? r.count + t('servers_updated') : t('no_sub_added'));
    } else {
      showToast(r.message);
    }
    await loadProfiles();
  } catch (e) {
    showToast(t('update_error'));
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

// ========== Telegram ==========
function openTelegramChannel() {
  try {
    window.go.main.App.OpenTelegramChannel();
  } catch (e) {
    if (window.runtime) window.runtime.BrowserOpenURL('https://t.me/IranUnlocked');
  }
}

function openBot() {
  try {
    window.go.main.App.OpenTelegramBot();
  } catch (e) {
    if (window.runtime) window.runtime.BrowserOpenURL('https://t.me/IranUnlocked_bot');
  }
}

// ========== Share App ==========
async function shareApp() {
  try {
    await window.go.main.App.ShareApp();
  } catch (e) {
    // Fallback: copy share text to clipboard
    const text = 'IranUnlocked VPN\nhttps://t.me/IranUnlocked';
    if (window.runtime) {
      window.runtime.ClipboardSetText(text);
    } else {
      navigator.clipboard.writeText(text);
    }
    showToast(t('copied'));
  }
}

// ========== Check Update ==========
async function checkUpdate() {
  const el = document.getElementById('versionText');
  el.textContent = t('checking_update');
  try {
    const r = await window.go.main.App.CheckForUpdate();
    if (r.hasUpdate) {
      el.textContent = t('new_version').replace('{0}', r.latest);
      if (r.downloadURL) {
        // Open download in browser
        if (window.runtime) window.runtime.BrowserOpenURL(r.downloadURL);
      }
    } else {
      showToast(t('up_to_date'));
    }
  } catch (e) {
    showToast(t('error'));
  }
}

// ========== Version ==========
async function loadVersion() {
  try {
    const v = await window.go.main.App.GetVersion();
    const el = document.getElementById('versionText');
    if (el) el.textContent = v || 'dev';
  } catch (e) { }
}

// ========== Sub Pages ==========
function openPage(pageId) {
  document.getElementById(pageId).classList.add('open');
  if (pageId === 'serversPage') loadServersList();
  if (pageId === 'subsPage') renderSubs();
  if (pageId === 'activationPage') loadActivationPage();
  if (pageId === 'settingsPage') loadSettingsPage();
  if (pageId === 'downloadsPage') loadDownloads();
  if (pageId === 'tgProxyPage') loadTgProxies();
  if (pageId === 'aboutPage') loadAboutPage();
}
function closePage(pageId) {
  document.getElementById(pageId).classList.remove('open');
}

async function loadAboutPage() {
  try {
    const v = await window.go.main.App.GetVersion();
    document.getElementById('aboutVersion').textContent = t('version_label') + ': ' + (v || 'dev');
  } catch (_) {}
  document.getElementById('aboutUpdateResult').textContent = '';
}

async function checkUpdateFromAbout() {
  const btn = document.getElementById('aboutUpdateBtn');
  const result = document.getElementById('aboutUpdateResult');
  btn.disabled = true;
  btn.textContent = t('checking_update');
  result.textContent = '';
  try {
    const r = await window.go.main.App.CheckForUpdate();
    if (r.has_update) {
      result.innerHTML = '✅ نسخه جدید: <b>' + r.latest + '</b>';
      if (r.download_url) {
        result.innerHTML += '<br><a href="#" onclick="window.runtime.BrowserOpenURL(appCtx,\'' + r.download_url + '\');return false;" style="color:#29b6f6;">دانلود</a>';
      }
    } else {
      result.textContent = '✅ شما آخرین نسخه را دارید.';
    }
  } catch (_) {
    result.textContent = '❌ خطا در بررسی به‌روزرسانی';
  }
  btn.disabled = false;
  btn.textContent = 'بررسی به‌روزرسانی';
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
    document.getElementById('serverFlag').innerHTML = getFlagHTML(p.name, 36, p.country);
    // Show only country + protocol, not server name
    const cc = getCountryCode(p.name, p.country);
    const dn = window.countryDisplayNames || {};
    const dne = window.countryDisplayNamesEn || {};
    const countryName = cc ? (dn[cc] || dne[cc] || cc.toUpperCase()) : '';
    const proto = (p.protocol || p.engine || '').toUpperCase();
    document.getElementById('serverDetail').textContent = countryName + (proto ? ' · ' + proto : '');
    // Color server card with country flag colors
    const colors = cc ? (countryColors[cc] || ['#333','#555']) : ['#333','#555'];
    document.getElementById('serverCard').style.background = `linear-gradient(135deg, ${colors[0]}cc, ${colors[1] || colors[0]}cc)`;
  } else {
    document.getElementById('serverFlag').innerHTML = getFlagHTML(null, 36, null);
    document.getElementById('serverDetail').textContent = t('no_server');
    document.getElementById('serverCard').style.background = '';
  }
}

let serversProtoFilter = 'all'; // 'all' | 'tcp' | 'udp'

function loadServersList() {
  const container = document.getElementById('serversList');
  if (profiles.length === 0) {
    container.innerHTML = `<div class="empty-msg">${t('no_server_added')}<br>${t('add_sub_first')}</div>`;
    return;
  }
  const engine = currentProtocol === 'openvpn' ? 'openvpn' : 'xray';
  const allEngineProfiles = profiles.filter(p => p.engine === engine);
  if (allEngineProfiles.length === 0) {
    container.innerHTML = `<div class="empty-msg">${engine === 'openvpn' ? t('no_openvpn') : t('no_v2ray')}</div>`;
    return;
  }

  // Count TCP/UDP for OpenVPN tabs
  let tcpCount = 0, udpCount = 0;
  if (engine === 'openvpn') {
    allEngineProfiles.forEach(p => {
      const pr = (p.protocol || '').toLowerCase();
      if (pr === 'openvpn-tcp') tcpCount++;
      else if (pr === 'openvpn-udp') udpCount++;
      else tcpCount++;
    });
  }

  // Filter by selected tab
  let filtered = allEngineProfiles;
  if (engine === 'openvpn' && serversProtoFilter !== 'all') {
    filtered = allEngineProfiles.filter(p => {
      const pr = (p.protocol || '').toLowerCase();
      if (serversProtoFilter === 'tcp') return pr === 'openvpn-tcp' || pr === 'openvpn' || pr === '';
      return pr === 'openvpn-udp';
    });
  }

  // --- Header: Ping ⚡ + More ⋮ buttons ---
  let html = `<div class="srv-header">
    <button class="srv-hdr-btn" onclick="pingAllBtn()" title="${t('ping_all')}" id="pingAllBtn">
      ${isPingingAll ? '<span class="ping-loading"></span>' : '⚡'}
    </button>
    <button class="srv-hdr-btn" onclick="showServersMenu()" title="${t('settings')}">⋮</button>
  </div>`;

  // --- Auto-connect card ---
  html += `<div class="auto-connect-card">
    <div class="ac-title">${t('auto_connect')}</div>
    <div class="ac-chips">
      <button class="ac-chip ${autoConnectMode === 'first' ? 'active' : ''}" onclick="doAutoConnect('first')">
        🚀 ${t('first_responder')}
      </button>
      <button class="ac-chip ${autoConnectMode === 'best' ? 'active' : ''}" onclick="doAutoConnect('best')">
        📡 ${t('best_ping')}
      </button>
    </div>
  </div>`;

  // --- Protocol filter tabs ---
  if (engine === 'openvpn') {
    const allActive = serversProtoFilter === 'all' ? 'active' : '';
    const tcpActive = serversProtoFilter === 'tcp' ? 'active' : '';
    const udpActive = serversProtoFilter === 'udp' ? 'active' : '';
    html += `<div class="srv-tabs">
      <div class="srv-tab ${allActive}" onclick="setProtoFilter('all')">${t('all')} (${allEngineProfiles.length})</div>
      <div class="srv-tab ${tcpActive}" onclick="setProtoFilter('tcp')">TCP (${tcpCount})</div>
      <div class="srv-tab ${udpActive}" onclick="setProtoFilter('udp')">UDP (${udpCount})</div>
    </div>`;
  }

  // Group by country
  const countryGroups = {};
  const failedServers = [];
  filtered.forEach(p => {
    const cached = pingCache[p.id];
    if (cached && cached.ms === -1) {
      failedServers.push(p);
      return;
    }
    const cc = getCountryCode(p.name, p.country) || 'unknown';
    if (!countryGroups[cc]) countryGroups[cc] = [];
    countryGroups[cc].push(p);
  });

  // Country display names
  if (!window.countryDisplayNames) window.countryDisplayNames = {
    // Europe
    al:'آلبانی', ad:'آندورا', at:'اتریش', by:'بلاروس', be:'بلژیک', ba:'بوسنی',
    bg:'بلغارستان', hr:'کرواسی', cy:'قبرس', cz:'چک', dk:'دانمارک', ee:'استونی',
    fi:'فنلاند', fr:'فرانسه', de:'آلمان', gr:'یونان', hu:'مجارستان', is:'ایسلند',
    ie:'ایرلند', it:'ایتالیا', xk:'کوزوو', lv:'لتونی', li:'لیختن‌اشتاین',
    lt:'لیتوانی', lu:'لوکزامبورگ', mt:'مالت', md:'مولداوی', mc:'موناکو',
    me:'مونته‌نگرو', nl:'هلند', mk:'مقدونیه', no:'نروژ', pl:'لهستان', pt:'پرتغال',
    ro:'رومانی', ru:'روسیه', sm:'سان‌مارینو', rs:'صربستان', sk:'اسلواکی',
    si:'اسلوونی', es:'اسپانیا', se:'سوئد', ch:'سوئیس', ua:'اوکراین',
    gb:'بریتانیا',
    // Americas
    us:'آمریکا', ca:'کانادا', mx:'مکزیک', gt:'گواتمالا', bz:'بلیز', sv:'السالوادور',
    hn:'هندوراس', ni:'نیکاراگوئه', cr:'کاستاریکا', pa:'پاناما', cu:'کوبا',
    jm:'جامائیکا', ht:'هائیتی', do:'جمهوری دومینیکن', tt:'ترینیداد', bs:'باهاما',
    bb:'باربادوس', co:'کلمبیا', ve:'ونزوئلا', ec:'اکوادور', pe:'پرو', br:'برزیل',
    bo:'بولیوی', py:'پاراگوئه', cl:'شیلی', ar:'آرژانتین', uy:'اروگوئه',
    gy:'گویان', sr:'سورینام',
    // Asia
    ir:'ایران', tr:'ترکیه', jp:'ژاپن', kr:'کره جنوبی', kp:'کره شمالی', cn:'چین',
    tw:'تایوان', hk:'هنگ‌کنگ', mo:'ماکائو', mn:'مغولستان', in:'هند', pk:'پاکستان',
    bd:'بنگلادش', lk:'سریلانکا', np:'نپال', mm:'میانمار', th:'تایلند', vn:'ویتنام',
    la:'لائوس', kh:'کامبوج', my:'مالزی', sg:'سنگاپور', id:'اندونزی', ph:'فیلیپین',
    bn:'برونئی', tl:'تیمور شرقی', af:'افغانستان', uz:'ازبکستان', kz:'قزاقستان',
    kg:'قرقیزستان', tj:'تاجیکستان', tm:'ترکمنستان', az:'آذربایجان', am:'ارمنستان',
    ge:'گرجستان',
    // Middle East
    ae:'امارات', sa:'عربستان', qa:'قطر', om:'عمان', kw:'کویت', bh:'بحرین',
    iq:'عراق', jo:'اردن', lb:'لبنان', sy:'سوریه', ye:'یمن', il:'اسرائیل', ps:'فلسطین',
    // Africa
    za:'آفریقای جنوبی', eg:'مصر', ng:'نیجریه', ke:'کنیا', et:'اتیوپی', gh:'غنا',
    tz:'تانزانیا', ug:'اوگاندا', ma:'مراکش', dz:'الجزایر', tn:'تونس', ly:'لیبی',
    sn:'سنگال', ci:'ساحل عاج', cm:'کامرون', cd:'کنگو', ao:'آنگولا', mz:'موزامبیک',
    mg:'ماداگاسکار', mu:'موریس', rw:'رواندا', zm:'زامبیا', zw:'زیمبابوه',
    bw:'بوتسوانا', na:'نامیبیا', sd:'سودان',
    // Oceania
    au:'استرالیا', nz:'نیوزیلند', fj:'فیجی', pg:'پاپوا', ws:'ساموآ',
    // Territories
    gl:'گرینلند', pr:'پورتوریکو',
    unknown:'نامشخص'
  };
  if (!window.countryDisplayNamesEn) window.countryDisplayNamesEn = {
    // Europe
    al:'Albania', ad:'Andorra', at:'Austria', by:'Belarus', be:'Belgium', ba:'Bosnia',
    bg:'Bulgaria', hr:'Croatia', cy:'Cyprus', cz:'Czech Republic', dk:'Denmark', ee:'Estonia',
    fi:'Finland', fr:'France', de:'Germany', gr:'Greece', hu:'Hungary', is:'Iceland',
    ie:'Ireland', it:'Italy', xk:'Kosovo', lv:'Latvia', li:'Liechtenstein',
    lt:'Lithuania', lu:'Luxembourg', mt:'Malta', md:'Moldova', mc:'Monaco',
    me:'Montenegro', nl:'Netherlands', mk:'N. Macedonia', no:'Norway', pl:'Poland', pt:'Portugal',
    ro:'Romania', ru:'Russia', sm:'San Marino', rs:'Serbia', sk:'Slovakia',
    si:'Slovenia', es:'Spain', se:'Sweden', ch:'Switzerland', ua:'Ukraine', gb:'United Kingdom',
    // Americas
    us:'United States', ca:'Canada', mx:'Mexico', gt:'Guatemala', bz:'Belize', sv:'El Salvador',
    hn:'Honduras', ni:'Nicaragua', cr:'Costa Rica', pa:'Panama', cu:'Cuba',
    jm:'Jamaica', ht:'Haiti', do:'Dominican Rep.', tt:'Trinidad', bs:'Bahamas',
    bb:'Barbados', co:'Colombia', ve:'Venezuela', ec:'Ecuador', pe:'Peru', br:'Brazil',
    bo:'Bolivia', py:'Paraguay', cl:'Chile', ar:'Argentina', uy:'Uruguay',
    gy:'Guyana', sr:'Suriname',
    // Asia
    ir:'Iran', tr:'Turkey', jp:'Japan', kr:'South Korea', kp:'North Korea', cn:'China',
    tw:'Taiwan', hk:'Hong Kong', mo:'Macau', mn:'Mongolia', in:'India', pk:'Pakistan',
    bd:'Bangladesh', lk:'Sri Lanka', np:'Nepal', mm:'Myanmar', th:'Thailand', vn:'Vietnam',
    la:'Laos', kh:'Cambodia', my:'Malaysia', sg:'Singapore', id:'Indonesia', ph:'Philippines',
    bn:'Brunei', tl:'Timor-Leste', af:'Afghanistan', uz:'Uzbekistan', kz:'Kazakhstan',
    kg:'Kyrgyzstan', tj:'Tajikistan', tm:'Turkmenistan', az:'Azerbaijan', am:'Armenia', ge:'Georgia',
    // Middle East
    ae:'UAE', sa:'Saudi Arabia', qa:'Qatar', om:'Oman', kw:'Kuwait', bh:'Bahrain',
    iq:'Iraq', jo:'Jordan', lb:'Lebanon', sy:'Syria', ye:'Yemen', il:'Israel', ps:'Palestine',
    // Africa
    za:'South Africa', eg:'Egypt', ng:'Nigeria', ke:'Kenya', et:'Ethiopia', gh:'Ghana',
    tz:'Tanzania', ug:'Uganda', ma:'Morocco', dz:'Algeria', tn:'Tunisia', ly:'Libya',
    sn:'Senegal', ci:'Ivory Coast', cm:'Cameroon', cd:'Congo', ao:'Angola', mz:'Mozambique',
    mg:'Madagascar', mu:'Mauritius', rw:'Rwanda', zm:'Zambia', zw:'Zimbabwe',
    bw:'Botswana', na:'Namibia', sd:'Sudan',
    // Oceania
    au:'Australia', nz:'New Zealand', fj:'Fiji', pg:'Papua N.G.', ws:'Samoa',
    // Territories
    gl:'Greenland', pr:'Puerto Rico',
    unknown:'Unknown'
  };

  // Sort countries: by best ping if sortByPing, else by server count
  const sortedCountries = Object.keys(countryGroups).sort((a, b) => {
    if (a === 'unknown') return 1;
    if (b === 'unknown') return -1;
    if (sortByPing) {
      const bestA = getBestPing(countryGroups[a]);
      const bestB = getBestPing(countryGroups[b]);
      return bestA - bestB;
    }
    return countryGroups[b].length - countryGroups[a].length;
  });

  html += `<div class="srv-total">${currentLang === 'fa' ? 'مجموع سرورها' : 'Total servers'}: ${filtered.length}</div>`;

  sortedCountries.forEach(cc => {
    const servers = countryGroups[cc];
    const countryName = currentLang === 'fa'
      ? ((window.countryDisplayNames||{})[cc] || cc.toUpperCase())
      : ((window.countryDisplayNamesEn||{})[cc] || cc.toUpperCase());
    const colors = countryColors[cc] || ['#444', '#666'];
    const bgGrad = `background:linear-gradient(135deg,${colors[0]}33,${colors[1]||colors[0]}33);`;
    const bestMs = getBestPing(servers);
    const bestPingStr = bestMs < 99999 ? `${bestMs} ms` : '—';

    html += `<div class="country-group" id="cg-${cc}">
      <div class="country-header" onclick="toggleCountryGroup('${cc}')" style="${bgGrad}">
        <span class="ch-expand">▸</span>
        <span class="ch-flag">${getFlagHTML('', 36, cc)}</span>
        <div class="ch-info">
          <div class="ch-name">${countryName}</div>
          <div class="ch-count">${servers.length} ${t('n_servers')}${bestMs < 99999 ? '  ·  ' + bestPingStr : ''}</div>
        </div>
      </div>
      <div class="country-servers" id="cs-${cc}" style="display:none;">`;

    // Sort servers within country by ping if enabled
    const sorted = sortByPing ? [...servers].sort((a, b) => {
      const pa = (pingCache[a.id] && pingCache[a.id].ms > 0) ? pingCache[a.id].ms : 99999;
      const pb = (pingCache[b.id] && pingCache[b.id].ms > 0) ? pingCache[b.id].ms : 99999;
      return pa - pb;
    }) : servers;

    sorted.forEach(p => {
      html += `
        <div class="server-item ${p.id === selectedServerID ? 'selected' : ''}" onclick="selectServer('${p.id}')">
          <div class="si-info">
            <div class="si-name">${escHTML(p.name)}</div>
            <div class="si-detail">${(p.protocol || engine).replace('openvpn-','').toUpperCase()}</div>
          </div>
          <span class="si-ping" id="ping-${p.id}" data-server-id="${p.id}">
            <span class="ping-loading"></span>
          </span>
          <button class="si-menu-btn" onclick="event.stopPropagation();showServerMenu('${p.id}')">⋮</button>
        </div>`;
    });

    html += '</div></div>';
  });

  // Failed servers section
  if (failedServers.length > 0) {
    html += `<div class="country-group failed-group">
      <div class="country-header failed-header" onclick="toggleCountryGroup('__failed')">
        <span class="ch-expand" id="cg-__failed-arrow">▸</span>
        <div class="ch-info">
          <div class="ch-name" style="color:var(--bad)">⚠ ${currentLang === 'fa' ? 'سرورهای ناموفق' : 'Failed Servers'} (${failedServers.length})</div>
        </div>
      </div>
      <div class="country-servers" id="cs-__failed" style="display:none;">`;
    failedServers.forEach(p => {
      html += `
        <div class="server-item failed" onclick="selectServer('${p.id}')">
          <div class="si-info">
            <div class="si-name">${escHTML(p.name)}</div>
            <div class="si-detail">${(p.protocol || engine).replace('openvpn-','').toUpperCase()}</div>
          </div>
          <span class="si-ping timeout">✕</span>
          <button class="si-menu-btn" onclick="event.stopPropagation();showServerMenu('${p.id}')">⋮</button>
        </div>`;
    });
    html += '</div></div>';
  }

  container.innerHTML = html;
  pingAllServers(filtered);
}

function getBestPing(servers) {
  let best = 99999;
  for (const s of servers) {
    const c = pingCache[s.id];
    if (c && c.ms > 0 && c.ms < best) best = c.ms;
  }
  return best;
}

// Server context menu (right-click)
function showServerMenu(id) {
  const p = profiles.find(x => x.id === id);
  if (!p) return;
  closeDrop();
  const menu = document.createElement('div');
  menu.id = 'srvDropMenu';
  menu.className = 'drop-menu srv-ctx';
  menu.innerHTML = `
    <div class="drop-item bad" onclick="closeDrop();deleteServer('${id}')">
      🗑 ${t('delete_server')}
    </div>
  `;
  const row = document.querySelector(`[onclick="selectServer('${id}')"]`);
  if (row) row.appendChild(menu); else document.body.appendChild(menu);
  setTimeout(() => document.addEventListener('click', closeDrop, { once: true }), 10);
}
function deleteServer(id) {
  window.go.main.App.DeleteProfile(id).then(() => {
    profiles = profiles.filter(x => x.id !== id);
    delete pingCache[id];
    loadServersList();
  });
}

// Servers page more menu
function showServersMenu() {
  const old = document.getElementById('srvDropMenu');
  if (old) { old.remove(); return; }
  const menu = document.createElement('div');
  menu.id = 'srvDropMenu';
  menu.className = 'drop-menu';
  menu.innerHTML = `
    <div class="drop-item" onclick="closeDrop();sortByPing=!sortByPing;loadServersList()">
      ${sortByPing ? t('sort_default') : t('sort_by_ping')}
    </div>
    <div class="drop-item" onclick="closeDrop();refreshAllServers()">
      ${t('refresh_servers')}
    </div>
    <div class="drop-item bad" onclick="closeDrop();deleteFailedServers()">
      ${t('delete_failed')}
    </div>
  `;
  const hdr = document.querySelector('.srv-header');
  if (hdr) hdr.appendChild(menu); else document.getElementById('serversList').prepend(menu);
  setTimeout(() => document.addEventListener('click', closeDrop, { once: true }), 10);
}
function closeDrop() {
  const m = document.getElementById('srvDropMenu');
  if (m) m.remove();
}

// ========== Add Config Menu (matching Android) ==========
function showAddConfigMenu() {
  const isOvpn = currentProtocol === 'openvpn';
  let items;
  if (isOvpn) {
    items = `
      <div class="ac-item" onclick="closeAddConfigMenu();browseConfigFile()">
        <div class="ac-icon blue">📄</div><span>وارد کردن فایل OpenVPN</span>
      </div>
      <div class="ac-item" onclick="closeAddConfigMenu();browseConfigFolder()">
        <div class="ac-icon green">📁</div><span>وارد کردن پوشه OpenVPN</span>
      </div>
      <div class="ac-item" onclick="closeAddConfigMenu();showPasteConfigDialog()">
        <div class="ac-icon orange">📋</div><span>چسباندن متن کانفیگ</span>
      </div>
      <div class="ac-item" onclick="closeAddConfigMenu();importFromClipboard()">
        <div class="ac-icon purple">📎</div><span>وارد کردن از کلیپ‌بورد</span>
      </div>`;
  } else {
    items = `
      <div class="ac-item" onclick="closeAddConfigMenu();importFromClipboard()">
        <div class="ac-icon purple">📎</div><span>وارد کردن از کلیپ‌بورد</span>
      </div>
      <div class="ac-item" onclick="closeAddConfigMenu();showPasteConfigDialog()">
        <div class="ac-icon orange">📋</div><span>چسباندن متن کانفیگ</span>
      </div>
      <div class="ac-item" onclick="closeAddConfigMenu();browseConfigFile()">
        <div class="ac-icon blue">📄</div><span>وارد کردن فایل</span>
      </div>
      <div class="ac-item" onclick="closeAddConfigMenu();showAddSubDialog()">
        <div class="ac-icon green">🔗</div><span>افزودن ساب‌اسکریپشن</span>
      </div>`;
  }
  const sheet = document.createElement('div');
  sheet.className = 'add-config-sheet';
  sheet.id = 'addConfigSheet';
  sheet.innerHTML = `
    <div class="add-config-backdrop" onclick="closeAddConfigMenu()"></div>
    <div class="add-config-panel">
      <div class="sheet-title">افزودن کانفیگ</div>
      ${items}
    </div>`;
  document.body.appendChild(sheet);
}
function closeAddConfigMenu() {
  const s = document.getElementById('addConfigSheet');
  if (s) s.remove();
}

async function browseConfigFile() {
  try {
    const r = await window.go.main.App.BrowseAndImportFile();
    if (r.ok) {
      showToast(r.message);
      await loadProfiles();
      loadServersList();
    } else if (r.message !== 'لغو شد') {
      showToast(r.message);
    }
  } catch (e) { showToast(t('error')); }
}

async function browseConfigFolder() {
  try {
    const r = await window.go.main.App.BrowseAndImportFolder();
    if (r.ok) {
      showToast(r.message);
      await loadProfiles();
      loadServersList();
    } else if (r.message !== 'لغو شد') {
      showToast(r.message);
    }
  } catch (e) { showToast(t('error')); }
}

function showPasteConfigDialog() {
  const d = document.createElement('div');
  d.className = 'paste-dialog';
  d.id = 'pasteConfigDialog';
  d.innerHTML = `
    <div class="paste-backdrop" onclick="closePasteDialog()"></div>
    <div class="paste-box">
      <div class="paste-title">چسباندن متن کانفیگ</div>
      <textarea id="pasteConfigText" placeholder="لینک یا متن کانفیگ را اینجا وارد کنید..."></textarea>
      <div class="paste-actions">
        <button class="paste-btn cancel" onclick="closePasteDialog()">انصراف</button>
        <button class="paste-btn ok" onclick="submitPastedConfig()">افزودن</button>
      </div>
    </div>`;
  document.body.appendChild(d);
  setTimeout(() => document.getElementById('pasteConfigText')?.focus(), 100);
}
function closePasteDialog() {
  const d = document.getElementById('pasteConfigDialog');
  if (d) d.remove();
}
async function submitPastedConfig() {
  const text = document.getElementById('pasteConfigText')?.value?.trim();
  if (!text) { showToast('متنی وارد نشده'); return; }
  closePasteDialog();
  try {
    const r = await window.go.main.App.ImportConfigText(text);
    if (r.ok) {
      showToast(r.message);
      await loadProfiles();
      loadServersList();
    } else {
      showToast(r.message);
    }
  } catch (e) { showToast(t('error')); }
}

async function importFromClipboard() {
  try {
    const text = await navigator.clipboard.readText();
    if (!text || !text.trim()) { showToast('کلیپ‌بورد خالی است'); return; }
    const r = await window.go.main.App.ImportConfigText(text.trim());
    if (r.ok) {
      showToast(r.message);
      await loadProfiles();
      loadServersList();
    } else {
      showToast(r.message);
    }
  } catch (e) { showToast('دسترسی به کلیپ‌بورد ممکن نیست'); }
}

async function refreshAllServers() {
  showToast(t('updating'));
  try {
    await window.go.main.App.RefreshAllSubscriptions();
    profiles = await window.go.main.App.GetProfiles() || [];
    // Clear ping cache so fresh pings happen
    Object.keys(pingCache).forEach(k => delete pingCache[k]);
    loadServersList();
    showToast(t('servers_updated'));
  } catch (e) {
    showToast(t('update_error'));
  }
}

async function deleteFailedServers() {
  const failedIDs = [];
  for (const p of profiles) {
    const c = pingCache[p.id];
    if (c && c.ms === -1) failedIDs.push(p.id);
  }
  if (failedIDs.length === 0) {
    showToast(t('no_failed'));
    return;
  }
  const count = await window.go.main.App.DeleteFailedProfiles(failedIDs);
  profiles = await window.go.main.App.GetProfiles() || [];
  failedIDs.forEach(id => delete pingCache[id]);
  loadServersList();
  showToast(t('deleted_n').replace('{0}', count));
}

// Ping all button
async function pingAllBtn() {
  if (isPingingAll) return;
  isPingingAll = true;
  const btn = document.getElementById('pingAllBtn');
  if (btn) btn.innerHTML = '<span class="ping-loading"></span>';
  // Clear cache to force re-ping
  Object.keys(pingCache).forEach(k => delete pingCache[k]);
  const engine = currentProtocol === 'openvpn' ? 'openvpn' : 'xray';
  const engineProfiles = profiles.filter(p => p.engine === engine);
  await pingAllServers(engineProfiles);
  isPingingAll = false;
  if (btn) btn.textContent = '⚡';
  // Rebuild to update best ping in country headers
  loadServersList();
}

// Auto-connect: first responder or best ping
async function doAutoConnect(mode) {
  autoConnectMode = mode;
  const engine = currentProtocol === 'openvpn' ? 'openvpn' : 'xray';
  const engineProfiles = profiles.filter(p => p.engine === engine);
  if (engineProfiles.length === 0) { showToast(t('no_server_to_connect')); return; }

  showToast(t('connecting_auto'));
  closePage('serversPage');

  if (mode === 'first') {
    // First responder: ping one by one, connect to first that responds
    for (const p of engineProfiles) {
      try {
        const ms = await window.go.main.App.PingProfile(p.id);
        pingCache[p.id] = { ms, time: Date.now() };
        if (ms > 0) {
          selectedServerID = p.id;
          updateServerCard();
          toggleConnect();
          return;
        }
      } catch (_) {
        pingCache[p.id] = { ms: -1, time: Date.now() };
      }
    }
    showToast(t('no_responding'));
  } else {
    // Best ping: ping all, pick lowest
    Object.keys(pingCache).forEach(k => delete pingCache[k]);
    await pingAllServers(engineProfiles);
    let bestID = null, bestMs = 99999;
    for (const p of engineProfiles) {
      const c = pingCache[p.id];
      if (c && c.ms > 0 && c.ms < bestMs) {
        bestMs = c.ms;
        bestID = p.id;
      }
    }
    if (bestID) {
      selectedServerID = bestID;
      updateServerCard();
      toggleConnect();
    } else {
      showToast(t('no_responding'));
    }
  }
}

function setProtoFilter(filter) {
  serversProtoFilter = filter;
  loadServersList();
}

function toggleCountryGroup(cc) {
  const el = document.getElementById('cs-' + cc);
  const header = document.querySelector('#cg-' + cc + ' .ch-expand');
  if (el.style.display === 'none') {
    el.style.display = 'block';
    if (header) header.textContent = '▾';
  } else {
    el.style.display = 'none';
    if (header) header.textContent = '▸';
  }
}

async function selectServer(id) {
  const wasConnected = (vpnState === 'on' || vpnState === 'connecting');
  const changed = (id !== selectedServerID);
  selectedServerID = id;
  updateServerCard();
  closePage('serversPage');

  if (wasConnected && changed) {
    // Disconnect from old server and connect to new one
    showToast(t('server_selected'));
    await window.go.main.App.Disconnect();
    setVpnState('off');
    // Wait for engine to fully stop
    await new Promise(r => setTimeout(r, 1000));
    await toggleConnect();
  } else {
    showToast(t('server_selected'));
  }
}

async function pingAllServers(serverList) {
  const now = Date.now();
  for (const p of serverList) {
    // Use cached ping if fresh (< 5 min)
    const cached = pingCache[p.id];
    if (cached && (now - cached.time) < PING_CACHE_TTL) {
      const el = document.getElementById('ping-' + p.id);
      if (el) {
        if (cached.ms > 0) {
          el.textContent = cached.ms + ' ms';
          el.className = cached.ms < 200 ? 'si-ping' : cached.ms < 500 ? 'si-ping slow' : 'si-ping timeout';
        } else {
          el.textContent = '✕';
          el.className = 'si-ping timeout';
        }
      }
      continue;
    }
    try {
      const ms = await window.go.main.App.PingProfile(p.id);
      pingCache[p.id] = { ms, time: Date.now() };
      const el = document.getElementById('ping-' + p.id);
      if (el) {
        if (ms > 0) {
          el.textContent = ms + ' ms';
          el.className = ms < 200 ? 'si-ping' : ms < 500 ? 'si-ping slow' : 'si-ping timeout';
        } else {
          el.textContent = '✕';
          el.className = 'si-ping timeout';
        }
      }
    } catch (_) {
      pingCache[p.id] = { ms: -1, time: Date.now() };
      const el = document.getElementById('ping-' + p.id);
      if (el) { el.textContent = '✕'; el.className = 'si-ping timeout'; }
    }
  }
}

// ========== Subscriptions Page ==========
async function loadSubs() {
  try {
    subscriptions = await window.go.main.App.GetSubscriptions() || [];
  } catch (e) {
    subscriptions = [];
  }
  try {
    freeSubs = await window.go.main.App.GetFreeSubs() || [];
  } catch (_) {
    freeSubs = [];
  }
}

function isOvpnSub(s) {
  return s.id === 'default_ovpn' || s.url === 'https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/ovpn/index.txt';
}

function renderSubs() {
  const container = document.getElementById('subsList');

  const isDefault = s => s.hidden || s.id === 'default_v2ray' || s.id === 'default_ovpn';
  const allDefault = subscriptions.filter(s => isDefault(s) && !freeSubs.some(fs => fs.url === s.url));
  const userSubs = subscriptions.filter(s => !isDefault(s));

  let html = '';

  // ── V2Ray Section ──
  html += `<div class="sub-section-header">
    <span>${t('v2ray_subs')}</span>
    <button class="sub-engine-update-btn" onclick="updateEngineSubs('v2ray')">${t('update_v2ray')}</button>
  </div>`;

  const v2rayDefaults = allDefault.filter(s => !isOvpnSub(s));
  for (const s of v2rayDefaults) {
    const isEnabled = s.enabled !== false;
    html += `
    <div class="sub-item">
      <span class="sub-name">${escHTML(s.name)}</span>
      <button class="sub-update-btn" onclick="updateSub('${s.id}')">${t('update')}</button>
      <div class="toggle-switch ${isEnabled ? 'on' : ''}" onclick="toggleDefaultSub('${s.id}', this)"></div>
    </div>`;
  }
  // User V2Ray subs (non-OpenVPN user subs)
  for (const s of userSubs.filter(s => !isOvpnSub(s))) {
    html += `
    <div class="sub-item">
      <span class="sub-name">${escHTML(s.name)}</span>
      <button class="sub-update-btn" onclick="updateSub('${s.id}')">${t('update')}</button>
      <button class="sub-delete-btn" onclick="deleteSub('${s.id}')">${t('delete')}</button>
    </div>`;
  }

  // ── OpenVPN Section ──
  html += `<div class="sub-section-header" style="margin-top:16px">
    <span>${t('ovpn_subs')}</span>
    <button class="sub-engine-update-btn" onclick="updateEngineSubs('openvpn')">${t('update_ovpn')}</button>
  </div>`;

  const ovpnDefaults = allDefault.filter(s => isOvpnSub(s));
  for (const s of ovpnDefaults) {
    const isEnabled = s.enabled !== false;
    html += `
    <div class="sub-item">
      <span class="sub-name">${escHTML(s.name)}</span>
      <button class="sub-update-btn" onclick="updateSub('${s.id}')">${t('update')}</button>
      <div class="toggle-switch ${isEnabled ? 'on' : ''}" onclick="toggleDefaultSub('${s.id}', this)"></div>
    </div>`;
  }
  // User OpenVPN subs
  for (const s of userSubs.filter(s => isOvpnSub(s))) {
    html += `
    <div class="sub-item">
      <span class="sub-name">${escHTML(s.name)}</span>
      <button class="sub-update-btn" onclick="updateSub('${s.id}')">${t('update')}</button>
      <button class="sub-delete-btn" onclick="deleteSub('${s.id}')">${t('delete')}</button>
    </div>`;
  }

  // ── Free Subs ──
  html += `<div class="free-subs-label">${t('free_subs')}</div>`;
  for (const fs of freeSubs) {
    const urlSafe = fs.url.replace(/'/g, "\\'");
    html += `
    <div class="sub-item free-sub-item">
      <span class="sub-name">${escHTML(fs.name)}</span>
      <div class="toggle-switch ${fs.enabled ? 'on' : ''}" onclick="toggleFreeSub('${urlSafe}', this)"></div>
    </div>`;
  }

  if (html === '') {
    html = `<div class="empty-msg">${t('no_sub')}</div>`;
  }
  container.innerHTML = html;
}

async function toggleFreeSub(url, el) {
  try {
    const enabled = await window.go.main.App.ToggleFreeSub(url);
    el.classList.toggle('on', enabled);
    // Reload subs and profiles after a short delay (backend fetches in background)
    setTimeout(async () => {
      await loadSubs();
      await loadProfiles();
      renderSubs();
    }, enabled ? 3000 : 500);
  } catch (_) {}
}

async function toggleDefaultSub(id, el) {
  try {
    const enabled = await window.go.main.App.ToggleSubscription(id);
    el.classList.toggle('on', enabled);
    setTimeout(async () => {
      await loadSubs();
      await loadProfiles();
      renderSubs();
    }, enabled ? 3000 : 500);
  } catch (_) {}
}

// Legacy — kept for backward compatibility
async function toggleFreeSubs() {
  freeSubsEnabled = !freeSubsEnabled;
  renderSubs();
  try {
    await window.go.main.App.ToggleFreeSubs();
    await loadProfiles();
  } catch (_) {}
}

function showAddSubDialog() {
  const d = document.createElement('div');
  d.className = 'add-sub-dialog';
  d.id = 'addSubDialog';
  d.innerHTML = `
    <div class="sub-backdrop" onclick="closeAddSubDialog()"></div>
    <div class="sub-box">
      <div class="sub-title">افزودن ساب‌اسکریپشن</div>
      <input type="text" id="addSubName" placeholder="نام">
      <input type="text" id="addSubUrl" placeholder="لینک ساب‌اسکریپشن" dir="ltr">
      <div class="sub-actions">
        <button class="sub-btn cancel" onclick="closeAddSubDialog()">انصراف</button>
        <button class="sub-btn ok" onclick="submitAddSub()">ذخیره</button>
      </div>
    </div>`;
  document.body.appendChild(d);
  setTimeout(() => document.getElementById('addSubUrl')?.focus(), 100);
}
function closeAddSubDialog() {
  const d = document.getElementById('addSubDialog');
  if (d) d.remove();
}
async function submitAddSub() {
  const name = document.getElementById('addSubName')?.value?.trim() || '';
  const url = document.getElementById('addSubUrl')?.value?.trim() || '';
  if (!url) { showToast('لینک را وارد کنید'); return; }
  const finalName = name || ((() => { try { return new URL(url).hostname; } catch(_) { return 'Sub'; } })());
  closeAddSubDialog();
  try {
    const r = await window.go.main.App.AddSubscription(finalName, url);
    if (r.ok) {
      showToast(t('sub_added'));
      await loadSubs();
      renderSubs();
    } else { showToast(r.message); }
  } catch (e) { showToast(t('error')); }
}

async function updateSub(id) {
  showToast(t('updating'));
  try {
    const r = await window.go.main.App.UpdateSubscription(id);
    if (r.ok) {
      showToast(r.message || (r.count + t('servers_updated')));
      await loadProfiles();
    } else { showToast(r.message); }
  } catch (e) { showToast(t('error')); }
}

async function updateEngineSubs(engine) {
  showToast(t('updating'));
  try {
    const r = await window.go.main.App.UpdateEngineSubs(engine);
    if (r.ok) {
      showToast(r.message || (r.count + t('servers_updated')));
      await loadProfiles();
    } else { showToast(r.message); }
  } catch (e) { showToast(t('error')); }
}

async function deleteSub(id) {
  try {
    await window.go.main.App.DeleteSubscription(id);
    showToast(t('sub_deleted'));
    await loadSubs();
    renderSubs();
    await loadProfiles();
  } catch (e) { showToast(t('error')); }
}

// ========== Activation Page ==========
async function loadActivation() {
  try {
    const info = await window.go.main.App.GetActivationInfo();
    const row = document.getElementById('activationRow');
    const actText = document.getElementById('actText');
    if (info.activated) {
      row.classList.add('active');
      actText.textContent = t('active_days').replace('{0}', info.remaining);
    } else {
      row.classList.remove('active');
      actText.textContent = t('not_activated');
    }
  } catch (e) { }
  // Show version next to activation
  try {
    const v = await window.go.main.App.GetVersion();
    const verEl = document.getElementById('mainVersionText');
    if (verEl) verEl.textContent = v || '';
  } catch (_) {}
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
    // Also update settings about section
    const settingsActEl = document.getElementById('settingsActStatus');
    if (info.activated) {
      const txt = t('active_until').replace('{0}', info.expiry).replace('{1}', info.remaining);
      statusEl.textContent = txt;
      statusEl.style.color = 'var(--good)';
      if (settingsActEl) settingsActEl.textContent = t('active_days').replace('{0}', info.remaining);
    } else {
      statusEl.textContent = t('not_activated');
      statusEl.style.color = 'var(--bad)';
      if (settingsActEl) settingsActEl.textContent = t('not_activated');
    }
  } catch (e) { }
}

function copyDeviceCode() {
  const code = document.getElementById('deviceCode').textContent;
  if (code && code !== '---') {
    if (window.runtime) {
      window.runtime.ClipboardSetText(code);
    } else {
      navigator.clipboard.writeText(code);
    }
    showToast(t('copied'));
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
    if (text) document.getElementById('actInput').value = text.trim();
  } catch (e) {
    showToast(t('clipboard_error'));
  }
}

async function activateCode() {
  const code = document.getElementById('actInput').value.trim();
  if (!code) { showToast(t('enter_code')); return; }
  try {
    const r = await window.go.main.App.Activate(code);
    if (r.ok) {
      showToast(t('activated_days').replace('{0}', r.days));
      await loadActivation();
      await loadActivationPage();
    } else { showToast(r.message); }
  } catch (e) { showToast(t('act_error')); }
}

// ========== Settings Page ==========
async function loadSettings() {
  try {
    const s = await window.go.main.App.GetSettings();
    // Don't override currentProtocol here — default is 'openvpn' (line 8)
    if (s.language === 'en') currentLang = 'en';
    if (s.theme === 'light') currentTheme = 'light';
  } catch (e) { }
}

function loadSettingsPage() {
  window.go.main.App.GetSettings().then(s => {
    // Connection
    document.getElementById('setBypassIran').checked = !!s.bypassIran;
    document.getElementById('setBlockQuic').checked = !!s.blockQuic;
    document.getElementById('setBlockAds').checked = !!s.blockAds;
    document.getElementById('setIPv6').checked = !!s.ipv6;
    document.getElementById('setAutoReconnect').checked = !!s.autoReconnect;
    document.getElementById('setKillSwitch').checked = !!s.killSwitch;
    document.getElementById('setAutoStart').checked = !!s.autoStart;
    // Subscriptions
    document.getElementById('setAutoUpdateSubs').checked = !!s.autoUpdateSubs;
    // Advanced
    document.getElementById('setDNS').value = s.dns || '1.1.1.1,8.8.8.8';
    document.getElementById('setMTU').value = s.mtu || 1500;
    document.getElementById('setPingURL').value = s.pingUrl || 'https://www.gstatic.com/generate_204';
    // About
    document.getElementById('setAutoUpdateCheck').checked = !!s.autoUpdateCheck;
  }).catch(() => {});

  // Highlight current lang/theme
  document.getElementById('langFa').classList.toggle('active', currentLang === 'fa');
  document.getElementById('langEn').classList.toggle('active', currentLang === 'en');
  document.getElementById('themeDark').classList.toggle('active', currentTheme === 'dark');
  document.getElementById('themeLight').classList.toggle('active', currentTheme === 'light');

  // Load activation status in about section
  loadActivationPage();
}

async function saveSettings() {
  const s = {
    // Connection
    bypassIran: document.getElementById('setBypassIran').checked,
    blockQuic: document.getElementById('setBlockQuic').checked,
    blockAds: document.getElementById('setBlockAds').checked,
    ipv6: document.getElementById('setIPv6').checked,
    autoReconnect: document.getElementById('setAutoReconnect').checked,
    killSwitch: document.getElementById('setKillSwitch').checked,
    autoStart: document.getElementById('setAutoStart').checked,
    // Subscriptions
    autoUpdateSubs: document.getElementById('setAutoUpdateSubs').checked,
    // Advanced
    dns: document.getElementById('setDNS').value.trim(),
    mtu: parseInt(document.getElementById('setMTU').value) || 1500,
    pingUrl: document.getElementById('setPingURL').value.trim(),
    // About
    autoUpdateCheck: document.getElementById('setAutoUpdateCheck').checked,
    // Keep current
    engine: currentProtocol === 'openvpn' ? 'openvpn' : 'xray',
    language: currentLang,
    theme: currentTheme,
  };
  try {
    await window.go.main.App.SaveSettings(s);
    showToast(t('saved'));
    closePage('settingsPage');
  } catch (e) { showToast(t('error')); }
}

// ========== Downloads Page ==========
let _dlItems = [];
let _dlFolder = '';

async function loadDownloads() {
  const container = document.getElementById('downloadsList');
  container.innerHTML = `<div class="empty-msg">${t('loading')}</div>`;
  _dlFolder = '';
  try {
    const downloads = await window.go.main.App.GetDownloads();
    _dlItems = downloads || [];
    renderDownloads();
  } catch (e) {
    container.innerHTML = `<div class="empty-msg">${t('no_file')}</div>`;
  }
}

function renderDownloads() {
  const container = document.getElementById('downloadsList');

  if (_dlItems.length === 0) {
    container.innerHTML = `<div class="empty-msg">${t('no_file')}</div>`;
    return;
  }

  let html = '';

  // breadcrumb when inside a folder
  if (_dlFolder) {
    html += `<div class="dl-breadcrumb" onclick="_dlFolder=''; renderDownloads()">🔙 بازگشت  ‹  📁 ${escHTML(_dlFolder)}</div>`;
  }

  // show folders at root level
  if (!_dlFolder) {
    const folders = [...new Set(_dlItems.filter(d => d.folder).map(d => d.folder))].sort();
    for (const f of folders) {
      const count = _dlItems.filter(d => d.folder === f).length;
      html += `<div class="dl-folder-card" onclick="_dlFolder='${escAttr(f)}'; renderDownloads()">
        <span class="dl-folder-icon">📁</span>
        <div class="dl-folder-info">
          <span class="dl-folder-name">${escHTML(f)}</span>
          <span class="dl-folder-count">${count} فایل</span>
        </div>
        <span class="dl-folder-arrow">‹</span>
      </div>`;
    }
  }

  // show items for current view
  const visible = _dlItems.filter(d => (d.folder || '') === _dlFolder);
  for (const d of visible) {
    const sizeStr = d.size ? formatBytes(d.size) : '';
    const infoLine = [d.filename, sizeStr, d.date].filter(Boolean).join('  •  ');
    html += `<div class="dl-item-card">
      <div class="dl-item-title">📄 ${escHTML(d.title || d.name || d.filename)}</div>
      <div class="dl-item-info">${escHTML(infoLine)}</div>
      ${d.description ? `<div class="dl-item-desc">${escHTML(d.description)}</div>` : ''}
      <div class="dl-item-btn" onclick="downloadFile('${escAttr(d.url)}', '${escAttr(d.filename)}')">⬇️ ${t('download')}</div>
    </div>`;
  }

  if (visible.length === 0 && _dlFolder) {
    html += `<div class="empty-msg">این فولدر خالی است</div>`;
  }

  container.innerHTML = html;
}

async function downloadFile(url, filename) {
  showToast(t('downloading'));
  try {
    await window.go.main.App.DownloadFile(url, filename);
    showToast(t('downloaded'));
  } catch (e) { showToast(t('error')); }
}

// ========== Feedback ==========
async function sendFeedback() {
  const msg = document.getElementById('fbMessage').value.trim();
  if (!msg) { showToast(t('fb_empty')); return; }
  try {
    const r = await window.go.main.App.SendFeedback(msg);
    if (r.ok) {
      showToast(t('fb_sent'));
      document.getElementById('fbMessage').value = '';
      closePage('feedbackPage');
    } else { showToast(r.message); }
  } catch (e) { showToast(t('error')); }
}

// ========== Helpers ==========
function showCloseDialog() {
  const overlay = document.createElement('div');
  overlay.id = 'closeDialogOverlay';
  overlay.style.cssText = 'position:fixed;inset:0;background:rgba(0,0,0,0.6);backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px);z-index:9999;display:flex;align-items:center;justify-content:center;opacity:0;transition:opacity 0.3s ease;';
  overlay.innerHTML = `
    <div id="closeDialogBox" style="
      background: rgba(18,18,30,0.92);
      border: 1px solid rgba(255,255,255,0.06);
      border-radius: 24px;
      padding: 32px 28px 24px;
      width: 300px;
      text-align: center;
      box-shadow: 0 24px 80px rgba(0,0,0,0.7), inset 0 1px 0 rgba(255,255,255,0.04);
      transform: scale(0.88) translateY(12px);
      transition: transform 0.35s cubic-bezier(.34,1.56,.64,1);
    ">
      <div style="width:56px;height:56px;margin:0 auto 18px;border-radius:16px;background:rgba(255,255,255,0.04);display:flex;align-items:center;justify-content:center;">
        <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="rgba(255,255,255,0.4)" stroke-width="1.5" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12"/></svg>
      </div>
      <div style="font-size:16px;font-weight:600;color:rgba(255,255,255,0.9);margin-bottom:6px;letter-spacing:-0.3px;">${t('close_title')}</div>
      <div style="font-size:12.5px;color:rgba(255,255,255,0.35);margin-bottom:24px;line-height:1.7;">${t('close_desc')}</div>

      <button onclick="closeDialogAction('tray')" style="
        width:100%;padding:13px 0;margin-bottom:8px;border:none;border-radius:14px;
        background:rgba(255,255,255,0.07);
        color:rgba(255,255,255,0.85);font-size:13.5px;font-weight:500;
        cursor:pointer;transition:all 0.2s ease;letter-spacing:-0.2px;
        border:1px solid rgba(255,255,255,0.06);
      " onmouseover="this.style.background='rgba(130,177,255,0.12)';this.style.borderColor='rgba(130,177,255,0.2)';this.style.color='#9ec5ff'"
        onmouseout="this.style.background='rgba(255,255,255,0.07)';this.style.borderColor='rgba(255,255,255,0.06)';this.style.color='rgba(255,255,255,0.85)'"
      >${t('close_background')}</button>

      <button onclick="closeDialogAction('exit')" style="
        width:100%;padding:13px 0;margin-bottom:8px;border:none;border-radius:14px;
        background:rgba(255,255,255,0.07);
        color:rgba(255,120,120,0.85);font-size:13.5px;font-weight:500;
        cursor:pointer;transition:all 0.2s ease;letter-spacing:-0.2px;
        border:1px solid rgba(255,255,255,0.06);
      " onmouseover="this.style.background='rgba(255,100,100,0.1)';this.style.borderColor='rgba(255,100,100,0.18)';this.style.color='#ff9b9b'"
        onmouseout="this.style.background='rgba(255,255,255,0.07)';this.style.borderColor='rgba(255,255,255,0.06)';this.style.color='rgba(255,120,120,0.85)'"
      >${t('close_exit')}</button>

      <button onclick="closeDialogAction('cancel')" style="
        width:100%;padding:11px 0;border:none;border-radius:14px;
        background:transparent;
        color:rgba(255,255,255,0.3);font-size:12.5px;font-weight:400;
        cursor:pointer;transition:color 0.15s;
      " onmouseover="this.style.color='rgba(255,255,255,0.5)'"
        onmouseout="this.style.color='rgba(255,255,255,0.3)'"
      >${t('close_cancel')}</button>
    </div>`;
  document.body.appendChild(overlay);
  requestAnimationFrame(() => {
    overlay.style.opacity = '1';
    document.getElementById('closeDialogBox').style.transform = 'scale(1) translateY(0)';
  });
}

function closeDialogAction(action) {
  const overlay = document.getElementById('closeDialogOverlay');
  if (overlay) {
    overlay.style.opacity = '0';
    const box = document.getElementById('closeDialogBox');
    if (box) box.style.transform = 'scale(0.92)';
    setTimeout(() => overlay.remove(), 200);
  }
  if (action === 'tray') {
    window.go.main.App.HideToTray();
  } else if (action === 'exit') {
    window.go.main.App.QuitApp();
  }
}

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

// Country code → flag SVG circle (Windows WebView2 doesn't render flag emojis)
const countryColors = {
  // Europe
  al: ['#E41E20','#000'], ad: ['#0032A0','#FEDF00','#D1001F'], at: ['#ED2939','#F0F0F0','#ED2939'],
  by: ['#CF101A','#007C30'], be: ['#111','#FAE042','#ED2939'], ba: ['#002395','#FECB00'],
  bg: ['#F0F0F0','#00966E','#D62612'], hr: ['#171796','#F0F0F0','#FF0000'],
  cy: ['#F0F0F0','#D57800'], cz: ['#11457E','#F0F0F0','#D7141A'],
  dk: ['#C8102E','#F0F0F0'], ee: ['#0072CE','#111','#F0F0F0'],
  fi: ['#F0F0F0','#003580'], fr: ['#0055A4','#F0F0F0','#EF4135'],
  de: ['#000','#DD0000','#FFCE00'], gr: ['#0D5EAF','#F0F0F0'],
  hu: ['#CD2A3E','#F0F0F0','#436F4D'], is: ['#02529C','#F0F0F0','#D72828'],
  ie: ['#169B62','#F0F0F0','#FF883E'], it: ['#008C45','#F0F0F0','#CD212A'],
  xk: ['#244AA5','#D0A650'], lv: ['#9E3039','#F0F0F0'],
  li: ['#002B7F','#CE1126'], lt: ['#006A44','#FDB913','#C1272D'],
  lu: ['#ED2939','#F0F0F0','#00A1DE'], mt: ['#F0F0F0','#CF142B'],
  md: ['#0046AE','#FCD116','#CC092F'], mc: ['#CE1126','#F0F0F0'],
  me: ['#C40308','#D4AF37'], nl: ['#AE1C28','#F0F0F0','#21468B'],
  mk: ['#D20000','#FFE600'], no: ['#BA0C2F','#F0F0F0','#00205B'],
  pl: ['#F0F0F0','#DC143C'], pt: ['#046A38','#DA251D'],
  ro: ['#002B7F','#FCD116','#CE1126'], ru: ['#F0F0F0','#0039A6','#D52B1E'],
  sm: ['#F0F0F0','#5EB6E4'], rs: ['#C6363C','#0C4076'],
  sk: ['#F0F0F0','#0B4EA2','#EE1C25'], si: ['#005DA4','#F0F0F0','#ED1C24'],
  es: ['#AA151B','#F1BF00','#AA151B'], se: ['#006AA7','#FECC00'],
  ch: ['#D52B1E','#F0F0F0'], ua: ['#0057B7','#FFD700'],
  gb: ['#012169','#F0F0F0','#C8102E'], uk: ['#012169','#F0F0F0','#C8102E'],
  // Americas
  us: ['#B22234','#F0F0F0','#3C3B6E'], ca: ['#D80621','#F0F0F0','#D80621'],
  mx: ['#006847','#F0F0F0','#CE1126'], gt: ['#4997D0','#F0F0F0','#4997D0'],
  bz: ['#003F87','#CE1126'], sv: ['#0F47AF','#F0F0F0'],
  hn: ['#0073CF','#F0F0F0','#0073CF'], ni: ['#0067C6','#F0F0F0','#0067C6'],
  cr: ['#002B7F','#F0F0F0','#CE1126'], pa: ['#005293','#D21034','#F0F0F0'],
  cu: ['#002A8F','#CB1515','#F0F0F0'], jm: ['#009B3A','#111','#FED100'],
  ht: ['#00209F','#D21034'], do: ['#002D62','#CE1126'],
  tt: ['#CE1126','#F0F0F0','#111'], bb: ['#00267F','#FFC726'],
  bs: ['#00778B','#FFC72C','#111'], co: ['#FCD116','#003893','#CE1126'],
  ve: ['#FCE300','#003DA5','#EF3340'], ec: ['#FFD100','#034EA2','#E8112D'],
  pe: ['#D91023','#F0F0F0','#D91023'], br: ['#009C3B','#FFDF00','#002776'],
  bo: ['#D52B1E','#F5E100','#007934'], py: ['#D52B1E','#F0F0F0','#0038A8'],
  cl: ['#D52B1E','#F0F0F0','#0039A6'], ar: ['#74ACDF','#F0F0F0','#74ACDF'],
  uy: ['#001489','#F0F0F0'], gy: ['#009E49','#FCD116','#CE1126'],
  sr: ['#377E3F','#F0F0F0','#B40A2D'],
  // Asia
  ir: ['#239F40','#EEE','#DA0000'], tr: ['#E30A17','#9E0410'],
  jp: ['#F0F0F0','#BC002D'], kr: ['#F0F0F0','#CD2E3A','#0047A0'],
  kp: ['#024FA2','#ED1C27'], cn: ['#DE2910','#FFDE00'],
  tw: ['#000095','#FE0000'], hk: ['#DE2910','#F0F0F0'],
  mo: ['#00785E','#F0F0F0'], mn: ['#C4272F','#015197'],
  'in': ['#FF9933','#F0F0F0','#138808'], pk: ['#01411C','#F0F0F0'],
  bd: ['#006A4E','#F42A41'], lk: ['#8D153A','#EB7400','#00534E'],
  np: ['#DC143C','#003893'], mm: ['#FECB00','#34B233','#EA2839'],
  th: ['#A51931','#F0F0F0','#2D2A4A'], vn: ['#DA251D','#FFFF00'],
  la: ['#CE1126','#002868'], kh: ['#032EA1','#E00025'],
  my: ['#010066','#CC0001','#F0F0F0'], sg: ['#EF3340','#F0F0F0'],
  id: ['#CE1126','#F0F0F0'], ph: ['#0038A8','#CE1126','#FCD116'],
  bn: ['#F7E017','#111','#F0F0F0'], tl: ['#DC241F','#F0F0F0','#FFC72C'],
  af: ['#111','#BE0000','#009900'], uz: ['#0099B5','#F0F0F0','#1EB53A'],
  kz: ['#00AFCA','#FEC50C'], kg: ['#E8112D','#FFC72C'],
  tj: ['#CC0000','#F0F0F0','#006600'], tm: ['#28AE66','#F0F0F0'],
  az: ['#00B5E2','#F0F0F0','#E4002B'], am: ['#0033A0','#F0F0F0','#D90012'],
  ge: ['#F0F0F0','#CE1126'],
  // Middle East
  ae: ['#00732F','#F0F0F0','#FF0000'], sa: ['#006C35','#F0F0F0'],
  qa: ['#8A1538','#F0F0F0'], om: ['#008000','#F0F0F0'],
  kw: ['#007A33','#F0F0F0','#CE1126'], bh: ['#CE1126','#F0F0F0'],
  iq: ['#CE1126','#F0F0F0','#111'], jo: ['#111','#F0F0F0','#007A33'],
  lb: ['#ED1C24','#F0F0F0','#00A651'], sy: ['#CE1126','#F0F0F0','#111'],
  ye: ['#CE1126','#F0F0F0','#111'], il: ['#0038B8','#F0F0F0'],
  ps: ['#111','#F0F0F0','#007A33'],
  // Africa
  za: ['#007A4D','#FFB81C','#DE3831'], eg: ['#CE1126','#F0F0F0','#111'],
  ng: ['#008751','#F0F0F0','#008751'], ke: ['#111','#BB0000','#006600'],
  et: ['#009A44','#FCDD09','#0F47AF'], gh: ['#CE1126','#FCD116','#006B3F'],
  tz: ['#1EB53A','#FCD116','#00A3DD'], ug: ['#111','#D90000','#FCDC04'],
  ma: ['#C1272D','#006233'], dz: ['#006233','#F0F0F0'],
  tn: ['#E70013','#F0F0F0'], ly: ['#111','#E70013','#239E46'],
  sn: ['#00853F','#FDEF42','#E31B23'], ci: ['#F77F00','#F0F0F0','#009E60'],
  cm: ['#007A5E','#CE1126','#FCD116'], cd: ['#007FFF','#F7D618','#CE1021'],
  ao: ['#CE1126','#111'], mz: ['#007168','#111','#FCE100'],
  mg: ['#F0F0F0','#007E3A','#FC3D32'], mu: ['#EA2839','#1A206D','#FFD500','#00A551'],
  rw: ['#00A1DE','#FAD201','#20603D'], zm: ['#198A00','#EF7D00','#111'],
  zw: ['#319208','#FFD200','#DE2010'], bw: ['#6DA9E4','#111','#F0F0F0'],
  na: ['#003580','#009543','#D21034'], sd: ['#D21034','#F0F0F0','#007229'],
  // Oceania
  au: ['#00247D','#F0F0F0'], nz: ['#00247D','#CC142B'],
  fj: ['#002868','#68BFE5'], pg: ['#CE1126','#111'],
  ws: ['#CE1126','#002B7F'],
  // Territories
  gl: ['#F0F0F0','#D00C33'], pr: ['#3C3B6E','#CE1126','#F0F0F0'],
  gp: ['#0055A4','#F0F0F0','#EF4135'], re: ['#0055A4','#F0F0F0','#EF4135'],
  nc: ['#0055A4','#F0F0F0','#EF4135'], aw: ['#003DA5','#F0F0F0','#FFD100'],
  cw: ['#003DA5','#F9E814'],
};

const countryNames = {
  // All ISO 3166-1 alpha-2 codes map to themselves
  af:'AF', al:'AL', dz:'DZ', ad:'AD', ao:'AO', ar:'AR', am:'AM', au:'AU', at:'AT', az:'AZ',
  bs:'BS', bh:'BH', bd:'BD', bb:'BB', by:'BY', be:'BE', bz:'BZ', bj:'BJ', bt:'BT', bo:'BO',
  ba:'BA', bw:'BW', br:'BR', bn:'BN', bg:'BG', bf:'BF', bi:'BI', kh:'KH', cm:'CM', ca:'CA',
  cf:'CF', td:'TD', cl:'CL', cn:'CN', co:'CO', km:'KM', cg:'CG', cd:'CD', cr:'CR', ci:'CI',
  hr:'HR', cu:'CU', cy:'CY', cz:'CZ', dk:'DK', dj:'DJ', dm:'DM', do:'DO', ec:'EC', eg:'EG',
  sv:'SV', gq:'GQ', er:'ER', ee:'EE', et:'ET', fj:'FJ', fi:'FI', fr:'FR', ga:'GA', gm:'GM',
  ge:'GE', de:'DE', gh:'GH', gr:'GR', gd:'GD', gt:'GT', gn:'GN', gw:'GW', gy:'GY', ht:'HT',
  hn:'HN', hk:'HK', hu:'HU', is:'IS', 'in':'IN', id:'ID', ir:'IR', iq:'IQ', ie:'IE', il:'IL',
  it:'IT', jm:'JM', jp:'JP', jo:'JO', kz:'KZ', ke:'KE', ki:'KI', kp:'KP', kr:'KR', kw:'KW',
  kg:'KG', la:'LA', lv:'LV', lb:'LB', ls:'LS', lr:'LR', ly:'LY', li:'LI', lt:'LT', lu:'LU',
  mo:'MO', mk:'MK', mg:'MG', mw:'MW', my:'MY', mv:'MV', ml:'ML', mt:'MT', mh:'MH', mr:'MR',
  mu:'MU', mx:'MX', fm:'FM', md:'MD', mc:'MC', mn:'MN', me:'ME', ma:'MA', mz:'MZ', mm:'MM',
  na:'NA', nr:'NR', np:'NP', nl:'NL', nz:'NZ', ni:'NI', ne:'NE', ng:'NG', no:'NO', om:'OM',
  pk:'PK', pw:'PW', ps:'PS', pa:'PA', pg:'PG', py:'PY', pe:'PE', ph:'PH', pl:'PL', pt:'PT',
  qa:'QA', ro:'RO', ru:'RU', rw:'RW', kn:'KN', lc:'LC', vc:'VC', ws:'WS', sm:'SM', st:'ST',
  sa:'SA', sn:'SN', rs:'RS', sc:'SC', sl:'SL', sg:'SG', sk:'SK', si:'SI', sb:'SB', so:'SO',
  za:'ZA', ss:'SS', es:'ES', lk:'LK', sd:'SD', sr:'SR', sz:'SZ', se:'SE', ch:'CH', sy:'SY',
  tw:'TW', tj:'TJ', tz:'TZ', th:'TH', tl:'TL', tg:'TG', to:'TO', tt:'TT', tn:'TN', tr:'TR',
  tm:'TM', tv:'TV', ug:'UG', ua:'UA', ae:'AE', gb:'GB', uk:'GB', us:'US', uy:'UY', uz:'UZ',
  vu:'VU', ve:'VE', vn:'VN', ye:'YE', zm:'ZM', zw:'ZW',
  // Territories
  gl:'GL', pr:'PR', gp:'GP', re:'RE', nc:'NC', aw:'AW', cw:'CW', xk:'XK',
  // English name lookups
  'united states':'US', america:'US', 'united kingdom':'GB', england:'GB', scotland:'GB', wales:'GB',
  germany:'DE', france:'FR', netherlands:'NL', canada:'CA', japan:'JP', singapore:'SG',
  australia:'AU', sweden:'SE', finland:'FI', turkey:'TR', 'türkiye':'TR', iran:'IR',
  russia:'RU', india:'IN', korea:'KR', 'south korea':'KR', 'north korea':'KP',
  'hong kong':'HK', macau:'MO', italy:'IT', spain:'ES', brazil:'BR', switzerland:'CH',
  austria:'AT', poland:'PL', ireland:'IE', uae:'AE', emirates:'AE', moldova:'MD',
  romania:'RO', bulgaria:'BG', norway:'NO', denmark:'DK', belgium:'BE',
  hungary:'HU', croatia:'HR', serbia:'RS', ukraine:'UA', czech:'CZ', 'czech republic':'CZ',
  slovakia:'SK', slovenia:'SI', iceland:'IS', luxembourg:'LU', albania:'AL',
  kazakhstan:'KZ', 'south africa':'ZA', thailand:'TH', vietnam:'VN', estonia:'EE',
  lithuania:'LT', latvia:'LV', portugal:'PT', cyprus:'CY', greece:'GR',
  guatemala:'GT', peru:'PE', argentina:'AR', mexico:'MX', malaysia:'MY',
  indonesia:'ID', philippines:'PH', israel:'IL', 'saudi arabia':'SA', qatar:'QA',
  oman:'OM', taiwan:'TW', armenia:'AM', azerbaijan:'AZ', georgia:'GE',
  colombia:'CO', chile:'CL', ecuador:'EC', bosnia:'BA', china:'CN', montenegro:'ME',
  'sri lanka':'LK', greenland:'GL', panama:'PA', uruguay:'UY', 'costa rica':'CR',
  venezuela:'VE', nigeria:'NG', kenya:'KE', egypt:'EG', pakistan:'PK',
  bangladesh:'BD', nepal:'NP', myanmar:'MM', cambodia:'KH', laos:'LA',
  afghanistan:'AF', iraq:'IQ', jordan:'JO', lebanon:'LB', syria:'SY', yemen:'YE',
  kuwait:'KW', bahrain:'BH', palestine:'PS', morocco:'MA', algeria:'DZ',
  tunisia:'TN', libya:'LY', senegal:'SN', ghana:'GH', cameroon:'CM',
  ethiopia:'ET', tanzania:'TZ', uganda:'UG', angola:'AO', mozambique:'MZ',
  madagascar:'MG', rwanda:'RW', zambia:'ZM', zimbabwe:'ZW', botswana:'BW',
  namibia:'NA', sudan:'SD', 'ivory coast':'CI', congo:'CG', 'new zealand':'NZ',
  fiji:'FJ', jamaica:'JM', haiti:'HT', 'dominican republic':'DO',
  'trinidad and tobago':'TT', bahamas:'BS', barbados:'BB', cuba:'CU',
  honduras:'HN', nicaragua:'NI', 'el salvador':'SV', belize:'BZ',
  bolivia:'BO', paraguay:'PY', guyana:'GY', suriname:'SR',
  mongolia:'MN', brunei:'BN', 'timor-leste':'TL', uzbekistan:'UZ',
  kyrgyzstan:'KG', tajikistan:'TJ', turkmenistan:'TM', belarus:'BY',
  malta:'MT', andorra:'AD', liechtenstein:'LI', monaco:'MC', 'san marino':'SM',
  kosovo:'XK', macedonia:'MK', 'north macedonia':'MK',
  // Persian names
  'آلمان':'DE', 'فرانسه':'FR', 'هلند':'NL', 'ترکیه':'TR', 'ایران':'IR',
  'آمریکا':'US', 'ژاپن':'JP', 'کانادا':'CA', 'انگلیس':'GB', 'مولداوی':'MD',
  'رومانی':'RO', 'نروژ':'NO', 'دانمارک':'DK', 'بلژیک':'BE', 'مجارستان':'HU',
  'اوکراین':'UA', 'صربستان':'RS', 'سوئد':'SE', 'سوئیس':'CH', 'ایتالیا':'IT',
  'روسیه':'RU', 'هند':'IN', 'کره':'KR', 'اسپانیا':'ES', 'برزیل':'BR',
  'اتریش':'AT', 'لهستان':'PL', 'ایرلند':'IE', 'امارات':'AE', 'بلغارستان':'BG',
  'استونی':'EE', 'قزاقستان':'KZ', 'کرواسی':'HR', 'اسلوونی':'SI',
  'ایسلند':'IS', 'لوکزامبورگ':'LU', 'آلبانی':'AL', 'آفریقای جنوبی':'ZA',
  'تایلند':'TH', 'ویتنام':'VN', 'لیتوانی':'LT', 'لتونی':'LV', 'پرتغال':'PT',
  'قبرس':'CY', 'یونان':'GR', 'آرژانتین':'AR', 'مکزیک':'MX',
  'مالزی':'MY', 'اندونزی':'ID', 'فیلیپین':'PH', 'اسرائیل':'IL',
  'عربستان':'SA', 'قطر':'QA', 'عمان':'OM', 'تایوان':'TW',
  'ارمنستان':'AM', 'آذربایجان':'AZ', 'گرجستان':'GE', 'سنگاپور':'SG',
  'استرالیا':'AU', 'فنلاند':'FI', 'چک':'CZ', 'اسلواکی':'SK',
  'کلمبیا':'CO', 'شیلی':'CL', 'اکوادور':'EC', 'بوسنی':'BA', 'چین':'CN',
  'مونته‌نگرو':'ME', 'سریلانکا':'LK', 'گرینلند':'GL', 'پاناما':'PA',
  'اروگوئه':'UY', 'کاستاریکا':'CR', 'ونزوئلا':'VE', 'نیجریه':'NG',
  'کنیا':'KE', 'مصر':'EG', 'پاکستان':'PK', 'بنگلادش':'BD', 'نپال':'NP', 'میانمار':'MM',
  'افغانستان':'AF', 'عراق':'IQ', 'اردن':'JO', 'لبنان':'LB', 'سوریه':'SY',
  'یمن':'YE', 'کویت':'KW', 'بحرین':'BH', 'فلسطین':'PS', 'مراکش':'MA',
  'الجزایر':'DZ', 'تونس':'TN', 'لیبی':'LY', 'سنگال':'SN', 'غنا':'GH',
  'کامرون':'CM', 'اتیوپی':'ET', 'تانزانیا':'TZ', 'اوگاندا':'UG', 'آنگولا':'AO',
  'موزامبیک':'MZ', 'ماداگاسکار':'MG', 'رواندا':'RW', 'زامبیا':'ZM',
  'زیمبابوه':'ZW', 'بوتسوانا':'BW', 'نامیبیا':'NA', 'سودان':'SD',
  'نیوزیلند':'NZ', 'فیجی':'FJ', 'جامائیکا':'JM', 'هائیتی':'HT',
  'کوبا':'CU', 'هندوراس':'HN', 'نیکاراگوئه':'NI', 'بولیوی':'BO',
  'پاراگوئه':'PY', 'مغولستان':'MN', 'بروئنای':'BN', 'ازبکستان':'UZ',
  'قرقیزستان':'KG', 'تاجیکستان':'TJ', 'ترکمنستان':'TM', 'بلاروس':'BY',
  'مالت':'MT', 'کوزوو':'XK', 'مقدونیه':'MK', 'کامبوج':'KH', 'لائوس':'LA',
  'کره شمالی':'KP', 'ماکائو':'MO',
};

function getCountryCode(name, country) {
  // If country code is provided directly, use it
  if (country) return country.toLowerCase();
  if (!name) return null;
  const n = name.toLowerCase();
  // Try 2-letter prefix first (e.g. "nl-amsterdam-01")
  const m = n.match(/^([a-z]{2})[-_.\s]/);
  if (m && countryNames[m[1]]) return countryNames[m[1]].toLowerCase();
  for (const [key, cc] of Object.entries(countryNames)) {
    if (n.includes(key)) return cc.toLowerCase();
  }
  return null;
}

let _flagId = 0;
function getFlagHTML(name, size, country) {
  size = size || 32;
  const cc = getCountryCode(name, country);
  if (!cc) return `<span class="flag-circle flag-globe" style="width:${size}px;height:${size}px;font-size:${size*0.6}px">🌐</span>`;
  const colors = countryColors[cc] || ['#666','#999'];
  const r = size / 2;
  const cid = 'fc' + (++_flagId);
  // Countries with vertical stripe flags
  const verticalFlags = new Set(['fr','it','ie','be','ad','ro','md','ci','cm','ml','td','gn','sn','mg','mx','gt','pe','ca','ng']);
  const isVertical = verticalFlags.has(cc);
  const n = Math.min(colors.length, colors.length <= 2 ? 2 : 3);
  let rects;
  if (isVertical) {
    const w = (size/n).toFixed(1);
    rects = colors.slice(0,n).map((c,i) => `<rect x="${(size*i/n).toFixed(1)}" width="${w}" height="${size}" fill="${c}"/>`).join('');
  } else {
    const h = (size/n).toFixed(1);
    rects = colors.slice(0,n).map((c,i) => `<rect y="${(size*i/n).toFixed(1)}" width="${size}" height="${h}" fill="${c}"/>`).join('');
  }
  const svg = `<svg width="${size}" height="${size}" viewBox="0 0 ${size} ${size}"><defs><clipPath id="${cid}"><circle cx="${r}" cy="${r}" r="${r}"/></clipPath></defs><g clip-path="url(#${cid})">${rects}</g><circle cx="${r}" cy="${r}" r="${r-0.5}" fill="none" stroke="rgba(255,255,255,0.15)" stroke-width="1"/></svg>`;
  return `<span class="flag-circle" style="width:${size}px;height:${size}px">${svg}</span>`;
}

// Kept for backward compat but prefer getFlagHTML
function getFlag(name) {
  const cc = getCountryCode(name);
  return cc ? cc.toUpperCase() : '🌐';
}

// ========== Credentials Dialog ==========
function showCredDialog(profileId) {
  document.getElementById('credProfileId').value = profileId;
  // Try to load existing credentials
  window.go.main.App.GetCredentials(profileId).then(creds => {
    document.getElementById('credUser').value = (creds && creds.username) || '';
    document.getElementById('credPass').value = (creds && creds.password) || '';
  }).catch(() => {});
  document.getElementById('credOverlay').classList.add('show');
  document.getElementById('credDialog').classList.add('show');
  document.getElementById('credUser').focus();
}

function closeCredDialog() {
  document.getElementById('credOverlay').classList.remove('show');
  document.getElementById('credDialog').classList.remove('show');
  document.getElementById('credUser').value = '';
  document.getElementById('credPass').value = '';
  document.getElementById('credProfileId').value = '';
}

async function saveCredAndConnect() {
  const profileId = document.getElementById('credProfileId').value;
  const user = document.getElementById('credUser').value.trim();
  const pass = document.getElementById('credPass').value.trim();
  if (!user || !pass) return;

  try {
    await window.go.main.App.SaveCredentials(profileId, user, pass);
  } catch (_) {}
  closeCredDialog();

  // Now connect
  selectedServerID = profileId;
  setVpnState('connecting');
  try {
    const result = await window.go.main.App.Connect(selectedServerID);
    if (result.error) {
      setVpnState('off');
      showToast(result.error);
    }
  } catch (e) {
    setVpnState('off');
    showToast(t('connect_error'));
  }
}

// ========== Telegram Proxy ==========
let tgProxies = [];

async function loadTgProxies() {
  const list = document.getElementById('tgProxyList');
  list.innerHTML = '<div class="empty-msg">' + escHTML(t('tg_proxy_loading')) + '</div>';
  tgProxies = [];

  try {
    const proxies = await window.go.main.App.FetchTelegramProxies();
    if (!proxies || proxies.length === 0) {
      list.innerHTML = '<div class="empty-msg">' + escHTML(t('tg_proxy_empty')) + '</div>';
      return;
    }
    tgProxies = proxies.map(p => ({ ...p, ping: -1, pinging: true }));
    renderTgProxies();
    // Ping all proxies
    for (let i = 0; i < tgProxies.length; i++) {
      pingTgProxy(i);
    }
  } catch (e) {
    list.innerHTML = '<div class="empty-msg">' + escHTML(t('error')) + '</div>';
  }
}

async function pingTgProxy(index) {
  const p = tgProxies[index];
  try {
    const ms = await window.go.main.App.PingTelegramProxy(p.server, p.port);
    tgProxies[index].ping = ms;
  } catch (_) {
    tgProxies[index].ping = -1;
  }
  tgProxies[index].pinging = false;
  renderTgProxies();
}

function renderTgProxies() {
  const list = document.getElementById('tgProxyList');
  // Sort: pinging first, then by ping ascending, timeout last
  const sorted = [...tgProxies].sort((a, b) => {
    if (a.pinging && !b.pinging) return 1;
    if (!a.pinging && b.pinging) return -1;
    if (a.ping === -1 && b.ping !== -1) return 1;
    if (a.ping !== -1 && b.ping === -1) return -1;
    return a.ping - b.ping;
  });

  let html = '';
  for (const p of sorted) {
    let pingText, pingClass;
    if (p.pinging) {
      pingText = t('tg_proxy_pinging');
      pingClass = 'ping-mid';
    } else if (p.ping === -1) {
      pingText = t('tg_proxy_timeout');
      pingClass = 'ping-fail';
    } else if (p.ping < 150) {
      pingText = t('tg_proxy_ms').replace('{0}', p.ping);
      pingClass = 'ping-good';
    } else if (p.ping < 500) {
      pingText = t('tg_proxy_ms').replace('{0}', p.ping);
      pingClass = 'ping-mid';
    } else {
      pingText = t('tg_proxy_ms').replace('{0}', p.ping);
      pingClass = 'ping-bad';
    }

    const bgColor = p.ping > 0 && p.ping < 150 ? 'rgba(76,175,80,0.15)' :
                     p.ping > 0 && p.ping < 500 ? 'rgba(255,193,7,0.15)' :
                     'rgba(157,150,232,0.15)';

    html += '<div class="tg-proxy-card" onclick="openTgProxy(\'' + escAttr(p.tgLink) + '\',\'' + escAttr(p.webLink) + '\')">' +
      '<div class="tg-proxy-icon" style="background:' + bgColor + '">' +
        '<svg viewBox="0 0 24 24" fill="#9D96E8" width="20" height="20"><path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm4.64 6.8c-.15 1.58-.8 5.42-1.13 7.19-.14.75-.42 1-.68 1.03-.58.05-1.02-.38-1.58-.75-.88-.58-1.38-.94-2.23-1.5-.99-.65-.35-1.01.22-1.59.15-.15 2.71-2.48 2.76-2.69a.2.2 0 0 0-.05-.18c-.06-.05-.14-.03-.21-.02-.09.02-1.49.95-4.22 2.79-.4.27-.76.41-1.08.4-.36-.01-1.04-.2-1.55-.37-.63-.2-1.12-.31-1.08-.66.02-.18.27-.36.74-.55 2.92-1.27 4.86-2.11 5.83-2.51 2.78-1.16 3.35-1.36 3.73-1.36.08 0 .27.02.39.12.1.08.13.19.14.27-.01.06.01.24 0 .38z"/></svg>' +
      '</div>' +
      '<div class="tg-proxy-info">' +
        '<div class="tg-proxy-server">' + escHTML(p.server) + '</div>' +
        '<div class="tg-proxy-port">Port: ' + p.port + '</div>' +
      '</div>' +
      '<div class="tg-proxy-ping ' + pingClass + '">' + escHTML(pingText) + '</div>' +
    '</div>';
  }
  list.innerHTML = html;
}

async function openTgProxy(tgLink, webLink) {
  try {
    await window.go.main.App.OpenTelegramProxy(tgLink, webLink);
  } catch (_) {
    if (window.runtime && webLink) window.runtime.BrowserOpenURL(webLink);
  }
}

// ========== Connect Button Particle Animation ==========
const connectParticles = [];
let particleFrame = null;

function startParticleAnimation() {
  if (particleFrame) return;
  function loop() {
    drawParticles();
    particleFrame = requestAnimationFrame(loop);
  }
  particleFrame = requestAnimationFrame(loop);
}

function drawParticles() {
  const c = document.getElementById('particleCanvas');
  if (!c) return;
  const size = 200;
  c.width = size * devicePixelRatio;
  c.height = size * devicePixelRatio;
  const ctx = c.getContext('2d');
  ctx.scale(devicePixelRatio, devicePixelRatio);
  ctx.clearRect(0, 0, size, size);
  const cx = size / 2, cy = size / 2;
  const core = size * 0.21; // inner button radius

  if (vpnState === 'connecting') {
    // Spawn particles at edge moving inward
    for (let i = 0; i < 2; i++) {
      if (Math.random() < 0.8) {
        const angle = Math.random() * Math.PI * 2;
        connectParticles.push({
          a: angle, r: size * 0.47,
          v: size * (0.18 + Math.random() * 0.12),
          s: 1.2 + Math.random() * 1.5,
          life: 1
        });
      }
    }
  }

  for (let i = connectParticles.length - 1; i >= 0; i--) {
    const p = connectParticles[i];
    p.r -= p.v * 0.016;
    p.a += 0.035;
    if (p.r < core) { connectParticles.splice(i, 1); continue; }
    const x = cx + Math.cos(p.a) * p.r;
    const y = cy + Math.sin(p.a) * p.r;
    const alpha = Math.min(1, (p.r - core) / (size * 0.1));
    ctx.beginPath();
    ctx.arc(x, y, p.s, 0, Math.PI * 2);
    ctx.fillStyle = `rgba(255, ${70 + Math.random() * 100 | 0}, 90, ${alpha * 0.7})`;
    ctx.fill();
  }
}

// Auto-start particle animation
startParticleAnimation();
// Also kick off water/ping animation on load
requestAnimationFrame(drawStatsFrame);
