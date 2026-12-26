package id.nexchat.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.os.Build
import android.os.IBinder
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.util.UUID

class BluetoothKeepAliveService : Service() {
    private val channelId = "nexchat_connection"
    private val messageChannelId = "nexchat_messages"
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var peerId: String? = null
    @Volatile private var writer: PrintWriter? = null
    @Volatile private var serverSocket: android.bluetooth.BluetoothServerSocket? = null
    @Volatile private var serverRunning = false
    @Volatile private var connecting = false
    @Volatile private var reconnectRunning = false
    private var bluetoothStateReceiver: BroadcastReceiver? = null
    private val uuid = UUID.fromString("8d6f4b20-6c2a-4a7d-9f31-2e5c8a0b7d11")
    private val queueLock = Any()

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(channelId, "Koneksi Nexchat", NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(messageChannelId, "Pesan Nexchat", NotificationManager.IMPORTANCE_HIGH))
        }
        bluetoothStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
                when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                    BluetoothAdapter.STATE_ON -> {
                        startServer()
                        startAutoReconnect()
                    }
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> closeSocket()
                }
            }
        }
        registerReceiver(bluetoothStateReceiver, android.content.IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(7201, Notification.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Nexchat aktif")
            .setContentText("Menjaga koneksi Bluetooth agar pesan tetap diterima.")
            .setOngoing(true).build())
        when (intent?.action) {
            ACTION_SERVER -> {
                startServer()
                startAutoReconnect()
            }
            ACTION_CONNECT -> {
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                if (!address.isNullOrBlank()) connect(address)
            }
            ACTION_STATUS -> {
                val currentPeer = peerId
                if (socket?.isConnected == true && currentPeer != null) broadcast(EVENT_CONNECTED, currentPeer)
            }
            ACTION_SEND -> send(intent.getStringExtra(EXTRA_PEER) ?: peerId, intent.getStringExtra(EXTRA_TEXT).orEmpty())
            ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
                val targetPeer = intent.getStringExtra(EXTRA_PEER) ?: peerId
                if (!text.isNullOrBlank()) {
                    send(targetPeer, text)
                    if (!targetPeer.isNullOrBlank()) showMessageNotification(targetPeer, "", true)
                }
            }
            ACTION_MARK_READ -> {
                val targetPeer = intent.getStringExtra(EXTRA_PEER) ?: peerId
                if (!targetPeer.isNullOrBlank()) sendReadReceipts(targetPeer)
            }
            ACTION_STOP -> {
                serverRunning = false
                reconnectRunning = false
                try { serverSocket?.close() } catch (_: Exception) {}
                closeSocket()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    @Suppress("MissingPermission")
    @Synchronized
    private fun startServer() {
        if (serverRunning) return
        serverRunning = true
        Thread {
            var server: android.bluetooth.BluetoothServerSocket? = null
            try {
                val adapter = BluetoothAdapter.getDefaultAdapter() ?: error("Bluetooth tidak tersedia")
                server = adapter.listenUsingRfcommWithServiceRecord("Nexchat", uuid)
                serverSocket = server
                while (serverRunning && adapter.isEnabled) {
                    try {
                        val accepted = server.accept()
                        if (socket?.isConnected == true || connecting) {
                            try { accepted.close() } catch (_: Exception) {}
                        } else {
                            try { establish(accepted) } catch (e: Exception) {
                                closeSocket(accepted)
                                broadcast(EVENT_ERROR, e.message ?: "Koneksi gagal")
                            }
                        }
                    } catch (e: Exception) {
                        if (serverRunning && adapter.isEnabled) {
                            broadcast(EVENT_ERROR, e.message ?: "Menunggu koneksi ulang…")
                            try { Thread.sleep(700) } catch (_: InterruptedException) { break }
                        } else break
                    }
                }
            } catch (e: Exception) {
                if (serverRunning) broadcast(EVENT_ERROR, e.message ?: "Bluetooth listener berhenti")
            } finally {
                try { server?.close() } catch (_: Exception) {}
                serverSocket = null
                serverRunning = false
            }
        }.start()
    }

    @Suppress("MissingPermission")
    @Synchronized
    private fun connect(address: String) {
        if (socket?.isConnected == true || connecting) return
        connecting = true
        Thread {
            try {
                val adapter = BluetoothAdapter.getDefaultAdapter() ?: error("Bluetooth tidak tersedia")
                val device: BluetoothDevice = adapter.getRemoteDevice(address)
                var lastError: Exception? = null
                for (attempt in 1..3) {
                    var client: BluetoothSocket? = null
                    try {
                        adapter.cancelDiscovery()
                        client = device.createRfcommSocketToServiceRecord(uuid)
                        client.connect()
                        establish(client)
                        return@Thread
                    } catch (e: Exception) {
                        lastError = e
                        closeSocket(client)
                        if (attempt < 3) {
                            broadcast(EVENT_ERROR, "Koneksi gagal, mencoba ulang ($attempt/3)…")
                            try { Thread.sleep(1200) } catch (_: InterruptedException) { break }
                        }
                    }
                }
                broadcast(EVENT_ERROR, lastError?.message ?: "Gagal terhubung setelah 3 percobaan")
            } finally {
                connecting = false
            }
        }.start()
    }


    private fun rememberPeerAddress(id: String, address: String) {
        try {
            val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
            val known = JSONObject(prefs.getString("known_peer_addresses", "{}") ?: "{}")
            known.put(id, address)
            prefs.edit().putString("known_peer_addresses", known.toString()).apply()
        } catch (_: Exception) {}
    }

    @Suppress("MissingPermission")
    @Synchronized
    private fun startAutoReconnect() {
        if (reconnectRunning) return
        reconnectRunning = true
        Thread {
            try {
                while (reconnectRunning) {
                    try {
                        val adapter = BluetoothAdapter.getDefaultAdapter()
                        if (adapter != null && adapter.isEnabled && socket?.isConnected != true && !connecting) {
                            val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
                            val known = JSONObject(prefs.getString("known_peer_addresses", "{}") ?: "{}")
                            val iterator = known.keys()
                            var started = false
                            while (iterator.hasNext() && !started) {
                                val id = iterator.next()
                                val address = known.optString(id)
                                if (address.isBlank()) continue
                                // Only the device with the lexicographically lower Bluetooth address initiates.
                                if (deviceId().compareTo(id, ignoreCase = true) > 0) continue
                                val bonded = try { adapter.bondedDevices.any { it.address.equals(address, true) } } catch (_: Exception) { false }
                                if (bonded) {
                                    connect(address)
                                    started = true
                                }
                            }
                        }
                    } catch (_: Exception) {}
                    try { Thread.sleep(5000) } catch (_: InterruptedException) { break }
                }
            } finally {
                reconnectRunning = false
            }
        }.start()
    }

    private fun establish(connection: BluetoothSocket) {
        socket = connection
        var connectedId: String? = null
        try {
            val output = PrintWriter(connection.outputStream, true)
            writer = output
            output.println("NXID:" + deviceId())
            val reader = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8))
            val identity = reader.readLine() ?: error("Identitas teman tidak diterima")
            val id = identity.removePrefix("NXID:")
            if (!identity.startsWith("NXID:") || !id.matches(Regex("^NX-[0-9A-F]{12}$"))) error("Identitas Nexchat teman tidak valid")
            peerId = id
            connectedId = id
            rememberPeerAddress(id, connection.remoteDevice.address)
            broadcast(EVENT_CONNECTED, id)
            flushPendingMessages(id, output)
            sendReadReceipts(id)
            while (connection.isConnected) {
                val line = reader.readLine() ?: break
                try {
                    val packet = JSONObject(line)
                    when (packet.optString("type")) {
                        "MSG" -> {
                            val messageId = packet.optString("id")
                            val message = packet.optString("text")
                            if (messageId.isNotBlank() && message.isNotBlank()) {
                                val firstDelivery = rememberIncomingMessage(id, messageId)
                                if (firstDelivery) {
                                    storeMessage(id, "Teman: " + message)
                                    showMessageNotification(id, message)
                                    broadcast(EVENT_MESSAGE, message, id)
                                }
                                output.println(JSONObject().put("type", "ACK").put("id", messageId).toString())
                            }
                        }
                        "ACK" -> {
                            val messageId = packet.optString("id")
                            val deliveredText = acknowledgeOutgoingMessage(id, messageId)
                            if (deliveredText != null) broadcast(EVENT_SENT, deliveredText, id)
                        }
                        "READ" -> {
                            markOutgoingMessagesRead(id, packet.optJSONArray("ids") ?: JSONArray())
                        }
                        else -> {
                            storeMessage(id, "Teman: " + line)
                            showMessageNotification(id, line)
                            broadcast(EVENT_MESSAGE, line, id)
                        }
                    }
                } catch (_: Exception) {
                    storeMessage(id, "Teman: " + line)
                    showMessageNotification(id, line)
                    broadcast(EVENT_MESSAGE, line, id)
                }
            }
        } finally {
            closeSocket(connection)
            if (connectedId != null) broadcast(EVENT_DISCONNECTED, connectedId)
        }
    }

    private fun send(targetPeerId: String?, text: String) {
        val id = targetPeerId?.takeIf { it.matches(Regex("^NX-[0-9A-F]{12}$")) }
        val clean = text.replace("\\n", " ").trim()
        if (id == null || clean.isEmpty()) {
            broadcast(EVENT_ERROR, "Kontak tujuan atau isi pesan tidak valid")
            return
        }
        val messageId = UUID.randomUUID().toString()
        synchronized(queueLock) {
            val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
            val root = try { JSONObject(prefs.getString("pending_messages", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            val list = root.optJSONArray(id) ?: JSONArray()
            list.put(JSONObject().put("id", messageId).put("text", clean))
            root.put(id, list)
            val sentRoot = try { JSONObject(prefs.getString("sent_message_texts", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            val sent = sentRoot.optJSONObject(id) ?: JSONObject()
            sent.put(messageId, clean)
            sentRoot.put(id, sent)
            prefs.edit().putString("pending_messages", root.toString()).putString("sent_message_texts", sentRoot.toString()).commit()
        }
        // Save the outgoing bubble locally immediately, including when the UI is closed.
        storeMessage(id, "Menunggu koneksi: " + clean)
        broadcast(EVENT_QUEUED, clean, id)
        if (socket?.isConnected == true && peerId == id && writer != null) {
            try { flushPendingMessages(id, writer!!) } catch (_: Exception) { closeSocket() }
        }
    }

    private fun flushPendingMessages(targetPeerId: String, output: PrintWriter) {
        synchronized(queueLock) {
            val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
            val root = try { JSONObject(prefs.getString("pending_messages", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            val list = root.optJSONArray(targetPeerId) ?: return
            for (index in 0 until list.length()) {
                val item = list.optJSONObject(index) ?: continue
                val packet = JSONObject()
                    .put("type", "MSG")
                    .put("id", item.optString("id"))
                    .put("text", item.optString("text"))
                output.println(packet.toString())
                if (output.checkError()) throw IllegalStateException("Pengiriman tertunda gagal; akan dicoba lagi saat tersambung")
            }
        }
    }

    private fun rememberIncomingMessage(peer: String, messageId: String): Boolean {
        synchronized(queueLock) {
            val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
            val root = try { JSONObject(prefs.getString("received_message_ids", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            val ids = root.optJSONArray(peer) ?: JSONArray()
            for (i in 0 until ids.length()) if (ids.optString(i) == messageId) return false
            ids.put(messageId)
            root.put(peer, ids)
            prefs.edit().putString("received_message_ids", root.toString()).commit()
            return true
        }
    }

    private fun acknowledgeOutgoingMessage(peer: String, messageId: String): String? {
        if (messageId.isBlank()) return null
        synchronized(queueLock) {
            val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
            val root = try { JSONObject(prefs.getString("pending_messages", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            val list = root.optJSONArray(peer) ?: return null
            var found: String? = null
            val remaining = JSONArray()
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                if (item.optString("id") == messageId) found = item.optString("text")
                else remaining.put(item)
            }
            if (found != null) {
                if (remaining.length() == 0) root.remove(peer) else root.put(peer, remaining)
                prefs.edit().putString("pending_messages", root.toString()).commit()
                val chatRoot = try { JSONObject(prefs.getString("chats", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
                val history = chatRoot.optJSONArray(peer) ?: JSONArray()
                for (i in history.length() - 1 downTo 0) {
                    if (history.optString(i) == "Menunggu koneksi: " + found) {
                        history.put(i, "Saya: " + found + "  ✓✓")
                        break
                    }
                }
                chatRoot.put(peer, history)
                prefs.edit().putString("chats", chatRoot.toString()).commit()
            }
            return found
        }
    }

    private fun showMessageNotification(id: String, message: String, silent: Boolean = false) {
        val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
        val history = try { JSONObject(prefs.getString("chats", "{}") ?: "{}").optJSONArray(id) ?: JSONArray() } catch (_: Exception) { JSONArray() }
        val recent = (maxOf(0, history.length() - 6) until history.length()).map { history.optString(it) }
        val latest = recent.lastOrNull() ?: message
        val contacts = try { JSONArray(prefs.getString("contacts", "[]")) } catch (_: Exception) { JSONArray() }
        var name = id
        for (i in 0 until contacts.length()) {
            val item = contacts.optJSONObject(i) ?: continue
            if (item.optString("id") == id) { name = item.optString("name", id); break }
        }
        val replyIntent = Intent(this, NexchatReplyReceiver::class.java).putExtra(EXTRA_PEER, id)
        val replyPending = PendingIntent.getBroadcast(this, id.hashCode(), replyIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val remoteInput = RemoteInput.Builder(KEY_REPLY).setLabel("Balas pesan…").build()
        val replyAction = Notification.Action.Builder(android.R.drawable.ic_menu_send, "Balas", replyPending)
            .addRemoteInput(remoteInput).setAllowGeneratedReplies(true).build()
        val openIntent = Intent(this, MainActivity::class.java).putExtra("open_chat_id", id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openPending = PendingIntent.getActivity(this, id.hashCode(), openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val style = Notification.InboxStyle().setBigContentTitle(name).setSummaryText("Percakapan Nexchat")
        recent.forEach { style.addLine(it) }
        val notification = Notification.Builder(this, messageChannelId)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(name).setContentText(latest).setStyle(style)
            .setContentIntent(openPending).setAutoCancel(false)
            .setOnlyAlertOnce(true).setSound(if (silent) null else android.provider.Settings.System.DEFAULT_NOTIFICATION_URI).addAction(replyAction).build()
        getSystemService(NotificationManager::class.java).notify(id.hashCode(), notification)
    }

    private fun sendReadReceipts(peer: String) {
        val output = writer ?: return
        if (socket?.isConnected != true || peerId != peer) return
        try {
            val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
            val ids = JSONObject(prefs.getString("received_message_ids", "{}") ?: "{}").optJSONArray(peer) ?: JSONArray()
            output.println(JSONObject().put("type", "READ").put("ids", ids).toString())
        } catch (_: Exception) {}
    }

    private fun markOutgoingMessagesRead(peer: String, ids: JSONArray) {
        try {
            val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
            val sentRoot = JSONObject(prefs.getString("sent_message_texts", "{}") ?: "{}")
            val sent = sentRoot.optJSONObject(peer) ?: return
            val chatRoot = JSONObject(prefs.getString("chats", "{}") ?: "{}")
            val history = chatRoot.optJSONArray(peer) ?: return
            for (n in 0 until ids.length()) {
                val messageId = ids.optString(n)
                val text = sent.optString(messageId)
                if (text.isBlank()) continue
                for (i in history.length() - 1 downTo 0) {
                    if (history.optString(i) == "Saya: " + text + "  ✓✓") {
                        history.put(i, "Saya: " + text + "  ✓✓ biru")
                        break
                    }
                }
            }
            chatRoot.put(peer, history)
            prefs.edit().putString("chats", chatRoot.toString()).apply()
            broadcast(EVENT_SENT, "read", peer)
        } catch (_: Exception) {}
    }

    private fun storeMessage(id: String, message: String) {
        try {
            val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
            val root = JSONObject(prefs.getString("chats", "{}") ?: "{}")
            val list = root.optJSONArray(id) ?: JSONArray()
            list.put(message)
            root.put(id, list)
            prefs.edit().putString("chats", root.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun deviceId(): String {
        val prefs = getSharedPreferences("nexchat_local", MODE_PRIVATE)
        var id = prefs.getString("device_id", null)
        if (id.isNullOrBlank()) {
            id = "NX-" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
            prefs.edit().putString("device_id", id).apply()
        }
        return id
    }

    private fun broadcast(event: String, value: String, id: String? = null) {
        sendBroadcast(Intent(ACTION_EVENT).setPackage(packageName).putExtra(EXTRA_EVENT, event).putExtra(EXTRA_VALUE, value).putExtra(EXTRA_PEER, id))
    }

    private fun closeSocket(expected: BluetoothSocket? = null) {
        val current = socket
        if (expected != null && current !== expected) {
            try { expected.close() } catch (_: Exception) {}
            return
        }
        try { current?.close() } catch (_: Exception) {}
        socket = null; writer = null; peerId = null
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        serverRunning = false
        reconnectRunning = false
        try { serverSocket?.close() } catch (_: Exception) {}
        closeSocket()
        try { bluetoothStateReceiver?.let { unregisterReceiver(it) } } catch (_: Exception) {}
        bluetoothStateReceiver = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_SERVER = "id.nexchat.app.SERVER"
        const val ACTION_CONNECT = "id.nexchat.app.CONNECT"
        const val ACTION_SEND = "id.nexchat.app.SEND"
        const val ACTION_STATUS = "id.nexchat.app.STATUS"
        const val ACTION_REPLY = "id.nexchat.app.REPLY"
        const val ACTION_MARK_READ = "id.nexchat.app.MARK_READ"
        const val ACTION_STOP = "id.nexchat.app.STOP"
        const val ACTION_EVENT = "id.nexchat.app.EVENT"
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_TEXT = "text"
        const val EXTRA_EVENT = "event"
        const val EXTRA_VALUE = "value"
        const val EXTRA_PEER = "peer"
        const val KEY_REPLY = "nexchat_reply"
        const val EVENT_CONNECTED = "connected"
        const val EVENT_MESSAGE = "message"
        const val EVENT_SENT = "sent"
        const val EVENT_QUEUED = "queued"
        const val EVENT_DISCONNECTED = "disconnected"
        const val EVENT_ERROR = "error"
    }
}
