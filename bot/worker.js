/**
 * IranUnlocked activation bot — Cloudflare Worker (single file, no build step).
 *
 * Flow: the app shows a device code and opens  t.me/<bot>?start=<DEVICECODE>.
 * The bot checks that the user is a member of the channel and replies with an
 * activation code signed (ECDSA P-256 / SHA-256) for that device, valid VALID_DAYS days.
 * The app verifies the signature offline with the embedded public key.
 *
 * Secrets / variables (Workers → Settings → Variables and Secrets):
 *   BOT_TOKEN        (secret)  token from @BotFather
 *   PRIVATE_KEY      (secret)  the private key JWK (contents of private.jwk.json)
 *   WEBHOOK_SECRET   (secret)  any random string (letters/digits/_-), also protects /setup
 *   CHANNEL          (text)    @IranUnlocked
 *   VALID_DAYS       (text)    30
 *   OWNER_ID         (text)    your Telegram numeric id (to use /stats in the bot) — optional
 *
 * KV (optional, for stats): bind a KV namespace named STATS (Workers → Settings → Bindings).
 *   Stats are anonymous: only a per-device code + expiry are stored (no IP, no logs).
 *   View them privately via  /stats?key=<WEBHOOK_SECRET>  or by sending /stats to the bot as OWNER_ID.
 */

const CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    // One-time setup: open https://<worker>/setup?key=<WEBHOOK_SECRET> in a browser.
    if (url.pathname === "/setup") {
      if (url.searchParams.get("key") !== env.WEBHOOK_SECRET) return new Response("forbidden", { status: 403 });
      const hook = `${url.origin}/telegram`;
      const r = await tg(env, "setWebhook", {
        url: hook,
        secret_token: env.WEBHOOK_SECRET,
        allowed_updates: ["message", "callback_query"],
        drop_pending_updates: true,
      });
      await tg(env, "setMyCommands", { commands: [{ command: "start", description: "Activation / فعال‌سازی" }] });
      return new Response(JSON.stringify(r, null, 2), { headers: { "content-type": "application/json" } });
    }

    // Private stats page: open https://<worker>/stats?key=<WEBHOOK_SECRET>
    if (url.pathname === "/stats") {
      if (url.searchParams.get("key") !== env.WEBHOOK_SECRET) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return new Response("Bind a KV namespace named STATS to enable stats.", { status: 200 });
      const s = await computeStats(env);
      const html =
        `<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">` +
        `<title>IranUnlocked stats</title>` +
        `<body style="font-family:system-ui;background:#0d0d0f;color:#eee;margin:0;padding:40px;text-align:center">` +
        `<h2 style="color:#F0384E">IranUnlocked</h2>` +
        `<div style="display:flex;gap:14px;justify-content:center;flex-wrap:wrap;margin-top:24px">` +
        card("کل کاربران", s.total, "#5BA6EE") +
        card("فعال", s.active, "#43C49E") +
        card("منقضی‌شده", s.expired, "#EF9F27") +
        `</div><p style="color:#888;margin-top:28px;font-size:13px">به‌روز: ${new Date().toISOString().replace("T"," ").slice(0,16)} UTC</p></body>`;
      return new Response(html, { headers: { "content-type": "text/html; charset=utf-8" } });
    }

    if (url.pathname === "/telegram" && request.method === "POST") {
      if (request.headers.get("X-Telegram-Bot-Api-Secret-Token") !== env.WEBHOOK_SECRET) {
        return new Response("forbidden", { status: 403 });
      }
      const update = await request.json();
      try {
        await handleUpdate(update, env);
      } catch (e) {
        console.log("error", e && e.stack ? e.stack : e);
      }
      return new Response("ok");
    }

    return new Response("IranUnlocked activation bot is running.");
  },
};

// ---------------------------------------------------------------- telegram

async function tg(env, method, body) {
  const r = await fetch(`https://api.telegram.org/bot${env.BOT_TOKEN}/${method}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  });
  return r.json();
}

function t(lang, key, ...args) {
  const fa = {
    welcome:
      "سلام! 👋\nبرای فعال‌سازی برنامه IranUnlocked:\n\n" +
      "۱. برنامه را باز کنید و وارد صفحه فعال‌سازی شوید.\n" +
      "۲. دکمه «دریافت کد از ربات» را بزنید، یا کد دستگاه را همین‌جا بفرستید.",
    badCode: "کد دستگاه معتبر نیست. کد ۱۰ حرفی داخل برنامه را دقیقاً بفرستید (مثل ABCDE-12345).",
    join: "برای دریافت کد فعال‌سازی باید عضو کانال {0} باشید.\nبعد از عضویت، دکمه «عضو شدم» را بزنید.",
    joinBtn: "📢 عضویت در کانال",
    checkBtn: "✅ عضو شدم",
    notYet: "هنوز عضو کانال نیستید.",
    code:
      "✅ کد فعال‌سازی شما (برای کپی روی آن بزنید):\n\n<code>{0}</code>\n\n" +
      "این کد فقط روی همین دستگاه کار می‌کند و تا {1} روز معتبر است.\n" +
      "کد را کپی کنید و در برنامه، صفحه فعال‌سازی، دکمه «فعال‌سازی» را بزنید.\n\n" +
      "⚠️ توجه: در صورت ترک کانال، حساب شما در فهرست سیاه قرار می‌گیرد و دیگر امکان عضویت مجدد در کانال و فعال‌سازی دوباره‌ی برنامه را نخواهید داشت.",
    app:
      "📥 دانلود برنامه IranUnlocked:\n\n" +
      "• بیشتر گوشی‌ها (arm64):\nhttps://github.com/IranUnlocked/IranUnlocked/releases/latest/download/IranUnlocked-arm64-v8a.apk\n\n" +
      "• گوشی‌های قدیمی (armeabi-v7a):\nhttps://github.com/IranUnlocked/IranUnlocked/releases/latest/download/IranUnlocked-armeabi-v7a.apk\n\n" +
      "• نسخه‌ی همگانی (universal):\nhttps://github.com/IranUnlocked/IranUnlocked/releases/latest/download/IranUnlocked-universal.apk",
    appBtn: "📥 دانلود برنامه",
    error: "خطایی رخ داد، لطفاً دوباره تلاش کنید.",
  };
  const en = {
    welcome:
      "Hi! 👋\nTo activate the IranUnlocked app:\n\n" +
      "1. Open the app and go to the activation screen.\n" +
      "2. Tap “Get code from bot”, or send your device code here.",
    badCode: "That device code is not valid. Send the exact 10-character code shown in the app (like ABCDE-12345).",
    join: "You need to join {0} to get an activation code.\nAfter joining, tap “I joined”.",
    joinBtn: "📢 Join the channel",
    checkBtn: "✅ I joined",
    notYet: "You are not a member of the channel yet.",
    code:
      "✅ Your activation code (tap to copy):\n\n<code>{0}</code>\n\n" +
      "It only works on this device and is valid for {1} days.\n" +
      "Copy it, then tap “Activate” on the app’s activation screen.\n\n" +
      "⚠️ Note: if you leave the channel, your account will be blacklisted — you will not be able to rejoin the channel or activate the app again.",
    app:
      "📥 Download IranUnlocked:\n\n" +
      "• Most phones (arm64):\nhttps://github.com/IranUnlocked/IranUnlocked/releases/latest/download/IranUnlocked-arm64-v8a.apk\n\n" +
      "• Older phones (armeabi-v7a):\nhttps://github.com/IranUnlocked/IranUnlocked/releases/latest/download/IranUnlocked-armeabi-v7a.apk\n\n" +
      "• Universal:\nhttps://github.com/IranUnlocked/IranUnlocked/releases/latest/download/IranUnlocked-universal.apk",
    appBtn: "📥 Download the app",
    error: "Something went wrong, please try again.",
  };
  const dict = lang && lang.startsWith("en") ? en : fa;
  let s = dict[key] || fa[key];
  args.forEach((a, i) => (s = s.replace(`{${i}}`, a)));
  return s;
}

function langMenu(lang) {
  return [
    [{ text: "🇮🇷 فارسی", callback_data: "lang:fa" }, { text: "🇬🇧 English", callback_data: "lang:en" }],
    [{ text: t(lang, "appBtn"), callback_data: "app" }],
  ];
}

/** Per-user language, stored in KV. Defaults to Persian. */
/** Sends the three release APKs as documents (with the link as caption, and a text fallback). */
async function sendApp(env, chatId, lang) {
  const base = "https://github.com/IranUnlocked/IranUnlocked/releases/latest/download/";
  const en = lang === "en";
  await tg(env, "sendMessage", { chat_id: chatId, text: en ? "📥 Download IranUnlocked:" : "📥 دانلود برنامه IranUnlocked:" });
  const items = [
    ["IranUnlocked-arm64-v8a.apk", en ? "Most phones (arm64)" : "بیشتر گوشی‌ها (arm64)"],
    ["IranUnlocked-armeabi-v7a.apk", en ? "Older phones (armeabi-v7a)" : "گوشی‌های قدیمی (armeabi-v7a)"],
    ["IranUnlocked-universal.apk", en ? "Universal" : "نسخه‌ی همگانی (universal)"],
  ];
  for (const [name, label] of items) {
    const url = base + name;
    let okSent = false;
    try {
      const fr = await fetch(url);
      if (fr.ok) {
        const blob = await fr.blob();
        const fd = new FormData();
        fd.append("chat_id", String(chatId));
        fd.append("caption", label);
        fd.append("document", blob, name);
        const r = await fetch(`https://api.telegram.org/bot${env.BOT_TOKEN}/sendDocument`, { method: "POST", body: fd });
        const j = await r.json();
        okSent = j && j.ok;
      }
    } catch (_) {}
    // fall back to a link if the file is too big (>50MB) or the upload failed
    if (!okSent) {
      await tg(env, "sendMessage", { chat_id: chatId, text: label + ":\n" + url, disable_web_page_preview: true });
    }
  }
}

async function getLang(env, userId) {
  if (env.STATS && userId) {
    const v = await env.STATS.get("lang:" + userId);
    if (v) return v;
  }
  return "fa";
}
async function setLang(env, userId, lang) {
  if (env.STATS && userId) await env.STATS.put("lang:" + userId, lang);
}

async function handleUpdate(update, env) {
  if (update.message) {
    const m = update.message;
    if (m.chat.type !== "private") return;
    const lang = await getLang(env, m.from && m.from.id);
    const text = (m.text || "").trim();
    if (text === "/stats") {
      if (env.OWNER_ID && String(m.from.id) === String(env.OWNER_ID) && env.STATS) {
        const s = await computeStats(env);
        await tg(env, "sendMessage", { chat_id: m.chat.id, text: `👥 کل کاربران: ${s.total}\n✅ فعال: ${s.active}\n⏳ منقضی‌شده: ${s.expired}` });
      }
      return;
    }
    let candidate = text;
    if (text.startsWith("/start")) {
      candidate = text.slice(6).trim();
      if (!candidate) {
        await tg(env, "sendMessage", {
          chat_id: m.chat.id,
          text: t(lang, "welcome"),
          reply_markup: { inline_keyboard: langMenu(lang) },
        });
        return;
      }
    }
    if (text === "/app") {
      await sendApp(env, m.chat.id, lang);
      return;
    }
    const device = parseDevice(candidate);
    if (!device) {
      await tg(env, "sendMessage", { chat_id: m.chat.id, text: t(lang, "badCode") });
      return;
    }
    await issue(env, m.chat.id, m.from.id, device, lang);
    return;
  }

  if (update.callback_query) {
    const q = update.callback_query;
    let lang = await getLang(env, q.from && q.from.id);
    const data = q.data || "";
    if (data.startsWith("lang:")) {
      lang = data.slice(5) === "en" ? "en" : "fa";
      await setLang(env, q.from.id, lang);
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await tg(env, "sendMessage", {
        chat_id: q.message.chat.id,
        text: t(lang, "welcome"),
        reply_markup: { inline_keyboard: langMenu(lang) },
      });
      return;
    }
    if (data === "app") {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await sendApp(env, q.message.chat.id, lang);
      return;
    }
    if (data.startsWith("chk:")) {
      const device = parseDevice(data.slice(4));
      const member = device && (await isMember(env, q.from.id));
      if (!member) {
        await tg(env, "answerCallbackQuery", { callback_query_id: q.id, text: t(lang, "notYet"), show_alert: true });
        return;
      }
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await issue(env, q.message.chat.id, q.from.id, device, lang);
    }
  }
}

async function isMember(env, userId) {
  const r = await tg(env, "getChatMember", { chat_id: env.CHANNEL, user_id: userId });
  if (!r.ok) {
    console.log("getChatMember failed", JSON.stringify(r));
    return false;
  }
  const st = r.result.status;
  return st === "creator" || st === "administrator" || st === "member" || (st === "restricted" && r.result.is_member);
}

async function issue(env, chatId, userId, device, lang) {
  const channel = env.CHANNEL || "@IranUnlocked";
  if (!(await isMember(env, userId))) {
    await tg(env, "sendMessage", {
      chat_id: chatId,
      text: t(lang, "join", channel),
      reply_markup: {
        inline_keyboard: [
          [{ text: t(lang, "joinBtn"), url: `https://t.me/${channel.replace(/^@/, "")}` }],
          [{ text: t(lang, "checkBtn"), callback_data: `chk:${encodeDevice(device)}` }],
        ],
      },
    });
    return;
  }
  const days = parseInt(env.VALID_DAYS || "30", 10);
  const code = await makeCode(env, device, userId, days);
  await recordActivation(env, device, userId, days);
  await tg(env, "sendMessage", { chat_id: chatId, text: t(lang, "code", code, String(days)), parse_mode: "HTML" });
}

// ---------------------------------------------------------------- stats (anonymous)

/** Records an activation keyed by device code. Metadata only: expiry + first-seen. No IP, no logs. */
async function recordActivation(env, device, userId, days) {
  if (!env.STATS) return;
  const id = "dev:" + encodeDevice(device);
  const now = Math.floor(Date.now() / 1000);
  let first = now;
  try {
    const prev = await env.STATS.getWithMetadata(id);
    if (prev && prev.metadata && prev.metadata.first) first = prev.metadata.first;
  } catch (e) { /* ignore */ }
  try {
    await env.STATS.put(id, "", { metadata: { exp: now + days * 86400, first, last: now } });
  } catch (e) { console.log("stats put failed", e); }
}

/** Counts unique devices ever activated, and how many are currently expired/active. */
async function computeStats(env) {
  const now = Math.floor(Date.now() / 1000);
  let cursor = undefined, total = 0, expired = 0, active = 0;
  do {
    const list = await env.STATS.list({ prefix: "dev:", cursor, limit: 1000 });
    for (const k of list.keys) {
      total++;
      const exp = k.metadata && k.metadata.exp;
      if (exp && exp < now) expired++; else active++;
    }
    cursor = list.list_complete ? null : list.cursor;
  } while (cursor);
  return { total, expired, active };
}

function card(label, value, color) {
  return `<div style="background:#17171c;border-radius:16px;padding:22px 26px;min-width:110px">` +
    `<div style="font-size:34px;font-weight:600;color:${color}">${value}</div>` +
    `<div style="color:#aaa;font-size:13px;margin-top:6px">${label}</div></div>`;
}

// ---------------------------------------------------------------- codes

/** 10 Crockford base32 chars (dashes/spaces ignored) -> 6 bytes, or null */
function parseDevice(s) {
  const clean = (s || "").toUpperCase().replace(/[\s-]/g, "").replace(/O/g, "0").replace(/[IL]/g, "1");
  if (!/^[0-9A-HJKMNP-TV-Z]{10}$/.test(clean)) return null;
  let bits = 0n;
  for (const ch of clean) bits = (bits << 5n) | BigInt(CROCKFORD.indexOf(ch));
  const out = new Uint8Array(6);
  for (let i = 5; i >= 0; i--) { out[i] = Number(bits & 0xffn); bits >>= 8n; }
  return out;
}

function encodeDevice(bytes) {
  let bits = 0n;
  for (const b of bytes) bits = (bits << 8n) | BigInt(b);
  let s = "";
  for (let i = 0; i < 10; i++) { s = CROCKFORD[Number(bits & 31n)] + s; bits >>= 5n; }
  return s;
}

function b64url(bytes) {
  let bin = "";
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

let cachedKey = null;
async function signingKey(env) {
  if (!cachedKey) {
    const jwk = typeof env.PRIVATE_KEY === "string" ? JSON.parse(env.PRIVATE_KEY) : env.PRIVATE_KEY;
    cachedKey = await crypto.subtle.importKey("jwk", jwk, { name: "ECDSA", namedCurve: "P-256" }, false, ["sign"]);
  }
  return cachedKey;
}

/** payload = ver(1) | device(6) | expiry unix seconds (4, BE) | telegram user id (8, BE); code = "IU-" + b64url(payload | sig64) */
async function makeCode(env, device, userId, days) {
  const payload = new Uint8Array(19);
  const dv = new DataView(payload.buffer);
  payload[0] = 1;
  payload.set(device, 1);
  dv.setUint32(7, Math.floor(Date.now() / 1000) + days * 86400);
  dv.setBigUint64(11, BigInt(userId));
  const sig = new Uint8Array(await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, await signingKey(env), payload));
  const all = new Uint8Array(payload.length + sig.length);
  all.set(payload);
  all.set(sig, payload.length);
  return "IU-" + b64url(all);
}
