package fr.niferx.sanspub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * VPN qui ne route que le DNS. Les pubs connues reçoivent une adresse nulle.
 * Le reste est relayé vers le résolveur choisi, par un socket exclu du VPN.
 * Le trafic web ne traverse pas l'application, et aucun nom de site n'est enregistré.
 */
class AdBlockVpnService : VpnService() {
    private val handler = Handler(Looper.getMainLooper())
    private val gate = DnsGate()
    private val pending = ConcurrentHashMap<Int, Pending>()
    private val nextId = AtomicInteger(1)
    private val writeLock = Any()
    private val upstreamLock = Any()

    @Volatile private var running = false
    @Volatile private var strictPrivateDns = false
    @Volatile private var upstream: DatagramSocket? = null
    private var foreground = false
    private var startFailed = false
    private var tun: ParcelFileDescriptor? = null
    private var tunIn: FileInputStream? = null
    private var tunOut: FileOutputStream? = null
    private var appliedKey = ""
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNotif = 0L
    private var lastUpstreamTry = 0L

    private val debounceReload = Runnable {
        if (running) reload()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                setEnabled(false)
                shutdown()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                if (!enabled() && !running) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startInForeground()
                if (running) reload() else ensureStarted()
                return if (startFailed) START_NOT_STICKY else START_STICKY
            }
            else -> {
                if (intent == null && !enabled()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                setEnabled(true)
                startInForeground()
                ensureStarted()
                return if (startFailed) START_NOT_STICKY else START_STICKY
            }
        }
    }

    override fun onRevoke() {
        EngineState.lastError = getString(R.string.error_revoked)
        setEnabled(false)
        shutdown()
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    @Synchronized
    private fun ensureStarted() {
        if (running) {
            reload()
            return
        }
        startFailed = false
        running = true
        EngineState.running = true
        EngineState.lastError = null
        loadListAsync()
        if (!openTun(keepExisting = false)) {
            startFailed = true
            shutdown()
            stopSelf()
            return
        }
        openUpstream()
        registerCallback()
        updateNotif()
        requestTile()
    }

    @Synchronized
    private fun reload() {
        if (!running) return
        refreshPrivateDns()
        val routes = currentRoutes()
        val key = routeKey(routes)
        if (key == appliedKey && upstream?.isClosed == false) return
        if (openTun(keepExisting = true)) openUpstream()
        updateNotif()
    }

    @Synchronized
    private fun shutdown() {
        running = false
        EngineState.running = false
        handler.removeCallbacksAndMessages(null)
        unregisterCallback()
        closeUpstream()
        closeTun()
        pending.clear()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        foreground = false
        requestTile()
    }

    private fun openTun(keepExisting: Boolean): Boolean {
        refreshPrivateDns()
        val routes = currentRoutes()
        val descriptor = openInterface(routes)
        if (descriptor == null) {
            EngineState.lastError = getString(R.string.error_vpn)
            if (!keepExisting || tun == null) return false
            return true
        }
        val input = FileInputStream(descriptor.fileDescriptor)
        val output = FileOutputStream(descriptor.fileDescriptor)
        closeTun()
        synchronized(writeLock) {
            tun = descriptor
            tunIn = input
            tunOut = output
        }
        appliedKey = routeKey(routes)
        pending.clear()
        Log.i(TAG, "Tunnel prêt, ${routes.size} routes DNS, privé=$strictPrivateDns")
        Thread({ readLoop(input) }, "sanspub-tun").start()
        return true
    }

    private fun openInterface(routes: List<InetAddress>): ParcelFileDescriptor? {
        try {
            return buildInterface(routes, includeV6 = true)
        } catch (error: Exception) {
            Log.e(TAG, "Interface IPv6 refusée", error)
        }
        return try {
            buildInterface(routes.filterIsInstance<Inet4Address>(), includeV6 = false)
        } catch (error: Exception) {
            Log.e(TAG, "Interface IPv4 refusée", error)
            null
        }
    }

    private fun buildInterface(routes: List<InetAddress>, includeV6: Boolean): ParcelFileDescriptor? {
        val builder = Builder()
        builder.setSession("SansPub")
        builder.setMtu(1500)
        builder.setBlocking(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        builder.addAddress(VIRTUAL_V4, 32)
        builder.addRoute(VIRTUAL_V4, 32)
        builder.addDnsServer(VIRTUAL_V4)
        if (includeV6) {
            builder.addAddress(VIRTUAL_V6, 128)
            builder.addRoute(VIRTUAL_V6, 128)
            builder.addDnsServer(VIRTUAL_V6)
        }
        for (address in routes) {
            val host = address.hostAddress ?: continue
            if (host.contains('%')) continue
            when (address) {
                is Inet4Address -> builder.addRoute(host, 32)
                is Inet6Address -> if (includeV6) builder.addRoute(host, 128)
            }
        }
        val configure = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        builder.setConfigureIntent(configure)
        return builder.establish()
    }

    private fun readLoop(input: FileInputStream) {
        val buffer = ByteArray(32767)
        while (running && tunIn === input) {
            val size = try {
                input.read(buffer)
            } catch (_: IOException) {
                break
            }
            if (size <= 0) continue
            dispatch(buffer, size)
        }
    }

    private fun dispatch(buffer: ByteArray, size: Int) {
        val udp = try {
            IpPackets.parseUdp(buffer, size)
        } catch (_: Exception) {
            null
        }
        if (udp != null) {
            if (udp.dstPort == 53) handleDns(udp)
            else if (!strictPrivateDns && udp.dstPort == 853) EngineState.encryptedRefused.incrementAndGet()
            return
        }
        if (strictPrivateDns) return
        val reset = try {
            IpPackets.tcpReset(buffer, size)
        } catch (_: Exception) {
            null
        } ?: return
        if (tcpDestinationPort(buffer, size) == 853) EngineState.encryptedRefused.incrementAndGet()
        write(reset)
    }

    private fun handleDns(udp: UdpPacket) {
        when (val decision = gate.decide(udp.payload)) {
            is Decision.Reply -> {
                EngineState.blocked.incrementAndGet()
                write(IpPackets.respondUdp(udp, decision.payload))
                touchNotif()
            }
            Decision.Forward -> forward(udp)
            Decision.Ignore -> Unit
        }
    }

    private fun forward(udp: UdpPacket) {
        ensureUpstream()
        val socket = upstream ?: return
        if (udp.payload.size < 12) return
        val copy = udp.payload.copyOf()
        val original = DnsMessage.id(copy)
        val replacement = nextId.getAndIncrement() and 0xFFFF
        DnsMessage.setId(copy, replacement)
        pending[replacement] = Pending(udp, original, System.nanoTime())
        if (pending.size > 80) purgePending()
        try {
            socket.send(DatagramPacket(copy, copy.size))
            EngineState.forwarded.incrementAndGet()
            touchNotif()
        } catch (_: IOException) {
            pending.remove(replacement)
            EngineState.lastError = getString(R.string.error_upstream)
            closeUpstream()
        }
    }

    private fun receiveLoop(socket: DatagramSocket) {
        val buffer = ByteArray(4096)
        val packet = DatagramPacket(buffer, buffer.size)
        while (running && upstream === socket) {
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: IOException) {
                break
            }
            if (packet.length < 12 || packet.length > 1500) continue
            val data = packet.data.copyOf(packet.length)
            val item = pending.remove(DnsMessage.id(data)) ?: continue
            DnsMessage.setId(data, item.originalId)
            val response = try {
                IpPackets.respondUdp(item.packet, data)
            } catch (_: Exception) {
                continue
            }
            if (response.size <= 1500) write(response)
        }
    }

    private fun ensureUpstream() {
        val socket = upstream
        if (socket != null && !socket.isClosed) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastUpstreamTry < 5_000) return
        lastUpstreamTry = now
        openUpstream()
    }

    private fun openUpstream() {
        synchronized(upstreamLock) {
            closeUpstream()
            val choice = Upstream.fromPref(prefs().getString(Prefs.UPSTREAM, null))
            EngineState.upstreamLabel = choice.label
            val socket = DatagramSocket()
            try {
                socket.soTimeout = 1_000
                underlyingNetwork()?.let { network ->
                    try {
                        network.bindSocket(socket)
                    } catch (error: Exception) {
                        Log.w(TAG, "Réseau sous-jacent indisponible", error)
                    }
                }
                if (!protect(socket)) {
                    Log.e(TAG, "protect() a échoué")
                    socket.close()
                    upstream = null
                    EngineState.lastError = getString(R.string.error_upstream)
                    return
                }
                socket.connect(InetAddress.getByName(choice.ip), 53)
                upstream = socket
                Thread({ receiveLoop(socket) }, "sanspub-dns").start()
            } catch (error: Exception) {
                Log.e(TAG, "Résolveur injoignable", error)
                EngineState.lastError = getString(R.string.error_upstream)
                socket.close()
                upstream = null
            }
        }
    }

    private fun closeUpstream() {
        synchronized(upstreamLock) {
            val socket = upstream
            upstream = null
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun write(bytes: ByteArray) {
        val output = tunOut ?: return
        try {
            synchronized(writeLock) {
                if (tunOut === output) output.write(bytes)
            }
        } catch (_: IOException) {
        }
    }

    private fun closeTun() {
        synchronized(writeLock) {
            try { tunIn?.close() } catch (_: Exception) {}
            try { tunOut?.close() } catch (_: Exception) {}
            try { tun?.close() } catch (_: Exception) {}
            tunIn = null
            tunOut = null
            tun = null
        }
    }

    private fun currentRoutes(): List<InetAddress> {
        if (strictPrivateDns) return emptyList()
        val routes = LinkedHashSet<InetAddress>()
        for (ip in PUBLIC_DNS) {
            val address = runCatching { literal(ip) }.getOrNull() ?: continue
            if (routable(address)) routes.add(address)
        }
        for (address in discoveredDns()) {
            if (routable(address)) routes.add(address)
        }
        return routes.toList()
    }

    private fun discoveredDns(): List<InetAddress> {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val found = ArrayList<InetAddress>()
        for (network in manager.allNetworks) {
            val caps = manager.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val properties = manager.getLinkProperties(network) ?: continue
            found.addAll(properties.dnsServers)
        }
        return found
    }

    private fun underlyingNetwork(): Network? {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return null
        return manager.allNetworks.firstOrNull { network ->
            val caps = manager.getNetworkCapabilities(network) ?: return@firstOrNull false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    private fun routable(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isMulticastAddress
        ) {
            return false
        }
        val bytes = address.address
        return !bytes.contentEquals(virtual4) && !bytes.contentEquals(virtual6)
    }

    private fun routeKey(routes: List<InetAddress>): String {
        val ips = routes.mapNotNull { it.hostAddress }.sorted().joinToString(",")
        val choice = prefs().getString(Prefs.UPSTREAM, Upstream.CLOUDFLARE.pref)
        return "$strictPrivateDns|$choice|$ips"
    }

    private fun refreshPrivateDns() {
        strictPrivateDns = try {
            Settings.Global.getString(contentResolver, "private_dns_mode") == "hostname"
        } catch (_: Exception) {
            false
        }
    }

    private fun registerCallback() {
        if (networkCallback != null) return
        val manager = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = schedule()
            override fun onLost(network: Network) = schedule()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = schedule()
            private fun schedule() {
                handler.removeCallbacks(debounceReload)
                handler.postDelayed(debounceReload, 800)
            }
        }
        try {
            manager.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
            networkCallback = callback
        } catch (error: Exception) {
            Log.e(TAG, "Écoute réseau impossible", error)
        }
    }

    private fun unregisterCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        try {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
        }
    }

    private fun loadListAsync() {
        if (EngineState.listReady) return
        Thread({
            try {
                BlocklistRepository.apply(this)
                touchNotif()
            } catch (error: Exception) {
                Log.e(TAG, "Liste illisible", error)
                EngineState.lastError = getString(R.string.error_list)
            }
        }, "sanspub-list").start()
    }

    private fun purgePending() {
        val now = System.nanoTime()
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value.sentAt > 8_000_000_000L) iterator.remove()
        }
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
            channel.description = getString(R.string.channel_desc)
            manager.createNotificationChannel(channel)
        }
        val notification = buildNotification(blockedLabel())
        val type = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        if (!foreground) {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            foreground = true
        } else {
            manager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotif() {
        if (!foreground) return
        val text = EngineState.lastError ?: blockedLabel()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun touchNotif() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotif < 1_000) return
        lastNotif = now
        handler.post { updateNotif() }
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun blockedLabel(): String {
        val count = EngineState.blocked.get()
        return when (count) {
            0L -> getString(R.string.notif_none)
            1L -> getString(R.string.notif_one)
            else -> getString(R.string.notif_many, String.format(Locale.FRANCE, "%,d", count))
        }
    }

    private fun requestTile() {
        TileService.requestListeningState(this, android.content.ComponentName(this, ToggleTileService::class.java))
    }

    private fun prefs() = getSharedPreferences(Prefs.FILE, MODE_PRIVATE)

    private fun enabled(): Boolean = prefs().getBoolean(Prefs.ENABLED, false)

    private fun setEnabled(value: Boolean) {
        prefs().edit().putBoolean(Prefs.ENABLED, value).apply()
    }

    private data class Pending(val packet: UdpPacket, val originalId: Int, val sentAt: Long)

    companion object {
        const val ACTION_START = "fr.niferx.sanspub.START"
        const val ACTION_STOP = "fr.niferx.sanspub.STOP"
        const val ACTION_RELOAD = "fr.niferx.sanspub.RELOAD"
        private const val TAG = "SansPub"
        private const val CHANNEL = "sanspub"
        private const val NOTIFICATION_ID = 7
        private const val VIRTUAL_V4 = "10.7.0.2"
        private const val VIRTUAL_V6 = "fd00:ad:b10c::2"

        private val virtual4: ByteArray = literal(VIRTUAL_V4).address
        private val virtual6: ByteArray = literal(VIRTUAL_V6).address

        private val PUBLIC_DNS = listOf(
            "8.8.8.8",
            "8.8.4.4",
            "1.1.1.1",
            "1.0.0.1",
            "9.9.9.9",
            "149.112.112.112",
            "94.140.14.14",
            "94.140.15.15",
            "208.67.222.222",
            "208.67.220.220",
            "2001:4860:4860::8888",
            "2001:4860:4860::8844",
            "2606:4700:4700::1111",
            "2606:4700:4700::1001",
            "2620:fe::fe",
            "2620:fe::9",
            "2a10:50c0::ad1:ff",
            "2a10:50c0::ad2:ff",
        )

        private fun literal(ip: String): InetAddress = InetAddress.getByName(ip)

        private fun tcpDestinationPort(raw: ByteArray, length: Int): Int {
            if (length < 1) return -1
            return when ((raw[0].toInt() ushr 4) and 0xF) {
                4 -> {
                    val header = (raw[0].toInt() and 0xF) * 4
                    if (length < header + 4) -1 else u16(raw, header + 2)
                }
                6 -> if (length < 44) -1 else u16(raw, 42)
                else -> -1
            }
        }
    }
}
