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
 *   WEBHOOK_SECRET   (secret)  any random string — protects /telegram webhook
 *   ADMIN_SECRET     (secret)  separate secret for admin endpoints (falls back to WEBHOOK_SECRET if not set)
 *   CHANNEL          (text)    @IranUnlocked
 *   VALID_DAYS       (text)    30
 *   OWNER_ID         (text)    your Telegram numeric id (to use /stats in the bot) — optional
 *
 * KV (optional, for stats): bind a KV namespace named STATS (Workers → Settings → Bindings).
 *   Stats are anonymous: only a per-device code, expiry, and hashed user ID are stored (no names, no usernames, no IP, no logs).
 *   View them privately via  /stats?key=<WEBHOOK_SECRET>  or by sending /stats to the bot as OWNER_ID.
 */

const CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    // One-time setup: open https://<worker>/setup?key=<WEBHOOK_SECRET> in a browser.
    if (url.pathname === "/setup") {
      if (!checkWebhook(request, url, env)) return new Response("forbidden", { status: 403 });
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

    // JSON stats API for admin app: GET /stats-json?key=<WEBHOOK_SECRET>
    if (url.pathname === "/stats-json") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return new Response(JSON.stringify({total:0,active:0,expired:0}), { headers: { "content-type": "application/json" } });
      const s = await computeStats(env);
      return new Response(JSON.stringify(s), { headers: { "content-type": "application/json", "access-control-allow-origin": "*" } });
    }

    // Private stats page: open https://<worker>/stats?key=<WEBHOOK_SECRET>
    if (url.pathname === "/stats") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return new Response("Bind a KV namespace named STATS to enable stats.", { status: 200 });
      const s = await computeStats(env);
      const html =
        `<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">` +
        `<title>IranUnlocked stats</title>` +
        `<body style="font-family:system-ui;background:#0d0d0f;color:#eee;margin:0;padding:40px;text-align:center">` +
        `<h2 style="color:#F0384E">IranUnlocked</h2>` +
        `<div style="display:flex;gap:14px;justify-content:center;flex-wrap:wrap;margin-top:24px">` +
        statsCard("کل کاربران", s.total, "#5BA6EE") +
        statsCard("فعال", s.active, "#43C49E") +
        statsCard("منقضی‌شده", s.expired, "#EF9F27") +
        `</div><h3 style="color:#aaa;margin-top:28px">فعال‌سازی Worker</h3>` +
        `<div style="display:flex;gap:14px;justify-content:center;flex-wrap:wrap;margin-top:12px">` +
        statsCard("کل فعال‌سازی", s.actTotal, "#5BA6EE") +
        statsCard("فعال", s.actActive, "#43C49E") +
        statsCard("منقضی‌شده", s.actExpired, "#EF9F27") +
        `</div><p style="color:#888;margin-top:28px;font-size:13px">به‌روز: ${new Date().toISOString().replace("T"," ").slice(0,16)} UTC</p></body>`;
      return new Response(html, { headers: { "content-type": "text/html; charset=utf-8" } });
    }

    // Admin: set Windows release info in KV — GET /set-win?key=<WEBHOOK_SECRET>&tag=<tag>&ver=<ver>&url=<url>
    if (url.pathname === "/set-win") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return new Response("KV not bound", { status: 500 });
      const tag = url.searchParams.get("tag") || "";
      const ver = url.searchParams.get("ver") || "";
      const dlUrl = url.searchParams.get("url") || "";
      if (!tag || !dlUrl) return new Response("need tag and url params", { status: 400 });
      const data = { tag, ver, url: dlUrl };
      await env.STATS.put("win_release", JSON.stringify(data));
      return new Response(JSON.stringify({ ok: true, saved: data }, null, 2), { headers: { "content-type": "application/json" } });
    }

    // Debug: test Windows release detection (admin only)
    if (url.pathname === "/debug-win") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      try {
        const r = await fetch("https://api.github.com/repos/IranUnlocked/IranUnlocked/releases?per_page=5", {
          headers: { "User-Agent": "IranUnlocked-Bot", Accept: "application/vnd.github.v3+json" },
        });
        const status = r.status;
        const headers = Object.fromEntries(r.headers.entries());
        const body = r.ok ? await r.json() : await r.text();
        const wins = r.ok ? body.filter(j => (j.tag_name||"").startsWith("windows-")).map(j => ({
          tag: j.tag_name, name: j.name, assets: (j.assets||[]).map(a => a.name),
          setupUrl: (j.assets||[]).find(a => /Setup.*\.exe$/i.test(a.name))?.browser_download_url || null,
        })) : [];
        return new Response(JSON.stringify({ status, rateLimit: headers["x-ratelimit-remaining"], wins, allTags: r.ok ? body.map(j=>j.tag_name) : body }, null, 2), {
          headers: { "content-type": "application/json" },
        });
      } catch (e) {
        return new Response(JSON.stringify({ error: e.message }), { headers: { "content-type": "application/json" } });
      }
    }

    // ---- Worker-based activation API (new system) ----

    // App checks activation: POST /api/check  { device: "ABCDE12345" }
    if (url.pathname === "/api/check" && request.method === "POST") {
      try {
        const { device } = await request.json();
        if (!device || !env.STATS) return jsonResp({ active: false });
        const clean = device.toUpperCase().replace(/[\s-]/g, "");
        // Check if device is revoked
        const revoked = await env.STATS.get("revoked:" + clean);
        if (revoked !== null) return jsonResp({ active: false, revoked: true });
        const rec = await env.STATS.getWithMetadata("act:" + clean);
        if (!rec || !rec.metadata) return jsonResp({ active: false });
        const now = Math.floor(Date.now() / 1000);
        const exp = rec.metadata.exp || 0;
        if (exp <= now) return jsonResp({ active: false, expired: true, expiresAt: exp });
        // ---- Referral reward on first real device activation ----
        const userId = rec.metadata.userId;
        if (userId) {
          try {
            const referrerId = await env.STATS.get("ref:" + userId);
            if (referrerId) {
              const rewardKey = "refreward:" + referrerId + ":" + userId;
              const alreadyRewarded = await env.STATS.get(rewardKey);
              if (!alreadyRewarded) {
                await env.STATS.put(rewardKey, String(Math.floor(Date.now() / 1000)));
                const countStr = await env.STATS.get("refcount:" + referrerId);
                const count = (countStr ? parseInt(countStr, 10) : 0) + 1;
                await env.STATS.put("refcount:" + referrerId, String(count));
                const refDays = parseInt(env.REFERRAL_DAYS || "2", 10);
                let refActKey = null;
                let refCursor = undefined;
                outer: do {
                  const list = await env.STATS.list({ prefix: "act:", cursor: refCursor, limit: 500 });
                  for (const k of list.keys) {
                    if (k.metadata && String(k.metadata.userId) === String(referrerId)) { refActKey = k.name; break outer; }
                  }
                  refCursor = list.list_complete ? null : list.cursor;
                } while (refCursor);
                if (refActKey) {
                  const rr = await env.STATS.getWithMetadata(refActKey);
                  if (rr && rr.metadata) {
                    const rnow = Math.floor(Date.now() / 1000);
                    const base = Math.max(rr.metadata.exp || 0, rnow);
                    await env.STATS.put(refActKey, "", { metadata: { ...rr.metadata, exp: base + refDays * 86400 } });
                  }
                }
                // Notify referrer
                const refLang = await getLang(env, referrerId);
                const refChatId = await env.STATS.get("user:" + referrerId);
                if (refChatId) {
                  try { await tg(env, "sendMessage", { chat_id: refChatId, text: t(refLang, "referralReward", String(refDays)) }); } catch (_) {}
                }
              }
            }
          } catch (e) { console.log("referral reward error", e); }
        }
        return jsonResp({ active: true, expiresAt: exp, telegramUser: userId || 0 });
      } catch (e) { return jsonResp({ active: false, error: "bad_request" }, 400); }
    }

    // Admin: list activations — GET /api/activations?key=<WEBHOOK_SECRET>&cursor=<opt>
    if (url.pathname === "/api/activations") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return jsonResp({ items: [] });
      const cursor = url.searchParams.get("cursor") || undefined;
      const list = await env.STATS.list({ prefix: "act:", cursor, limit: 200 });
      const now = Math.floor(Date.now() / 1000);
      const items = [];
      for (const k of list.keys) {
        const device = k.name.slice(4); // remove "act:"
        const m = k.metadata || {};
        items.push({ device, expiresAt: m.exp || 0, userId: m.userId || 0, createdAt: m.created || 0, active: (m.exp || 0) > now });
      }
      return jsonResp({ items, cursor: list.list_complete ? null : list.cursor });
    }

    // Admin: revoke activation — POST /api/revoke?key=<WEBHOOK_SECRET>  { device: "..." }
    if (url.pathname === "/api/revoke" && request.method === "POST") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return jsonResp({ ok: false });
      const { device } = await request.json();
      const clean = (device || "").toUpperCase().replace(/[\s-]/g, "");
      // Delete both Worker activation (act:) and old ECDSA record (dev:)
      await env.STATS.delete("act:" + clean);
      await env.STATS.delete("dev:" + clean);
      // Mark device as revoked so re-entering old ECDSA code won't work
      await env.STATS.put("revoked:" + clean, "", { metadata: { at: Math.floor(Date.now() / 1000) } });
      return jsonResp({ ok: true });
    }

    // Admin: extend activation — POST /api/extend?key=<WEBHOOK_SECRET>
    //   { device, days } — extend by N days from current expiry or now
    //   { device, expiresAt } — set exact expiry (unix epoch seconds)
    if (url.pathname === "/api/extend" && request.method === "POST") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return jsonResp({ ok: false });
      const body = await request.json();
      const device = body.device;
      const key = "act:" + (device || "").toUpperCase().replace(/[\s-]/g, "");
      const rec = await env.STATS.getWithMetadata(key);
      if (!rec || !rec.metadata) return jsonResp({ ok: false, error: "not_found" });
      let newExp;
      if (body.expiresAt) {
        newExp = body.expiresAt; // direct date set
      } else {
        const now = Math.floor(Date.now() / 1000);
        const base = Math.max(rec.metadata.exp || 0, now);
        newExp = base + (body.days || 30) * 86400;
      }
      await env.STATS.put(key, "", { metadata: { ...rec.metadata, exp: newExp } });
      return jsonResp({ ok: true, expiresAt: newExp });
    }

    // ---- Referral stats (admin) ----
    if (url.pathname === "/referrals" && request.method === "GET") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return jsonResp({ total: 0, referrers: [] });
      const referrers = [];
      let cursor = undefined;
      do {
        const list = await env.STATS.list({ prefix: "refcount:", cursor, limit: 500 });
        for (const k of list.keys) {
          const userId = k.name.replace("refcount:", "");
          const count = parseInt(await env.STATS.get(k.name) || "0", 10);
          if (count > 0) referrers.push({ userId, count });
        }
        cursor = list.list_complete ? null : list.cursor;
      } while (cursor);
      referrers.sort((a, b) => b.count - a.count);
      return jsonResp({ total: referrers.reduce((s, r) => s + r.count, 0), referrers });
    }

    // ---- Feedback endpoints ----

    // POST /feedback — user sends a message (rate-limited, no auth)
    if (url.pathname === "/feedback" && request.method === "POST") {
      if (!env.STATS) return jsonResp({ ok: false, error: "KV not bound" });
      try {
        // Rate limit: max 5 feedback per IP per hour
        const ip = request.headers.get("CF-Connecting-IP") || "unknown";
        const rlKey = "rl:fb:" + ip;
        const rlVal = await env.STATS.get(rlKey);
        const rlCount = rlVal ? parseInt(rlVal, 10) : 0;
        if (rlCount >= 5) return jsonResp({ ok: false, error: "rate_limited" }, 429);
        await env.STATS.put(rlKey, String(rlCount + 1), { expirationTtl: 3600 });

        const body = await request.json();
        const msg = (body.message || "").trim();
        if (!msg) return jsonResp({ ok: false, error: "empty message" });
        const id = Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
        const data = {
          id,
          message: msg.slice(0, 2000),
          app_version: body.app_version || "?",
          device: body.device || "?",
          android: body.android || 0,
          date: new Date().toISOString().split("T")[0],
        };
        await env.STATS.put("fb:" + id, JSON.stringify(data));
        return jsonResp({ ok: true, id });
      } catch (e) {
        return jsonResp({ ok: false, error: e.message });
      }
    }

    // GET /feedback?key=<WEBHOOK_SECRET> — admin lists all feedback
    if (url.pathname === "/feedback" && request.method === "GET") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return jsonResp([]);
      const list = await env.STATS.list({ prefix: "fb:" });
      const msgs = [];
      for (const k of list.keys) {
        const val = await env.STATS.get(k.name);
        if (val) {
          try { msgs.push(JSON.parse(val)); } catch (_) {}
        }
      }
      // newest first
      msgs.sort((a, b) => (b.date || "").localeCompare(a.date || ""));
      return jsonResp(msgs);
    }

    // DELETE /feedback/:id?key=<WEBHOOK_SECRET> — admin deletes one feedback
    if (url.pathname.startsWith("/feedback/") && request.method === "DELETE") {
      if (!checkAdmin(request, url, env)) return new Response("forbidden", { status: 403 });
      if (!env.STATS) return jsonResp({ ok: false });
      const id = url.pathname.split("/feedback/")[1];
      if (id) await env.STATS.delete("fb:" + id);
      return jsonResp({ ok: true });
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

function jsonResp(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json", "access-control-allow-origin": "*" },
  });
}

/** Check admin auth: X-Admin-Secret header or ?key= query param (backward compat). */
function checkAdmin(request, url, env) {
  const secret = env.ADMIN_SECRET || env.WEBHOOK_SECRET;
  const fromHeader = request.headers.get("X-Admin-Secret");
  const fromQuery = url.searchParams.get("key");
  return fromHeader === secret || fromQuery === secret;
}

/** Check webhook setup auth: X-Webhook-Secret header or ?key= query param. */
function checkWebhook(request, url, env) {
  const fromHeader = request.headers.get("X-Webhook-Secret");
  const fromQuery = url.searchParams.get("key");
  return fromHeader === env.WEBHOOK_SECRET || fromQuery === env.WEBHOOK_SECRET;
}

// ---------------------------------------------------------------- telegram

async function tg(env, method, body) {
  const r = await fetch(`https://api.telegram.org/bot${env.BOT_TOKEN}/${method}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  });
  return r.json();
}

// ---------------------------------------------------------------- i18n

function t(lang, key, ...args) {
  const fa = {
    welcomeTitle: "به IranUnlocked خوش آمدید! 🔓",
    welcomeSteps:
      "مراحل استفاده:\n\n" +
      "1️⃣  برنامه را دانلود و نصب کنید\n" +
      "2️⃣  عضو کانال ما شوید\n" +
      "3️⃣  کد فعال‌سازی را دریافت کنید\n\n" +
      "⚠️ توجه: در صورت ترک کانال، حساب شما در فهرست سیاه قرار می‌گیرد و دیگر امکان عضویت مجدد و فعال‌سازی دوباره را نخواهید داشت.\n\n" +
      "از دکمه‌های زیر استفاده کنید 👇",
    downloadBtn: "📥 دانلود برنامه",
    activateBtn: "🔑 دریافت کد فعال‌سازی",
    guideBtn: "📖 راهنمای فعال‌سازی",
    supportBtn: "💬 پشتیبانی",
    aboutBtn: "ℹ️ درباره برنامه",
    referralBtn: "🎁 دعوت دوستان",
    referralText:
      "🎁 دعوت دوستان و دریافت اعتبار\n\n" +
      "لینک دعوت شما:\n<code>{0}</code>\n\n" +
      "این لینک را برای دوستانتان بفرستید.\nبه ازای هر نفر که با لینک شما عضو شده و فعال‌سازی کند، {1} روز به اعتبار فعال‌سازی شما اضافه می‌شود.\n\n" +
      "👥 تعداد دعوت‌های موفق شما: {2}\n" +
      "🎁 روزهای اضافه‌شده: {3}",
    referralReward: "🎁 تبریک! کاربر جدیدی با لینک دعوت شما فعال‌سازی کرد.\n+{0} روز به اعتبار شما اضافه شد.",
    referralWelcome: "شما توسط یک دوست دعوت شده‌اید! 🎉\nبرای شروع، کد فعال‌سازی دریافت کنید.",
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
    alreadyActive: "⚠️ این دستگاه هنوز {0} روز فعال‌سازی دارد.\n\nآیا می‌خواهید نشست قبلی را حذف کنید و کد جدید بگیرید؟",
    replaceBtn: "🔄 حذف و دریافت کد جدید",
    activatePrompt: "کد دستگاه ۱۰ حرفی را که در برنامه نمایش داده شده بفرستید.\n(مثال: ABCDE-12345)",
    deleteBtn: "🗑 حذف نشست فعال‌سازی",
    deletePrompt: "کد دستگاه ۱۰ حرفی را بفرستید تا فعال‌سازی آن حذف شود.\n(مثال: ABCDE-12345)",
    deleteConfirm: "✅ فعال‌سازی دستگاه {0} حذف شد.\nبرای فعال‌سازی مجدد باید دوباره درخواست کد دهید.",
    deleteNotFound: "فعال‌سازی برای این دستگاه یافت نشد.",
    guideText:
      "📖 راهنمای فعال‌سازی:\n\n" +
      "1️⃣  برنامه را دانلود و نصب کنید\n" +
      "2️⃣  عضو کانال @IranUnlocked شوید\n" +
      "3️⃣  در ربات دکمه «دریافت کد فعال‌سازی» را بزنید\n" +
      "4️⃣  کد دستگاه را که برنامه نشان می‌دهد بفرستید\n" +
      "5️⃣  کد فعال‌سازی را کپی کنید و در برنامه وارد کنید\n\n" +
      "💡 نکته: کد فعال‌سازی فقط روی همان دستگاه کار می‌کند.",
    aboutText:
      "ℹ️ درباره IranUnlocked\n\n" +
      "برنامه‌ای رایگان برای دسترسی آزاد به اینترنت.\n\n" +
      "🔹 پشتیبانی از پروتکل‌های V2Ray، OpenVPN و WireGuard\n" +
      "🔹 سرورهای متعدد با آپدیت خودکار\n" +
      "🔹 رایگان و بدون تبلیغات\n\n" +
      "📢 کانال: @IranUnlocked\n" +
      "💬 گروه پشتیبانی: @IranUnlocked_Group",
    supportText: "💬 برای پشتیبانی وارد گروه شوید:\nhttps://t.me/IranUnlocked_Group",
    appTitle: "📥 دانلود IranUnlocked",
    appVersion: "نسخه: {0}",
    error: "خطایی رخ داد، لطفاً دوباره تلاش کنید.",
    backBtn: "🔙 بازگشت",
  };
  const en = {
    welcomeTitle: "Welcome to IranUnlocked! 🔓",
    welcomeSteps:
      "How to get started:\n\n" +
      "1️⃣  Download and install the app\n" +
      "2️⃣  Join our channel\n" +
      "3️⃣  Get your activation code\n\n" +
      "⚠️ Warning: If you leave the channel, your account will be blacklisted and you will not be able to rejoin or reactivate the app.\n\n" +
      "Use the buttons below 👇",
    downloadBtn: "📥 Download App",
    activateBtn: "🔑 Get Activation Code",
    guideBtn: "📖 Activation Guide",
    supportBtn: "💬 Support",
    aboutBtn: "ℹ️ About",
    referralBtn: "🎁 Invite Friends",
    referralText:
      "🎁 Invite Friends & Earn Credit\n\n" +
      "Your referral link:\n<code>{0}</code>\n\n" +
      "Share this link with your friends.\nFor each person who joins and activates using your link, you'll get {1} extra days added to your activation.\n\n" +
      "👥 Successful referrals: {2}\n" +
      "🎁 Days earned: {3}",
    referralReward: "🎁 Congrats! A new user activated using your referral link.\n+{0} days added to your activation.",
    referralWelcome: "You were invited by a friend! 🎉\nGet started by requesting your activation code.",
    badCode: "That device code is not valid. Send the exact 10-character code shown in the app (like ABCDE-12345).",
    join: "You need to join {0} to get an activation code.\nAfter joining, tap \"I joined\".",
    joinBtn: "📢 Join the channel",
    checkBtn: "✅ I joined",
    notYet: "You are not a member of the channel yet.",
    code:
      "✅ Your activation code (tap to copy):\n\n<code>{0}</code>\n\n" +
      "It only works on this device and is valid for {1} days.\n" +
      "Copy it, then tap \"Activate\" on the app's activation screen.\n\n" +
      "⚠️ Note: if you leave the channel, your account will be blacklisted — you will not be able to rejoin the channel or activate the app again.",
    alreadyActive: "⚠️ This device still has {0} days of activation left.\n\nDo you want to delete the current session and get a new code?",
    replaceBtn: "🔄 Delete & get new code",
    activatePrompt: "Send the 10-character device code shown in the app.\n(Example: ABCDE-12345)",
    deleteBtn: "🗑 Delete Activation Session",
    deletePrompt: "Send the 10-character device code to delete its activation.\n(Example: ABCDE-12345)",
    deleteConfirm: "✅ Activation for device {0} has been deleted.\nYou'll need to request a new code to reactivate.",
    deleteNotFound: "No activation found for this device.",
    guideText:
      "📖 Activation Guide:\n\n" +
      "1️⃣  Download and install the app\n" +
      "2️⃣  Join the @IranUnlocked channel\n" +
      "3️⃣  Tap \"Get Activation Code\" in the bot\n" +
      "4️⃣  Send the device code shown in the app\n" +
      "5️⃣  Copy the activation code and enter it in the app\n\n" +
      "💡 Tip: the activation code only works on the same device.",
    aboutText:
      "ℹ️ About IranUnlocked\n\n" +
      "A free app for unrestricted internet access.\n\n" +
      "🔹 Supports V2Ray, OpenVPN & WireGuard\n" +
      "🔹 Multiple servers with automatic updates\n" +
      "🔹 Free with no ads\n\n" +
      "📢 Channel: @IranUnlocked\n" +
      "💬 Support group: @IranUnlocked_Group",
    supportText: "💬 For support, join the group:\nhttps://t.me/IranUnlocked_Group",
    appTitle: "📥 Download IranUnlocked",
    appVersion: "Version: {0}",
    error: "Something went wrong, please try again.",
    backBtn: "🔙 Back",
  };
  const dict = lang && lang.startsWith("en") ? en : fa;
  let s = dict[key] || fa[key];
  args.forEach((a, i) => (s = s.replace(`{${i}}`, a)));
  return s;
}

// ---------------------------------------------------------------- menus

function mainMenu(lang) {
  return {
    inline_keyboard: [
      [{ text: t(lang, "downloadBtn"), callback_data: "app" }],
      [{ text: t(lang, "activateBtn"), callback_data: "activate" }],
      [{ text: t(lang, "deleteBtn"), callback_data: "delete_session" }],
      [{ text: t(lang, "referralBtn"), callback_data: "referral" }],
      [{ text: t(lang, "guideBtn"), callback_data: "guide" }, { text: t(lang, "aboutBtn"), callback_data: "about" }],
      [{ text: t(lang, "supportBtn"), callback_data: "support" }],
      [{ text: "🇮🇷 فارسی", callback_data: "lang:fa" }, { text: "🇬🇧 English", callback_data: "lang:en" }],
    ],
  };
}

function backButton(lang) {
  return { inline_keyboard: [[{ text: t(lang, "backBtn"), callback_data: "home" }]] };
}

// ---------------------------------------------------------------- welcome

function welcomeText(lang) {
  return t(lang, "welcomeTitle") + "\n\n" + t(lang, "welcomeSteps");
}

// ---------------------------------------------------------------- latest version from GitHub

let cachedVersion = null;
let cachedTag = null;
let cachedVersionTime = 0;
const VERSION_KV_KEY = "app_version";
const VERSION_KV_TTL = 3600; // 1 hour TTL in KV

async function getLatestVersion(env) {
  const now = Date.now();
  // 1) in-memory cache (fast path, survives within same isolate)
  if (cachedVersion && now - cachedVersionTime < 600_000) return cachedVersion;

  let fetched = null;

  // 2) try GitHub API — list releases, skip windows-* tags (shared cache)
  try {
    const releases = await fetchReleases(env);
    if (releases) {
      for (const j of releases) {
        if ((j.tag_name || "").startsWith("windows-")) continue;
        if (j.draft || j.prerelease) continue;
        const name = j.name || "";
        const vm = name.match(/v?(\d{4}\.\d{2}\.\d{2}-b\d+)/);
        fetched = vm ? vm[1] : (j.tag_name || null);
        if (fetched) { cachedTag = j.tag_name; break; }
      }
    }
  } catch (_) {}

  // 3) redirect fallback — only if API failed
  if (!fetched) {
    try {
      const r = await fetch("https://github.com/IranUnlocked/IranUnlocked/releases/latest", {
        redirect: "manual",
      });
      const loc = r.headers.get("location") || "";
      const tag = loc.split("/tag/").pop();
      // skip if it's a windows release tag
      if (tag && !tag.startsWith("windows-")) {
        const vm = tag.match(/v?(\d{4}\.\d{2}\.\d{2}-b\d+)/);
        fetched = vm ? vm[1] : tag;
        if (fetched) cachedTag = tag;
      }
    } catch (_) {}
  }

  // 4) got version → update memory + KV
  if (fetched) {
    cachedVersion = fetched;
    cachedVersionTime = now;
    if (env && env.STATS) {
      try {
        await env.STATS.put(VERSION_KV_KEY, JSON.stringify({ ver: fetched, tag: cachedTag }));
      } catch (_) {}
    }
    return cachedVersion;
  }

  // 5) GitHub failed entirely → read from KV
  if (env && env.STATS) {
    try {
      const kv = await env.STATS.get(VERSION_KV_KEY);
      if (kv) {
        try {
          const parsed = JSON.parse(kv);
          cachedVersion = parsed.ver;
          cachedTag = parsed.tag || null;
        } catch (_) {
          cachedVersion = kv; // legacy plain string
        }
        cachedVersionTime = now;
        return cachedVersion;
      }
    } catch (_) {}
  }

  return cachedVersion;
}

// ---------------------------------------------------------------- latest Windows release

let cachedWinTag = null;
let cachedWinTime = 0;

// Shared releases cache — both Android and Windows read from one API call
let cachedReleases = null;
let cachedReleasesTime = 0;

async function fetchReleases(env) {
  const now = Date.now();
  if (cachedReleases && now - cachedReleasesTime < 600_000) return cachedReleases;
  try {
    const r = await fetch("https://api.github.com/repos/IranUnlocked/IranUnlocked/releases?per_page=10", {
      headers: { "User-Agent": "IranUnlocked-Bot", Accept: "application/vnd.github.v3+json" },
    });
    if (r.ok) {
      cachedReleases = await r.json();
      cachedReleasesTime = now;
      return cachedReleases;
    }
  } catch (_) {}
  return null;
}

async function getLatestWindowsRelease(env) {
  if (cachedWinTag && Date.now() - cachedWinTime < 600_000) return cachedWinTag;
  // 1) Try shared releases cache (if API didn't rate-limit)
  const releases = await fetchReleases(env);
  if (releases) {
    for (const j of releases) {
      if (!(j.tag_name || "").startsWith("windows-")) continue;
      if (j.draft || j.prerelease) continue;
      const setup = (j.assets || []).find(a => /IranUnlocked.*Setup.*\.exe$/i.test(a.name));
      if (setup) {
        const vm = (j.name || j.tag_name || "").match(/v?(\d{4}\.\d{2}\.\d{2}-b\d+)/);
        cachedWinTag = { tag: j.tag_name, ver: vm ? vm[1] : j.tag_name.replace("windows-",""), url: setup.browser_download_url };
        cachedWinTime = Date.now();
        // Save to KV for when API is rate-limited
        if (env && env.STATS) {
          try { await env.STATS.put("win_release", JSON.stringify(cachedWinTag)); } catch (_) {}
        }
        return cachedWinTag;
      }
    }
  }
  // 2) Fallback: read from KV (saved by previous successful API call or by CI workflow)
  if (env && env.STATS) {
    try {
      const kv = await env.STATS.get("win_release");
      if (kv) {
        cachedWinTag = JSON.parse(kv);
        cachedWinTime = Date.now();
        return cachedWinTag;
      }
    } catch (_) {}
  }
  return null;
}

// ---------------------------------------------------------------- send app

async function sendApp(env, chatId, lang) {
  const en = lang === "en";

  // fetch version + tag for the latest Android release (skips windows-* tags)
  const ver = await getLatestVersion(env);
  const tag = cachedTag || "latest";
  const base = `https://github.com/IranUnlocked/IranUnlocked/releases/download/${tag}/`;
  let header = t(lang, "appTitle");
  if (ver) header += "\n" + t(lang, "appVersion", "\u200E" + ver);

  await tg(env, "sendMessage", { chat_id: chatId, text: header });

  // Android APKs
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
        fd.append("caption", ver ? `${label}\n📌 نسخه: \u200E${ver}\n🔗 ${url}` : `${label}\n🔗 ${url}`);
        fd.append("document", blob, name);
        const r = await fetch(`https://api.telegram.org/bot${env.BOT_TOKEN}/sendDocument`, { method: "POST", body: fd });
        const j = await r.json();
        okSent = j && j.ok;
      }
    } catch (_) {}
    if (!okSent) {
      const fallbackText = ver
        ? `${label}\n📌 نسخه: \u200E${ver}\n🔗 ${url}`
        : `${label}\n🔗 ${url}`;
      await tg(env, "sendMessage", { chat_id: chatId, text: fallbackText, disable_web_page_preview: true });
    }
  }

  // Windows installer
  const win = await getLatestWindowsRelease(env);
  if (win) {
    const winVer = win.ver || "";
    let winSent = false;
    try {
      const fr = await fetch(win.url);
      if (fr.ok) {
        const blob = await fr.blob();
        const fd = new FormData();
        fd.append("chat_id", String(chatId));
        fd.append("caption", winVer
          ? `🖥 ${en ? "Windows" : "ویندوز"}\n📌 ${en ? "Version" : "نسخه"}: ${winVer}\n🔗 ${win.url}`
          : `🖥 ${en ? "Windows" : "ویندوز"}\n🔗 ${win.url}`);
        fd.append("document", blob, "IranUnlocked-Setup.exe");
        const r = await fetch(`https://api.telegram.org/bot${env.BOT_TOKEN}/sendDocument`, { method: "POST", body: fd });
        const j = await r.json();
        winSent = j && j.ok;
      }
    } catch (_) {}
    if (!winSent) {
      const txt = winVer
        ? `🖥 ${en ? "Windows" : "ویندوز"}\n📌 ${en ? "Version" : "نسخه"}: ${winVer}\n🔗 ${win.url}`
        : `🖥 ${en ? "Windows" : "ویندوز"}\n🔗 ${win.url}`;
      await tg(env, "sendMessage", { chat_id: chatId, text: txt, disable_web_page_preview: true });
    }
  } else {
    const winLabel = en ? "🖥 Windows — Coming soon" : "🖥 ویندوز — بزودی";
    await tg(env, "sendMessage", { chat_id: chatId, text: winLabel });
  }

  // back button after files
  await tg(env, "sendMessage", { chat_id: chatId, text: "⬆️", reply_markup: backButton(lang) });
}

// ---------------------------------------------------------------- language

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

// ---------------------------------------------------------------- update handler

async function handleUpdate(update, env) {
  if (update.message) {
    const m = update.message;
    if (m.chat.type !== "private") return;
    const lang = await getLang(env, m.from && m.from.id);
    const text = (m.text || "").trim();

    // Track user chat_id for broadcast
    if (env.STATS && m.from && m.from.id) {
      try { await env.STATS.put("user:" + m.from.id, String(m.chat.id)); } catch (_) {}
    }

    if (text === "/stats") {
      if (env.OWNER_ID && String(m.from.id) === String(env.OWNER_ID) && env.STATS) {
        const s = await computeStats(env);
        await tg(env, "sendMessage", { chat_id: m.chat.id, text: `👥 کل کاربران: ${s.total}\n✅ فعال: ${s.active}\n⏳ منقضی‌شده: ${s.expired}` });
      }
      return;
    }

    // Broadcast: owner sends /broadcast <message>
    if (text.startsWith("/broadcast ")) {
      if (!env.OWNER_ID || String(m.from.id) !== String(env.OWNER_ID)) return;
      if (!env.STATS) { await tg(env, "sendMessage", { chat_id: m.chat.id, text: "KV not bound." }); return; }
      const msg = text.slice(11).trim();
      if (!msg) return;
      // Collect all user chat_ids
      let cursor = undefined, chatIds = new Set();
      do {
        const list = await env.STATS.list({ prefix: "user:", cursor, limit: 1000 });
        for (const k of list.keys) {
          const cid = await env.STATS.get(k.name);
          if (cid) chatIds.add(cid);
        }
        cursor = list.list_complete ? null : list.cursor;
      } while (cursor);
      let sent = 0, failed = 0;
      for (const cid of chatIds) {
        try {
          const r = await tg(env, "sendMessage", { chat_id: cid, text: msg, parse_mode: "HTML" });
          if (r.ok) sent++; else failed++;
        } catch (_) { failed++; }
      }
      await tg(env, "sendMessage", { chat_id: m.chat.id, text: `📢 ارسال شد: ${sent} ✅\nخطا: ${failed} ❌` });
      return;
    }

    let candidate = text;
    if (text.startsWith("/start")) {
      candidate = text.slice(6).trim();

      // Handle referral link: /start ref_<referrerId>
      if (candidate.startsWith("ref_")) {
        const referrerId = candidate.slice(4);
        if (referrerId && env.STATS && String(m.from.id) !== referrerId) {
          // Store referrer only if this user hasn't been referred before
          const existing = await env.STATS.get("ref:" + m.from.id);
          if (!existing) {
            await env.STATS.put("ref:" + m.from.id, referrerId);
          }
        }
        // Show welcome with referral note
        await tg(env, "sendMessage", {
          chat_id: m.chat.id,
          text: t(lang, "referralWelcome") + "\n\n" + welcomeText(lang),
          reply_markup: mainMenu(lang),
        });
        return;
      }

      if (!candidate) {
        // Show redesigned welcome
        await tg(env, "sendMessage", {
          chat_id: m.chat.id,
          text: welcomeText(lang),
          reply_markup: mainMenu(lang),
        });
        return;
      }
    }

    if (text === "/app") {
      await sendApp(env, m.chat.id, lang);
      return;
    }

    // Check if user is in "delete session" mode
    if (env.STATS) {
      const mode = await env.STATS.get("mode:" + m.from.id);
      if (mode === "delete") {
        await env.STATS.delete("mode:" + m.from.id);
        const device = parseDevice(candidate);
        if (!device) {
          await tg(env, "sendMessage", { chat_id: m.chat.id, text: t(lang, "badCode") });
          return;
        }
        await deleteSession(env, m.chat.id, m.from, device, lang);
        return;
      }
    }

    // Try to parse as device code
    const device = parseDevice(candidate);
    if (!device) {
      await tg(env, "sendMessage", { chat_id: m.chat.id, text: t(lang, "badCode") });
      return;
    }
    await issue(env, m.chat.id, m.from, device, lang);
    return;
  }

  if (update.callback_query) {
    const q = update.callback_query;
    let lang = await getLang(env, q.from && q.from.id);
    const data = q.data || "";

    // Language switch
    if (data.startsWith("lang:")) {
      lang = data.slice(5) === "en" ? "en" : "fa";
      await setLang(env, q.from.id, lang);
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await tg(env, "editMessageText", {
        chat_id: q.message.chat.id,
        message_id: q.message.message_id,
        text: welcomeText(lang),
        reply_markup: mainMenu(lang),
      });
      return;
    }

    // Home / back
    if (data === "home") {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await tg(env, "editMessageText", {
        chat_id: q.message.chat.id,
        message_id: q.message.message_id,
        text: welcomeText(lang),
        reply_markup: mainMenu(lang),
      });
      return;
    }

    // Download
    if (data === "app") {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await sendApp(env, q.message.chat.id, lang);
      return;
    }

    // Activate — prompt for device code
    if (data === "activate") {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await tg(env, "sendMessage", {
        chat_id: q.message.chat.id,
        text: t(lang, "activatePrompt"),
        reply_markup: backButton(lang),
      });
      return;
    }

    // Guide
    if (data === "guide") {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await tg(env, "sendMessage", {
        chat_id: q.message.chat.id,
        text: t(lang, "guideText"),
        reply_markup: backButton(lang),
      });
      return;
    }

    // About
    if (data === "about") {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await tg(env, "sendMessage", {
        chat_id: q.message.chat.id,
        text: t(lang, "aboutText"),
        reply_markup: backButton(lang),
      });
      return;
    }

    // Support
    if (data === "support") {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await tg(env, "sendMessage", {
        chat_id: q.message.chat.id,
        text: t(lang, "supportText"),
        reply_markup: backButton(lang),
      });
      return;
    }

    // Referral link
    if (data === "referral") {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      const botInfo = await tg(env, "getMe", {});
      const botUsername = (botInfo.result && botInfo.result.username) || "IranUnlockedBot";
      const refLink = `https://t.me/${botUsername}?start=ref_${q.from.id}`;
      const refDays = parseInt(env.REFERRAL_DAYS || "2", 10);
      // Get referral count
      let refCount = 0;
      if (env.STATS) {
        const countStr = await env.STATS.get("refcount:" + q.from.id);
        refCount = countStr ? parseInt(countStr, 10) : 0;
      }
      const earnedDays = refCount * refDays;
      await tg(env, "sendMessage", {
        chat_id: q.message.chat.id,
        text: t(lang, "referralText", refLink, String(refDays), String(refCount), String(earnedDays)),
        parse_mode: "HTML",
        reply_markup: backButton(lang),
      });
      return;
    }

    // Delete session — prompt for device code
    if (data === "delete_session") {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      if (env.STATS) await env.STATS.put("mode:" + q.from.id, "delete", { expirationTtl: 300 }); // 5-min TTL
      await tg(env, "sendMessage", {
        chat_id: q.message.chat.id,
        text: t(lang, "deletePrompt"),
        reply_markup: backButton(lang),
      });
      return;
    }

    // Replace activation — user confirmed they want a new code
    if (data.startsWith("replace:")) {
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      const deviceCode = data.slice(8);
      // Delete old records
      if (env.STATS) {
        try { await env.STATS.delete("act:" + deviceCode); } catch (_) {}
        try { await env.STATS.delete("dev:" + deviceCode); } catch (_) {}
      }
      // Re-construct device from deviceCode and issue new code
      const device = deviceCode.substring(0, 5) + "-" + deviceCode.substring(5);
      await issue(env, q.message.chat.id, q.from, device, lang);
      return;
    }

    // Check membership
    if (data.startsWith("chk:")) {
      const device = parseDevice(data.slice(4));
      const member = device && (await isMember(env, q.from.id));
      if (!member) {
        await tg(env, "answerCallbackQuery", { callback_query_id: q.id, text: t(lang, "notYet"), show_alert: true });
        return;
      }
      await tg(env, "answerCallbackQuery", { callback_query_id: q.id });
      await issue(env, q.message.chat.id, q.from, device, lang);
    }
  }
}

// ---------------------------------------------------------------- membership check

async function isMember(env, userId) {
  const r = await tg(env, "getChatMember", { chat_id: env.CHANNEL, user_id: userId });
  if (!r.ok) {
    console.log("getChatMember failed", JSON.stringify(r));
    return false;
  }
  const st = r.result.status;
  return st === "creator" || st === "administrator" || st === "member" || (st === "restricted" && r.result.is_member);
}

// ---------------------------------------------------------------- issue code

async function issue(env, chatId, fromUser, device, lang) {
  const userId = fromUser.id;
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

  // Check if this device already has an active (non-expired) activation
  if (env.STATS) {
    const deviceCode = encodeDevice(device);
    const existing = await env.STATS.getWithMetadata("act:" + deviceCode);
    if (existing && existing.metadata) {
      const now = Math.floor(Date.now() / 1000);
      const exp = existing.metadata.exp || 0;
      if (exp > now) {
        // Still active — ask user if they want to replace it
        const remainDays = Math.ceil((exp - now) / 86400);
        await tg(env, "sendMessage", {
          chat_id: chatId,
          text: t(lang, "alreadyActive", String(remainDays)),
          parse_mode: "HTML",
          reply_markup: {
            inline_keyboard: [
              [{ text: t(lang, "replaceBtn"), callback_data: "replace:" + deviceCode }],
              [{ text: t(lang, "backBtn"), callback_data: "home" }],
            ],
          },
        });
        return;
      }
      // Expired — auto-delete old records
      try { await env.STATS.delete("act:" + deviceCode); } catch (_) {}
      try { await env.STATS.delete("dev:" + deviceCode); } catch (_) {}
    }
  }

  const days = parseInt(env.VALID_DAYS || "30", 10);
  const code = await makeCode(env, device, userId, days);
  await recordActivation(env, device, userId, days);
  // --- New Worker-based activation: also store in KV so app can check via /api/check ---
  await registerWorkerActivation(env, device, fromUser, days);
  await tg(env, "sendMessage", { chat_id: chatId, text: t(lang, "code", code, String(days)), parse_mode: "HTML" });

  // Referral reward is now given in /api/check (on first real device activation), not here
}

// ---------------------------------------------------------------- stats (anonymous)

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

/** Worker-based activation: store act:<deviceCode> in KV (new system). */
async function registerWorkerActivation(env, device, fromUser, days) {
  if (!env.STATS) return;
  const deviceCode = encodeDevice(device);
  const now = Math.floor(Date.now() / 1000);
  const key = "act:" + deviceCode;
  // Clear any revocation flag when a new activation is issued
  try { await env.STATS.delete("revoked:" + deviceCode); } catch (_) {}
  const userId = fromUser.id;
  try {
    const prev = await env.STATS.getWithMetadata(key);
    const created = (prev && prev.metadata && prev.metadata.created) ? prev.metadata.created : now;
    await env.STATS.put(key, "", { metadata: { exp: now + days * 86400, userId, created, last: now } });
  } catch (e) { console.log("worker activation put failed", e); }
}

/** Delete a user's activation session (both ECDSA and Worker records). */
async function deleteSession(env, chatId, fromUser, device, lang) {
  if (!env.STATS) {
    await tg(env, "sendMessage", { chat_id: chatId, text: t(lang, "deleteNotFound"), reply_markup: backButton(lang) });
    return;
  }
  const deviceCode = encodeDevice(device);
  let found = false;
  // Check act: key belongs to this user
  const rec = await env.STATS.getWithMetadata("act:" + deviceCode);
  if (rec && rec.metadata && rec.metadata.userId === fromUser.id) {
    await env.STATS.delete("act:" + deviceCode);
    found = true;
  }
  // Also delete dev: (ECDSA record)
  const dev = await env.STATS.get("dev:" + deviceCode);
  if (dev !== null) {
    await env.STATS.delete("dev:" + deviceCode);
    found = true;
  }
  if (found) {
    const code = deviceCode.substring(0, 5) + "-" + deviceCode.substring(5);
    await tg(env, "sendMessage", { chat_id: chatId, text: t(lang, "deleteConfirm", code), reply_markup: backButton(lang) });
  } else {
    await tg(env, "sendMessage", { chat_id: chatId, text: t(lang, "deleteNotFound"), reply_markup: backButton(lang) });
  }
}

async function computeStats(env) {
  const now = Math.floor(Date.now() / 1000);
  let cursor = undefined, total = 0, expired = 0, active = 0;
  // Count old ECDSA activations (dev:)
  do {
    const list = await env.STATS.list({ prefix: "dev:", cursor, limit: 1000 });
    for (const k of list.keys) {
      total++;
      const exp = k.metadata && k.metadata.exp;
      if (exp && exp < now) expired++; else active++;
    }
    cursor = list.list_complete ? null : list.cursor;
  } while (cursor);
  // Count new Worker activations (act:)
  let actTotal = 0, actActive = 0, actExpired = 0;
  cursor = undefined;
  do {
    const list = await env.STATS.list({ prefix: "act:", cursor, limit: 1000 });
    for (const k of list.keys) {
      actTotal++;
      const exp = k.metadata && k.metadata.exp;
      if (exp && exp < now) actExpired++; else actActive++;
    }
    cursor = list.list_complete ? null : list.cursor;
  } while (cursor);
  return { total, expired, active, actTotal, actActive, actExpired };
}

function statsCard(label, value, color) {
  return `<div style="background:#17171c;border-radius:16px;padding:22px 26px;min-width:110px">` +
    `<div style="font-size:34px;font-weight:600;color:${color}">${value}</div>` +
    `<div style="color:#aaa;font-size:13px;margin-top:6px">${label}</div></div>`;
}

// ---------------------------------------------------------------- codes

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
