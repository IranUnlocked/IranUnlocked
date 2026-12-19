package com.iranunlocked.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.core.OvpnConfig
import com.iranunlocked.vpn.data.Profile
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.ui.MainActivity
import java.io.File
import java.io.FileDescriptor
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.concurrent.Executors

/**
 * Runs the OpenVPN 2.6 binary from ics-openvpn (libovpnexec.so) and drives it through its
 * management socket: OpenVPN asks for the tun device (OPENTUN), routes, DNS, socket protection
 * (PROTECTFD) and credentials; this service answers using the VpnService API.
 */
class OpenVpnService : VpnService() {

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var process: Process? = null
    @Volatile private var server: LocalServerSocket? = null
    @Volatile private var mgmt: LocalSocket? = null
    @Volatile private var out: OutputStream? = null
    @Volatile private var stopping = false
    @Volatile private var profile: Profile? = null
    @Volatile private var blockingTun: ParcelFileDescriptor? = null
    @Volatile private var reconnectAttempts = 0
    /** Incremented on each startVpn(); event handlers ignore stale generations. */
    @Volatile private var generation = 0
    @Volatile private var authUser = ""
    @Volatile private var authPass = ""
    private val log = ArrayDeque<String>()
    private val fds = ArrayDeque<FileDescriptor>()

    // tun settings collected from NEED-OK messages until OPENTUN
    private var ipv4: String? = null
    private var prefix4 = 32
    private var ipv6: String? = null
    private var mtu = 1500
    private val routes4 = ArrayList<Pair<String, Int>>()
    private val routes6 = ArrayList<Pair<String, Int>>()
    private val dns = ArrayList<String>()
    private val domains = ArrayList<String>()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.iranunlocked.vpn.ui.LocaleHelper.wrap(newBase))
    }

    override fun onCreate() { super.onCreate(); running = true }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopVpn(null); return START_NOT_STICKY }
        startVpn()
        return START_NOT_STICKY
    }

    private fun startVpn() {
        val store = Store.get(this)
        val p = store.profiles().firstOrNull { it.id == store.selectedIdFor("openvpn") }
        goForeground(p?.name ?: "", connected = false)
        if (p == null) { fail(getString(R.string.no_server_selected)); return }
        profile = p
        stopping = false
        reconnectAttempts = 0
        val gen = ++generation  // new generation — stale events from old connection will be ignored
        VpnState.set(VpnState.Status.CONNECTING, p.name)
        worker.execute {
            if (gen != generation) return@execute  // a newer startVpn() was called; skip
            try {
                killProcess()
                if (gen != generation) return@execute
                run(p, gen)
            } catch (e: Throwable) {
                Log.e(TAG, "openvpn failed", e)
                if (gen == generation && !stopping) fail(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun run(p: Profile, gen: Int) {
        val text = OvpnConfig.read(this, p.id) ?: throw IllegalStateException("config missing")
        // credentials: the inline <auth-user-pass> block wins (it refreshes with each config
        // update); fall back to what the user entered only when the config has no inline auth
        val inline = OvpnConfig.inlineAuth(text)
        if (inline != null) { authUser = inline.first; authPass = inline.second }
        else { authUser = p.authUser; authPass = p.authPass }
        if (OvpnConfig.isTap(text)) throw IllegalStateException(getString(R.string.ovpn_tap_unsupported))
        val bin = File(applicationInfo.nativeLibraryDir, "libovpnexec.so")
        if (!bin.exists()) throw IllegalStateException("OpenVPN engine missing")

        // management socket (filesystem namespace) that openvpn connects to
        val sock = File(cacheDir, "ovpn-mgmt")
        sock.delete()
        val local = LocalSocket()
        local.bind(LocalSocketAddress(sock.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
        val srv = LocalServerSocket(local.fileDescriptor)
        server = srv

        val pb = ProcessBuilder(bin.absolutePath, "--config", "stdin")
        pb.environment()["LD_LIBRARY_PATH"] = applicationInfo.nativeLibraryDir
        pb.environment()["TMPDIR"] = cacheDir.absolutePath
        pb.redirectErrorStream(true)
        val proc = pb.start()
        process = proc
        proc.outputStream.use { it.write(OvpnConfig.prepare(text, sock.absolutePath).toByteArray()) }

        // collect output for error messages
        Thread {
            try {
                proc.inputStream.bufferedReader().forEachLine { line ->
                    Log.d(TAG, line)
                    synchronized(log) { log.addLast(line); while (log.size > 40) log.removeFirst() }
                }
            } catch (_: Exception) { }
        }.start()
        // if openvpn dies before/while we talk to it, unblock accept() and report
        Thread {
            proc.waitFor()
            if (mgmt == null) try { LocalSocket().connect(LocalSocketAddress(sock.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM)) } catch (_: Exception) { }
            if (gen == generation && !stopping) onProcessDied()
        }.start()

        val conn = srv.accept()
        if (!proc.isAlive || gen != generation) return
        mgmt = conn
        out = conn.outputStream
        send("version 3")
        readLoop(conn, gen)
    }

    private fun readLoop(conn: LocalSocket, gen: Int) {
        val input = conn.inputStream
        val buf = ByteArray(4096)
        var pending = ""
        while (gen == generation) {
            val n = try { input.read(buf) } catch (e: Exception) { -1 }
            if (n <= 0) break
            try { conn.ancillaryFileDescriptors?.let { synchronized(fds) { it.forEach { fd -> fds.addLast(fd) } } } } catch (_: Exception) { }
            pending += String(buf, 0, n, Charsets.UTF_8)
            while (true) {
                val i = pending.indexOf('\n')
                if (i < 0) break
                val line = pending.substring(0, i).trimEnd('\r')
                pending = pending.substring(i + 1)
                try { handle(line, gen) } catch (e: Exception) { Log.w(TAG, "mgmt line failed: $line", e) }
            }
        }
    }

    private fun handle(line: String, gen: Int) {
        if (gen != generation) return  // stale event from old connection
        if (line.startsWith("PROTECTFD: ")) { protectNext(); return }
        if (!line.startsWith(">")) return
        val colon = line.indexOf(':')
        if (colon < 0) return
        val type = line.substring(1, colon)
        val arg = line.substring(colon + 1)
        when (type) {
            "HOLD" -> { send("bytecount 2"); send("state on"); send("hold release") }
            // Traffic is flowing — the tunnel is up. Safety net for when the CONNECTED state
            // notification is missed (e.g. switching servers while connected, persist-tun).
            "BYTECOUNT" -> if (gen == generation && VpnState.status == VpnState.Status.CONNECTING && !stopping) {
                reconnectAttempts = 0
                disableBlocking()
                VpnState.set(VpnState.Status.CONNECTED, profile?.name ?: "")
                main.post { goForeground(profile?.name ?: "", connected = true) }
            }
            "STATE" -> if (gen == generation) onState(arg)
            "NEED-OK" -> onNeedOk(arg)
            "PASSWORD" -> onPassword(arg)
            "FATAL" -> { synchronized(log) { log.addLast(arg) }; if (gen == generation && !stopping) fail(arg) }
        }
    }

    private fun onState(arg: String) {
        val parts = arg.split(',')
        when (parts.getOrNull(1)) {
            "CONNECTED" -> {
                reconnectAttempts = 0
                disableBlocking()
                VpnState.set(VpnState.Status.CONNECTED, profile?.name ?: "")
                main.post { goForeground(profile?.name ?: "", connected = true) }
            }
            "RECONNECTING", "WAIT", "AUTH", "GET_CONFIG", "ASSIGN_IP", "ADD_ROUTES", "CONNECTING", "RESOLVE", "TCP_CONNECT" ->
                if (VpnState.status != VpnState.Status.CONNECTING) VpnState.set(VpnState.Status.CONNECTING, profile?.name ?: "")
        }
    }

    private fun onPassword(arg: String) {
        if (arg.startsWith("Verification Failed")) { removeAndTryNext(getString(R.string.ovpn_auth_failed)); return }
        if (arg.startsWith("Auth-Token")) return
        val p1 = arg.indexOf('\'')
        val p2 = arg.indexOf('\'', p1 + 1)
        if (p1 < 0 || p2 < 0) return
        val needed = arg.substring(p1 + 1, p2)
        if (needed == "Auth" && authUser.isNotEmpty()) {
            send("username 'Auth' ${OvpnConfig.escape(authUser)}")
            send("password 'Auth' ${OvpnConfig.escape(authPass)}")
        } else {
            fail(getString(R.string.ovpn_auth_needed))
        }
    }

    private fun onNeedOk(arg: String) {
        val p1 = arg.indexOf('\'')
        val p2 = arg.indexOf('\'', p1 + 1)
        val needed = arg.substring(p1 + 1, p2)
        val extra = arg.substringAfter("MSG:", "").trim()
        var status = "ok"
        when (needed) {
            "PROTECTFD" -> protectNext()
            "DNSSERVER", "DNS6SERVER" -> if (extra.isNotEmpty()) dns.add(extra)
            "DNSDOMAIN" -> if (extra.isNotEmpty()) domains.add(extra)
            "ROUTE" -> {
                val r = extra.split(' ')
                if (r.size >= 2) addRoute4(r[0], r[1], r.getOrNull(2))
            }
            "ROUTE6" -> {
                val r = extra.split(' ')
                val net = r[0].substringBefore('/')
                val len = r[0].substringAfter('/', "128").toIntOrNull() ?: 128
                routes6.add(net to len)
            }
            "IFCONFIG" -> {
                val r = extra.split(' ')
                ipv4 = r[0]
                mtu = r.getOrNull(2)?.toIntOrNull() ?: mtu
                prefix4 = when (r.getOrNull(3)) {
                    "net30" -> 30
                    "p2p" -> 32
                    else -> maskToPrefix(r.getOrNull(1) ?: "255.255.255.255")
                }
            }
            "IFCONFIG6" -> {
                val r = extra.split(' ')
                ipv6 = r[0]
                mtu = r.getOrNull(1)?.toIntOrNull() ?: mtu
            }
            "PERSIST_TUN_ACTION" -> status = "OPEN_BEFORE_CLOSE"
            "OPENTUN" -> { openTun(); return }
            else -> Log.w(TAG, "unknown needok $needed")
        }
        send("needok '$needed' $status")
    }

    /** Routes that go via the real network (net_gateway) are skipped: our socket is already protected. */
    private fun addRoute4(net: String, mask: String, gateway: String?) {
        val ip = ipv4
        if (gateway != null && ip != null && !sameSubnet(gateway, ip, prefix4) && gateway != ip) return
        routes4.add(net to maskToPrefix(mask))
    }

    private fun openTun() {
        val p = profile ?: return
        try {
            val b = Builder()
            b.setSession(p.name)
            b.setMtu(mtu)
            ipv4?.let { b.addAddress(it, prefix4) }
            ipv6?.let { b.addAddress(it.substringBefore('/'), it.substringAfter('/', "64").toIntOrNull() ?: 64) }
            for ((net, len) in routes4) try { b.addRoute(network(net, len), len) } catch (e: Exception) { Log.w(TAG, "route $net/$len", e) }
            for ((net, len) in routes6) try { b.addRoute(net, len) } catch (e: Exception) { Log.w(TAG, "route6 $net/$len", e) }
            val defaultRoute = routes4.any { it.second <= 1 }
            if (dns.isEmpty() && defaultRoute) dns.add("1.1.1.1")
            dns.forEach { try { b.addDnsServer(it) } catch (_: Exception) { } }
            domains.forEach { try { b.addSearchDomain(it) } catch (_: Exception) { } }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) b.setMetered(false)
            Tunnel.applyPerApp(b, this)
            b.setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            val pfd = b.establish() ?: throw IllegalStateException(getString(R.string.vpn_permission_missing))
            disableBlocking() // the real tunnel replaces any kill-switch blocking interface
            // hand the tun fd to openvpn together with the reply
            val conn = mgmt ?: return
            conn.setFileDescriptorsForSend(arrayOf(pfd.fileDescriptor))
            send("needok 'OPENTUN' ok")
            conn.setFileDescriptorsForSend(null)
            pfd.close()
            // The tun is up and routing — OpenVPN requests OPENTUN as its last step. Mark connected
            // here as a safety net, so the UI never stays on "connecting" if the CONNECTED state
            // notification is missed (e.g. on some UDP servers / auto-connect).
            reconnectAttempts = 0
            VpnState.set(VpnState.Status.CONNECTED, p.name)
            main.post { goForeground(p.name, connected = true) }
        } catch (e: Exception) {
            Log.e(TAG, "opentun failed", e)
            send("needok 'OPENTUN' cancel")
            fail(e.message ?: "tun error")
        } finally {
            routes4.clear(); routes6.clear(); dns.clear(); domains.clear()
        }
    }

    private fun protectNext() {
        val fd = synchronized(fds) { fds.pollFirst() } ?: return
        try {
            ParcelFileDescriptor.dup(fd).use { protect(it.fd) }
            android.system.Os.close(fd)
        } catch (e: Exception) {
            Log.w(TAG, "protect failed", e)
        }
    }

    @Synchronized
    private fun send(cmd: String) {
        try { out?.write((cmd + "\n").toByteArray()); out?.flush() } catch (e: Exception) { Log.w(TAG, "send failed", e) }
    }

    // ------------------------------------------------------------ helpers

    /** The most useful line of OpenVPN's output (the real reason, not the generic "Exiting..." line). */
    private fun lastError(): String {
        val lines = synchronized(log) { log.toList() }
            .map { it.replace(Regex("^\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\s*"), "").trim() }
            .filter { it.isNotEmpty() && !it.contains("Exiting due to fatal error") && !it.startsWith("Use --help") }
        val keys = listOf("Options error", "REMOVED OPTION", "ERROR", "error", "Cannot", "failed", "FATAL")
        val hint = lines.lastOrNull { l -> keys.any { l.contains(it) } } ?: lines.lastOrNull()
        return hint?.take(220) ?: getString(R.string.ovpn_failed)
    }

    private fun maskToPrefix(mask: String): Int {
        val v = com.iranunlocked.vpn.core.GeoIp.parseIpv4(mask) ?: return 32
        return Integer.bitCount(v)
    }

    private fun network(ip: String, len: Int): String {
        val v = com.iranunlocked.vpn.core.GeoIp.parseIpv4(ip) ?: return ip
        val m = if (len == 0) 0 else (-1 shl (32 - len))
        val n = v and m
        return "${(n ushr 24) and 255}.${(n ushr 16) and 255}.${(n ushr 8) and 255}.${n and 255}"
    }

    private fun sameSubnet(a: String, b: String, len: Int): Boolean {
        val x = com.iranunlocked.vpn.core.GeoIp.parseIpv4(a) ?: return true
        val y = com.iranunlocked.vpn.core.GeoIp.parseIpv4(b) ?: return true
        val m = if (len == 0) 0 else (-1 shl (32 - len))
        return (x and m) == (y and m)
    }

    /**
     * The openvpn process exited unexpectedly. Depending on settings:
     *  - neither option on → report and stop (traffic flows again);
     *  - kill switch on     → bring up a blocking interface so no traffic leaks;
     *  - auto-reconnect on  → relaunch openvpn after a short delay (capped, skips auth failures).
     */
    private fun onProcessDied() {
        if (stopping) return
        val store = Store.get(this)
        val err = lastError()
        val authFail = err.contains("auth", true) && err.contains("fail", true)
        if (authFail) { removeAndTryNext(err); return }
        if (!store.autoReconnect && !store.killSwitch) { fail(err); return }
        if (store.killSwitch) enableBlocking()
        VpnState.set(VpnState.Status.CONNECTING, profile?.name ?: "")
        main.post { goForeground(profile?.name ?: "", connected = false) }
        if (store.autoReconnect) {
            if (++reconnectAttempts > 20) { fail(err); return }
            val p = profile ?: return
            val gen = generation  // use current generation for reconnect
            worker.execute {
                try { Thread.sleep(3000) } catch (_: Exception) { }
                if (gen != generation || stopping) return@execute
                try { killProcess(); run(p, gen) } catch (e: Throwable) { if (gen == generation && !stopping) onProcessDied() }
            }
        }
        // kill-switch only: stay blocked until the user disconnects
    }

    private fun enableBlocking() {
        if (blockingTun != null) return
        try {
            val b = Builder()
                .setSession(profile?.name ?: getString(R.string.app_name))
                .setMtu(1500)
                .addAddress("10.10.14.1", 30)
                .addRoute("0.0.0.0", 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) b.setMetered(false)
            Tunnel.applyPerApp(b, this)
            blockingTun = b.establish()
        } catch (e: Exception) { Log.w(TAG, "blocking tun failed", e) }
    }

    private fun disableBlocking() {
        try { blockingTun?.close() } catch (_: Exception) { }
        blockingTun = null
    }

    /**
     * Auth failure: silently remove the dead server and stop with a user-friendly message.
     * No error shown — just tells the user to pick another server.
     */
    private fun removeAndTryNext(err: String) {
        if (stopping) return
        val store = Store.get(this)
        val dead = profile ?: run { fail(err); return }
        // silently remove the dead profile and its config file
        OvpnConfig.delete(this, dead.id)
        store.saveProfiles(store.profiles().filter { it.id != dead.id })
        store.selectedId = null
        Log.i(TAG, "auto-removed auth-failed server: ${dead.name}")
        // report to admin silently (fire-and-forget)
        reportAuthFail(dead.name, dead.id)
        // stop with a friendly message — no error
        stopVpn(getString(R.string.ovpn_server_not_working))
    }

    /** Silently sends auth-fail report to worker so admin knows which servers are broken. */
    private fun reportAuthFail(name: String, id: String) {
        Thread {
            try {
                val workerUrl = fetchWorkerUrl() ?: return@Thread
                val body = org.json.JSONObject()
                body.put("message", "🔴 Auth-fail auto-removed: $name (id: $id)")
                body.put("app_version", com.iranunlocked.vpn.BuildConfig.VERSION_NAME)
                body.put("android", android.os.Build.VERSION.SDK_INT)
                body.put("device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                val conn = java.net.URL("$workerUrl/feedback").openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 10000; conn.readTimeout = 10000
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                conn.responseCode // trigger send
                conn.disconnect()
            } catch (e: Exception) {
                Log.w(TAG, "auth-fail report failed: ${e.message}")
            }
        }.start()
    }

    private fun fetchWorkerUrl(): String? {
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        val cached = prefs.getString("worker_url", null)
        if (!cached.isNullOrBlank()) return cached.trimEnd('/')
        val urls = listOf(
            com.iranunlocked.vpn.App.WORKER_URL_FILE,
            com.iranunlocked.vpn.App.WORKER_URL_FILE.replace("raw.githubusercontent.com", "cdn.jsdelivr.net/gh/").replace("/refs/heads/main/", "@main/")
        )
        for (url in urls) {
            try {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 10000; conn.readTimeout = 10000
                if (conn.responseCode == 200) {
                    val txt = conn.inputStream.bufferedReader().readText().trim()
                    conn.disconnect()
                    if (txt.startsWith("http")) {
                        prefs.edit().putString("worker_url", txt).apply()
                        return txt.trimEnd('/')
                    }
                }
                conn.disconnect()
            } catch (_: Exception) { }
        }
        return null
    }

    private fun fail(msg: String) {
        if (stopping) return
        stopVpn(msg)
    }

    private fun stopVpn(error: String?) {
        stopping = true
        disableBlocking()
        VpnState.set(VpnState.Status.STOPPED, profile?.name ?: "", error)
        main.post { stopForegroundCompat() }
        Thread {
            killProcess()
            main.post { stopSelf() }
        }.start()
    }

    private fun killProcess() {
        send("signal SIGINT")
        val proc = process
        if (proc != null) {
            for (i in 0 until 20) { if (!proc.isAlive) break; Thread.sleep(100) }
            if (proc.isAlive) proc.destroy()
        }
        try { mgmt?.close() } catch (_: Exception) { }
        try { server?.close() } catch (_: Exception) { }
        process = null; mgmt = null; server = null; out = null
        synchronized(fds) { fds.clear() }
    }

    override fun onRevoke() = stopVpn(null)

    override fun onDestroy() {
        stopping = true
        disableBlocking()
        Thread { killProcess() }.start()
        worker.shutdownNow()
        running = false
        if (VpnState.status != VpnState.Status.STOPPED) VpnState.set(VpnState.Status.STOPPED)
        super.onDestroy()
    }

    // ------------------------------------------------------------ notification

    private fun goForeground(name: String, connected: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2, Intent(this, OpenVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val n = b.setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(getString(if (connected) R.string.connected else R.string.connecting) + " · OpenVPN")
            .setContentText(name)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.disconnect), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }

    companion object {
        private const val TAG = "OpenVpnService"
        private const val CHANNEL = "vpn"
        private const val NOTIF_ID = 1
        const val ACTION_START = "com.iranunlocked.vpn.OVPN_START"
        const val ACTION_STOP = "com.iranunlocked.vpn.OVPN_STOP"
        @Volatile var running = false
    }
}
