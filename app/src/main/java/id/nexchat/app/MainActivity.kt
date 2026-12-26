package id.nexchat.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.AlertDialog
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.bluetooth.BluetoothServerSocket
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import android.text.Editable
import android.text.TextWatcher
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class MainActivity : Activity() {
    private val bg = Color.rgb(10,17,31)
    private val panel = Color.rgb(20,30,47)
    private val accent = Color.rgb(66,210,180)
    private val muted = Color.rgb(170,182,198)
    private val contacts = mutableListOf<Pair<String,String>>()
    private val chats = mutableMapOf<String,MutableList<String>>()
    private var inChat = false
    private var nearbyReceiver: BroadcastReceiver? = null
    private var nearbyAdapter: BluetoothAdapter? = null
    private var nearbyList: LinearLayout? = null
    @Volatile private var chatSocket: BluetoothSocket? = null
    private var serverSocket: BluetoothServerSocket? = null
    private val bluetoothUuid = UUID.fromString("8d6f4b20-6c2a-4a7d-9f31-2e5c8a0b7d11")
    private var nearbyStatus: TextView? = null
    private var nearbyMessages: LinearLayout? = null
    private var pendingServerStart = false
    @Volatile private var connectedPeerId: String? = null
    private var activeChatId: String? = null
    private var activeChatMessages: LinearLayout? = null
    @Volatile private var appInForeground = false
    private val notificationChannelId = "nexchat_messages"

    private fun dp(v:Int) = (v * resources.displayMetrics.density).toInt()
    private fun label(s:String, size:Float=16f, color:Int=Color.WHITE, bold:Boolean=false) =
        TextView(this).apply { text=s; textSize=size; setTextColor(color); if(bold) setTypeface(null, android.graphics.Typeface.BOLD) }
    private fun root() = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(bg) }
    private fun header(title:String, back:Boolean=false): LinearLayout {
        val h=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(dp(20),dp(18),dp(20),dp(18)) }
        if(back) h.addView(label("‹",34f,accent,true).apply { setPadding(0,0,dp(16),0); setOnClickListener { inChat=false; activeChatId=null; activeChatMessages=null; showContacts() } })
        h.addView(label(title,23f,Color.WHITE,true))
        return h
    }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        loadData()
        createMessageNotificationChannel()
        window.statusBarColor=bg
        window.navigationBarColor=Color.BLACK
        showWelcome()
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),4103)
        }
        handleNotificationIntent(intent)
    }

    private fun createMessageNotificationChannel() {
        if(Build.VERSION.SDK_INT>=26) {
            val channel=NotificationChannel(notificationChannelId,"Pesan Nexchat",NotificationManager.IMPORTANCE_HIGH).apply {
                description="Pemberitahuan pesan baru dari kontak Nexchat"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun showMessageNotification(peerId:String, message:String) {
        if(appInForeground && activeChatId==peerId) return
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return
        val contact=contacts.firstOrNull { it.second==peerId }
        val openIntent=Intent(this,MainActivity::class.java).apply {
            flags=Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_chat_id",peerId)
        }
        val pending=PendingIntent.getActivity(this,peerId.hashCode(),openIntent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification=Notification.Builder(this,notificationChannelId)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(contact?.first ?: peerId)
            .setContentText(message)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        getSystemService(NotificationManager::class.java).notify(peerId.hashCode(),notification)
    }

    private fun handleNotificationIntent(source:Intent?) {
        val peerId=source?.getStringExtra("open_chat_id") ?: return
        val contact=contacts.firstOrNull { it.second==peerId } ?: return
        source.removeExtra("open_chat_id")
        openChat(contact)
    }

    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        appInForeground=true
    }

    override fun onPause() {
        appInForeground=false
        super.onPause()
    }

    private fun saveData() {
        try {
            val contactArray=JSONArray()
            contacts.forEach { contact -> contactArray.put(JSONObject().put("name",contact.first).put("id",contact.second)) }
            val chatObject=JSONObject()
            chats.forEach { (id,history) ->
                val messages=JSONArray()
                history.forEach { messages.put(it) }
                chatObject.put(id,messages)
            }
            getSharedPreferences("nexchat_local",MODE_PRIVATE).edit()
                .putString("contacts",contactArray.toString())
                .putString("chats",chatObject.toString()).apply()
        } catch (_:Exception) {
            Toast.makeText(this,"Gagal menyimpan data lokal",Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadData() {
        try {
            val prefs=getSharedPreferences("nexchat_local",MODE_PRIVATE)
            val contactArray=JSONArray(prefs.getString("contacts","[]") ?: "[]")
            for(i in 0 until contactArray.length()) {
                val item=contactArray.getJSONObject(i)
                contacts.add(Pair(item.optString("name"),item.optString("id")))
            }
            val chatObject=JSONObject(prefs.getString("chats","{}") ?: "{}")
            val keys=chatObject.keys()
            while(keys.hasNext()) {
                val id=keys.next()
                val messages=chatObject.optJSONArray(id) ?: JSONArray()
                val history=mutableListOf<String>()
                for(i in 0 until messages.length()) history.add(messages.optString(i))
                chats[id]=history
            }
        } catch (_:Exception) {
            contacts.clear(); chats.clear()
            Toast.makeText(this,"Data lokal tidak dapat dibaca",Toast.LENGTH_SHORT).show()
        }
    }

    private fun showWelcome() {
        val r=root().apply { gravity=Gravity.CENTER; setPadding(dp(28),dp(32),dp(28),dp(32)) }
        r.addView(label("N",42f,bg,true).apply { gravity=Gravity.CENTER; setBackgroundColor(accent); layoutParams=LinearLayout.LayoutParams(dp(76),dp(76)).apply { gravity=Gravity.CENTER; bottomMargin=dp(24) } })
        r.addView(label("Nexchat",30f,Color.WHITE,true).apply { gravity=Gravity.CENTER })
        r.addView(label("Tetap terhubung, bahkan tanpa internet.",15f,muted).apply { gravity=Gravity.CENTER; setPadding(0,dp(10),0,dp(30)) })
        r.addView(Button(this).apply { text="Mulai"; isAllCaps=false; setOnClickListener { showHome() } })
        setContentView(r)
    }

    private fun nav(r:LinearLayout, selected:String) {
        val bar=LinearLayout(this).apply { gravity=Gravity.CENTER; setPadding(dp(6),dp(10),dp(6),dp(10)); setBackgroundColor(panel) }
        listOf("Beranda","Chat","Kontak","Perangkat","Setelan").forEach { item ->
            bar.addView(label(item,11f,if(item==selected) accent else muted,item==selected).apply {
                gravity=Gravity.CENTER; setPadding(dp(4),dp(8),dp(4),dp(8))
                layoutParams=LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f)
                setOnClickListener { when(item) { "Beranda" -> showHome(); "Chat" -> showChats(); "Kontak" -> showContacts(); "Perangkat" -> showDevice(); else -> Toast.makeText(this@MainActivity,"Setelan akan hadir pada tahap berikutnya",Toast.LENGTH_SHORT).show() } }
            })
        }
        r.addView(bar)
    }

    private fun showHome() {
        val r=root()
        r.addView(header("Nexchat"))
        r.addView(label("●  MODE LOKAL  •  OFFLINE",12f,accent,true).apply { setPadding(dp(20),dp(8),dp(20),dp(8)) })
        val area=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(dp(20),dp(30),dp(20),dp(30)) }
        area.addView(label("💬",38f).apply { gravity=Gravity.CENTER })
        area.addView(label(if(chats.isEmpty()) "Belum ada percakapan" else "Chat lokal tersedia",18f,Color.WHITE,true).apply { gravity=Gravity.CENTER; setPadding(0,dp(12),0,dp(8)) })
        area.addView(label("Tambahkan kontak untuk membuka ruang chat.",13f,muted).apply { gravity=Gravity.CENTER })
        area.addView(Button(this).apply { text="＋  Mulai chat baru"; isAllCaps=false; setOnClickListener { showContacts() } })
        r.addView(area,LinearLayout.LayoutParams(-1,0,1f))
        nav(r,"Beranda")
        setContentView(r)
    }

    private fun createNexchatDeviceId():String {
        val prefs=getSharedPreferences("nexchat_local",MODE_PRIVATE)
        var id=prefs.getString("device_id",null)
        if(id.isNullOrBlank()) {
            id="NX-"+UUID.randomUUID().toString().replace("-","").take(12).uppercase()
            prefs.edit().putString("device_id",id).apply()
        }
        return id
    }

    private fun startConnectionKeepAliveService() {
        val serviceIntent=Intent(this,BluetoothKeepAliveService::class.java)
        try {
            if(Build.VERSION.SDK_INT>=26) startForegroundService(serviceIntent) else startService(serviceIntent)
        } catch(e:Exception) {
            Toast.makeText(this,"Layanan koneksi latar belakang gagal dimulai: ${e.message}",Toast.LENGTH_LONG).show()
        }
    }

    private fun stopConnectionKeepAliveService() {
        try { stopService(Intent(this,BluetoothKeepAliveService::class.java)) } catch (_:Exception) {}
    }

    private fun showNearbyDevices() {
        val r=root()
        r.addView(header("Perangkat sekitar",true))
        r.addView(label("Bluetooth • koneksi dan pesan langsung",13f,accent,true).apply { setPadding(dp(20),dp(4),dp(20),dp(8)) })
        r.addView(label("Temukan perangkat di dekatmu. Penemuan perangkat belum berarti sudah terhubung atau bisa bertukar pesan.",13f,muted).apply { setPadding(dp(20),0,dp(20),dp(12)) })
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(8),dp(20),dp(16)) }
        nearbyList=list
        nearbyStatus=label("Belum terhubung",13f,muted)
        nearbyMessages=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(8),dp(20),dp(8)) }
        r.addView(nearbyStatus)
        r.addView(nearbyMessages)
        val scroll=ScrollView(this)
        scroll.addView(list)
        r.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val composer=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(dp(10),dp(4),dp(10),dp(4)); setBackgroundColor(panel) }
        val messageInput=EditText(this).apply { hint="Pesan ke perangkat terhubung"; setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(muted); layoutParams=LinearLayout.LayoutParams(0,-2,1f) }
        composer.addView(messageInput)
        composer.addView(Button(this).apply { text="Kirim"; isAllCaps=false; setOnClickListener { val msg=messageInput.text.toString().trim(); if(msg.isNotEmpty()) { sendBluetoothMessage(msg); messageInput.text.clear() } } })
        r.addView(composer)
        val controls=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(8)); setBackgroundColor(panel) }
        controls.addView(Button(this).apply {
            text="Buka koneksi / tunggu teman"; isAllCaps=false
            setOnClickListener { startBluetoothServer() }
        })
        controls.addView(Button(this).apply {
            text="Mulai pencarian"; isAllCaps=false
            setOnClickListener { requestNearbyPermissionsAndScan() }
        })
        controls.addView(Button(this).apply {
            text="Hentikan pencarian"; isAllCaps=false
            setOnClickListener { stopNearbyScan(); Toast.makeText(this@MainActivity,"Pencarian dihentikan",Toast.LENGTH_SHORT).show() }
        })
        r.addView(controls)
        nav(r,"Perangkat")
        setContentView(r)
        list.addView(label("Tekan Mulai pencarian untuk mencari perangkat Bluetooth.",14f,muted).apply { setPadding(0,dp(12),0,dp(12)) })
    }

    private fun requestNearbyPermissionsAndScan() {
        val needed=if(Build.VERSION.SDK_INT>=31) arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        val missing=needed.filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
        if(missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(),4102)
            return
        }
        startNearbyScan()
    }

    override fun onRequestPermissionsResult(requestCode:Int, permissions:Array<out String>, grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==4103) {
            if(grantResults.isNotEmpty() && grantResults[0]==PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this,"Notifikasi Nexchat diaktifkan",Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this,"Izin notifikasi ditolak. Notifikasi pesan tidak akan ditampilkan.",Toast.LENGTH_LONG).show()
            }
        } else if(requestCode==4102) {
            if(grantResults.isNotEmpty() && grantResults.all { it==PackageManager.PERMISSION_GRANTED }) {
                if(pendingServerStart) { pendingServerStart=false; startBluetoothServer() }
                else startNearbyScan()
            } else {
                pendingServerStart=false
                Toast.makeText(this,"Izin Bluetooth diperlukan untuk fitur ini",Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun stopNearbyScan() {
        try { nearbyAdapter?.cancelDiscovery() } catch (_:SecurityException) {}
        nearbyReceiver?.let { receiver ->
            try { unregisterReceiver(receiver) } catch (_:IllegalArgumentException) {}
        }
        nearbyReceiver=null
    }

    @Suppress("DEPRECATION")
    private fun startNearbyScan() {
        stopNearbyScan()
        val adapter=BluetoothAdapter.getDefaultAdapter()
        nearbyAdapter=adapter
        val list=nearbyList
        if(adapter==null) {
            list?.addView(label("Perangkat ini tidak memiliki Bluetooth.",14f,muted))
            return
        }
        try {
            if(!adapter.isEnabled) {
                Toast.makeText(this,"Aktifkan Bluetooth lalu tekan pencarian lagi",Toast.LENGTH_LONG).show()
                startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                return
            }
            list?.removeAllViews()
            list?.addView(label("Perangkat yang pernah dipasangkan",13f,accent,true).apply { setPadding(0,dp(8),0,dp(6)) })
            val found=mutableSetOf<String>()
            try {
                adapter.bondedDevices.forEach { paired ->
                    val address=paired.address ?: return@forEach
                    found.add(address)
                    val pairedName=try { paired.name ?: "Perangkat tersimpan Bluetooth" } catch (_:SecurityException) { "Perangkat Bluetooth" }
                    list?.addView(label("$pairedName\\n$address\\nKetuk untuk terhubung",14f,Color.WHITE).apply {
                        setPadding(dp(12),dp(12),dp(12),dp(12)); setBackgroundColor(panel)
                        setOnClickListener { connectBluetoothDevice(paired) }
                    })
                }
            } catch (_:SecurityException) {}
            list?.addView(label("Mencari perangkat baru… Pastikan HP teman membuka mode tunggu koneksi dan mengizinkan perangkat terlihat.",13f,muted).apply { setPadding(0,dp(12),0,dp(8)) })
            val receiver=object:BroadcastReceiver() {
                override fun onReceive(context:Context?, intent:Intent?) {
                    when(intent?.action) {
                        BluetoothDevice.ACTION_FOUND -> {
                            val device=if(Build.VERSION.SDK_INT>=33) intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE,BluetoothDevice::class.java)
                                else intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                            device?.let {
                                val address=it.address ?: return
                                if(found.add(address)) {
                                    val name=try { it.name ?: "Perangkat tanpa nama" } catch (_:SecurityException) { "Perangkat Bluetooth" }
                                    val foundDevice=it
                                    list?.addView(label("$name\n$address\nKetuk untuk terhubung",14f,Color.WHITE).apply {
                                        setPadding(dp(12),dp(12),dp(12),dp(12)); setBackgroundColor(panel)
                                        setOnClickListener { connectBluetoothDevice(foundDevice) }
                                    },0)
                                }
                            }
                        }
                        BluetoothAdapter.ACTION_DISCOVERY_FINISHED ->
                            list?.addView(label("Pencarian selesai. Perangkat yang ditemukan belum terhubung.",12f,muted).apply { setPadding(0,dp(12),0,dp(8)) })
                    }
                }
            }
            val filter=android.content.IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            if(Build.VERSION.SDK_INT>=33) registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(receiver,filter)
            nearbyReceiver=receiver
            if(!adapter.startDiscovery()) Toast.makeText(this,"Bluetooth tidak dapat memulai pencarian",Toast.LENGTH_SHORT).show()
        } catch (_:SecurityException) {
            Toast.makeText(this,"Izin Bluetooth belum tersedia",Toast.LENGTH_LONG).show()
        }
    }


    private fun appendNearbyMessage(message:String) {
        runOnUiThread { nearbyMessages?.addView(label(message,14f,Color.WHITE).apply { setPadding(dp(10),dp(8),dp(10),dp(8)); setBackgroundColor(panel) }) }
    }

    @Suppress("MissingPermission")
    private fun startBluetoothServer() {
        if(Build.VERSION.SDK_INT>=31) {
            val needed=arrayOf(Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_ADVERTISE)
            val missing=needed.filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
            if(missing.isNotEmpty()) {
                pendingServerStart=true
                requestPermissions(missing.toTypedArray(),4102)
                return
            }
        }
        startConnectionKeepAliveService()
        Thread {
            try {
                val adapter=BluetoothAdapter.getDefaultAdapter() ?: throw IllegalStateException("Bluetooth tidak tersedia")
                if(!adapter.isEnabled) {
                    runOnUiThread {
                        nearbyStatus?.text="Aktifkan Bluetooth, lalu tekan tombol tunggu koneksi lagi."
                        startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    }
                    return@Thread
                }
                runOnUiThread {
                    nearbyStatus?.text="Meminta izin agar HP ini terlihat oleh teman…"
                    startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION,300))
                }
                serverSocket=adapter.listenUsingRfcommWithServiceRecord("Nexchat",bluetoothUuid)
                runOnUiThread { nearbyStatus?.text="Menunggu koneksi dari teman…" }
                val accepted=serverSocket!!.accept()
                chatSocket=accepted
                serverSocket?.close(); serverSocket=null
                runOnUiThread { nearbyStatus?.text="Terhubung dengan " + (accepted.remoteDevice.name ?: "perangkat Nexchat") }
                appendNearbyMessage("Koneksi Bluetooth berhasil dibuat.")
                listenBluetoothMessages(accepted)
            } catch(e:Exception) { stopConnectionKeepAliveService(); runOnUiThread { nearbyStatus?.text="Koneksi gagal: " + (e.message ?: "coba lagi") } }
        }.start()
    }

    @Suppress("MissingPermission")
    private fun connectBluetoothDevice(device:BluetoothDevice) {
        startConnectionKeepAliveService()
        Thread {
            try {
                nearbyAdapter?.cancelDiscovery()
                runOnUiThread { nearbyStatus?.text="Menghubungkan ke " + (device.name ?: "perangkat") + "…" }
                val socket=device.createRfcommSocketToServiceRecord(bluetoothUuid)
                socket.connect()
                chatSocket=socket
                runOnUiThread { nearbyStatus?.text="Terhubung dengan " + (device.name ?: "perangkat Nexchat") }
                appendNearbyMessage("Koneksi Bluetooth berhasil dibuat.")
                listenBluetoothMessages(socket)
            } catch(e:Exception) { stopConnectionKeepAliveService(); runOnUiThread { nearbyStatus?.text="Gagal terhubung. Pastikan teman membuka mode tunggu koneksi." } }
        }.start()
    }

    private fun appendToInbox(peerId:String, message:String) {
        chats.getOrPut(peerId) { mutableListOf() }.add(message)
        saveData()
        runOnUiThread {
            if(activeChatId==peerId) activeChatMessages?.addView(label(message,14f,Color.WHITE).apply {
                setPadding(dp(14),dp(10),dp(14),dp(10)); setBackgroundColor(panel)
                layoutParams=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) }
            })
        }
    }

    private fun listenBluetoothMessages(socket:BluetoothSocket) {
        Thread {
            try {
                val writer=PrintWriter(socket.outputStream, true)
                writer.println("NXID:"+createNexchatDeviceId())
                val reader=BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
                val identity=reader.readLine() ?: throw IllegalStateException("Identitas teman tidak diterima")
                val peerId=identity.removePrefix("NXID:")
                if(!identity.startsWith("NXID:") || !peerId.matches(Regex("^NX-[0-9A-F]{12}$"))) throw IllegalStateException("Identitas Nexchat teman tidak valid")
                connectedPeerId=peerId
                runOnUiThread { nearbyStatus?.text="Terhubung dengan ID $peerId" }
                runOnUiThread { suggestSaveContact(peerId,socket.remoteDevice.name) }
                while(socket.isConnected) {
                    val line=reader.readLine() ?: break
                    appendToInbox(peerId,"Teman: "+line)
                    runOnUiThread { showMessageNotification(peerId,line) }
                    appendNearbyMessage("Teman: "+line)
                }
            } catch(e:Exception) {
                runOnUiThread { nearbyStatus?.text="Koneksi terputus: "+(e.message ?: "koneksi berakhir") }
            }
            connectedPeerId=null
            stopConnectionKeepAliveService()
        }.start()
    }

    private fun sendBluetoothMessage(message:String) {
        Thread {
            try {
                val socket=chatSocket ?: throw IllegalStateException("Belum terhubung")
                val peerId=connectedPeerId ?: throw IllegalStateException("Identitas teman belum dikenali")
                PrintWriter(socket.outputStream, true).println(message.replace("\n"," "))
                appendToInbox(peerId,"Saya: "+message)
                appendNearbyMessage("Saya: "+message)
            } catch(e:Exception) { runOnUiThread { Toast.makeText(this,"Pesan gagal dikirim: " + (e.message ?: "tidak terhubung"),Toast.LENGTH_LONG).show() } }
        }.start()
    }

    private fun closeBluetoothConnection() {
        try { chatSocket?.close() } catch(_:Exception) {}
        chatSocket=null
        try { serverSocket?.close() } catch(_:Exception) {}
        serverSocket=null
        stopConnectionKeepAliveService()
    }

    private fun showDevice() {
        val id=createNexchatDeviceId()
        val r=root()
        r.addView(header("Perangkat saya"))
        val area=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER
            setPadding(dp(24),dp(28),dp(24),dp(24))
        }
        area.addView(label("IDENTITAS NEXCHAT",12f,accent,true).apply { gravity=Gravity.CENTER })
        area.addView(label("ID perangkat kamu",16f,muted).apply { gravity=Gravity.CENTER; setPadding(0,dp(24),0,dp(8)) })
        area.addView(label(id,25f,Color.WHITE,true).apply { gravity=Gravity.CENTER; setPadding(dp(8),dp(12),dp(8),dp(12)); setBackgroundColor(panel) })
        area.addView(label("Bagikan ID ini kepada teman agar mereka dapat menambahkan kamu sebagai kontak. ID ini dibuat dan disimpan di HP ini.",14f,muted).apply {
            gravity=Gravity.CENTER; setPadding(dp(8),dp(20),dp(8),dp(20))
        })
        area.addView(Button(this).apply {
            text="Salin ID perangkat"; isAllCaps=false
            setOnClickListener {
                val clipboard=getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ID Nexchat",id))
                Toast.makeText(this@MainActivity,"ID berhasil disalin",Toast.LENGTH_SHORT).show()
            }
        })
        area.addView(Button(this).apply {
            text="Bagikan ID"; isAllCaps=false
            setOnClickListener {
                val send=Intent(Intent.ACTION_SEND).apply {
                    type="text/plain"
                    putExtra(Intent.EXTRA_TEXT,"ID Nexchat saya: "+id)
                }
                startActivity(Intent.createChooser(send,"Bagikan ID Nexchat"))
            }
        })
        area.addView(Button(this).apply {
            text="Cari perangkat sekitar"; isAllCaps=false
            setOnClickListener { showNearbyDevices() }
        })
        r.addView(area,LinearLayout.LayoutParams(-1,0,1f))
        nav(r,"Perangkat")
        setContentView(r)
    }

    private fun showChats() {
        val r=root()
        r.addView(header("Chat"))
        r.addView(label("Semua percakapan Nexchat",14f,muted).apply { setPadding(dp(20),0,dp(20),dp(12)) })
        val scroll=ScrollView(this)
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),0,dp(20),dp(20)) }
        val peerIds=(chats.keys + contacts.map { it.second }).distinct()
        if(peerIds.isEmpty()) {
            list.addView(label("Belum ada percakapan. Hubungkan perangkat teman untuk mulai mengobrol.",14f,muted).apply { gravity=Gravity.CENTER; setPadding(dp(12),dp(36),dp(12),dp(12)) })
        } else peerIds.forEach { peerId ->
            val contact=contacts.firstOrNull { it.second==peerId }
            val history=chats[peerId].orEmpty()
            val item=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(14),dp(16),dp(14))
                setBackgroundColor(panel); layoutParams=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) }
                setOnClickListener {
                    if(contact!=null) openChat(contact)
                    else Toast.makeText(this@MainActivity,"Simpan kontak ini dulu dari menu Kontak.",Toast.LENGTH_LONG).show()
                }
            }
            item.addView(label(contact?.first ?: peerId,16f,Color.WHITE,true))
            item.addView(label(history.lastOrNull() ?: "Belum ada pesan",13f,muted))
            list.addView(item)
        }
        scroll.addView(list)
        r.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        nav(r,"Chat")
        setContentView(r)
    }

    private fun suggestSaveContact(peerId:String, deviceName:String?) {
        if(contacts.any { it.second==peerId }) return
        val nameInput=EditText(this).apply {
            hint="Nama teman"
            setSingleLine(true)
            setText(deviceName?.takeIf { it.isNotBlank() && it!="Perangkat Nexchat" } ?: "")
        }
        AlertDialog.Builder(this)
            .setTitle("Simpan kontak?")
            .setMessage("Kamu berhasil terhubung dengan $peerId. Simpan sebagai kontak agar mudah ditemukan lagi.")
            .setView(nameInput)
            .setNegativeButton("Nanti",null)
            .setPositiveButton("Simpan") { _,_ ->
                val name=nameInput.text.toString().trim().ifBlank { peerId }
                if(contacts.none { it.second==peerId }) {
                    contacts.add(Pair(name,peerId))
                    saveData()
                    Toast.makeText(this,"Kontak $name berhasil disimpan",Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showContacts() {
        val r=root()
        r.addView(header("Kontak"))
        r.addView(label("Kontak Nexchat kamu",14f,muted).apply { setPadding(dp(20),0,dp(20),dp(12)) })
        r.addView(Button(this).apply { text="＋  Tambah kontak"; isAllCaps=false; setOnClickListener { addContact() } },
            LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(20),0,dp(20),dp(10)) })
        val search=EditText(this).apply {
            hint="Cari nama atau ID kontak"; setSingleLine(true)
            setTextColor(Color.WHITE); setHintTextColor(muted)
            setPadding(dp(14),dp(12),dp(14),dp(12)); setBackgroundColor(panel)
        }
        r.addView(search,LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(20),0,dp(20),dp(14)) })
        val scroll=ScrollView(this)
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),0,dp(20),dp(20)) }
        fun render(query:String) {
            list.removeAllViews()
            val filtered=contacts.filter { it.first.contains(query,true) || it.second.contains(query,true) }
            if(filtered.isEmpty()) {
                val message=if(contacts.isEmpty()) "Belum ada kontak. Tekan Tambah kontak untuk membuat kontak lokal pertama." else "Kontak tidak ditemukan."
                list.addView(label(message,14f,muted).apply { gravity=Gravity.CENTER; setPadding(dp(8),dp(36),dp(8),dp(12)) })
            } else filtered.forEach { contact ->
                val item=LinearLayout(this).apply {
                    orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(14),dp(16),dp(14))
                    setBackgroundColor(panel); layoutParams=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) }
                    setOnClickListener { openChat(contact) }
                }
                item.addView(label(contact.first,16f,Color.WHITE,true))
                item.addView(label(contact.second,12f,muted))
                list.addView(item)
            }
        }
        render("")
        search.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { render(s?.toString().orEmpty()) }
            override fun afterTextChanged(s:Editable?) {}
        })
        scroll.addView(list)
        r.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        nav(r,"Kontak")
        setContentView(r)
    }

    private fun addContact() {
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(8),dp(20),0) }
        val name=EditText(this).apply { hint="Nama kontak" }
        val id=EditText(this).apply { hint="ID Nexchat (contoh: NX-1A2B3C4D5E6F);"; setSingleLine(true) }
        form.addView(name); form.addView(id)
        AlertDialog.Builder(this).setTitle("Tambah kontak").setView(form)
            .setNegativeButton("Batal",null)
            .setPositiveButton("Simpan") { _,_ ->
                val n=name.text.toString().trim()
                val code=id.text.toString().trim().uppercase()
                val ownId=createNexchatDeviceId()
                when {
                    n.isEmpty() || code.isEmpty() ->
                        Toast.makeText(this,"Nama dan ID wajib diisi",Toast.LENGTH_SHORT).show()
                    !code.matches(Regex("^NX-[0-9A-F]{12}$")) ->
                        Toast.makeText(this,"Format ID salah. Contoh: NX-1A2B3C4D5E6F",Toast.LENGTH_LONG).show()
                    code==ownId ->
                        Toast.makeText(this,"Kamu tidak bisa menambahkan ID perangkat sendiri",Toast.LENGTH_LONG).show()
                    contacts.any { it.second.equals(code,true) } ->
                        Toast.makeText(this,"ID sudah terdaftar",Toast.LENGTH_SHORT).show()
                    else -> {
                        contacts.add(Pair(n,code))
                        saveData()
                        showContacts()
                    }
                }
            }.show()
    }

    private fun openChat(contact:Pair<String,String>) {
        inChat=true
        val r=root()
        activeChatId=contact.second
        r.addView(header(contact.first,true))
        r.addView(label("ID: "+contact.second+"  •  Kotak masuk Nexchat",12f,muted).apply { setPadding(dp(20),0,dp(20),dp(10)) })
        val scroll=ScrollView(this)
        val messages=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(10),dp(16),dp(10)) }
        fun refresh() {
            messages.removeAllViews()
            val history=chats[contact.second].orEmpty()
            if(history.isEmpty()) messages.addView(label("Belum ada pesan. Tulis pesan pertama di bawah.",14f,muted).apply { gravity=Gravity.CENTER; setPadding(dp(8),dp(36),dp(8),dp(20)) })
            else history.forEach { msg -> messages.addView(label(msg,14f,Color.WHITE).apply { setPadding(dp(14),dp(10),dp(14),dp(10)); setBackgroundColor(panel); layoutParams=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) } }) }
        }
        refresh(); scroll.addView(messages)
        activeChatMessages=messages
        r.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val composer=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(dp(8),dp(6),dp(8),dp(6)); setBackgroundColor(panel) }
        val input=EditText(this).apply { hint="Tulis pesan..."; setHintTextColor(muted); setTextColor(Color.WHITE); setSingleLine(true); layoutParams=LinearLayout.LayoutParams(0,-2,1f) }
        composer.addView(input)
        composer.addView(Button(this).apply { text="Kirim"; isAllCaps=false; setOnClickListener {
            val msg=input.text.toString().trim()
            if(msg.isNotEmpty()) {
                if(connectedPeerId!=contact.second || chatSocket?.isConnected!=true) {
                    Toast.makeText(this@MainActivity,"Hubungkan dulu ke perangkat kontak ini melalui menu Perangkat.",Toast.LENGTH_LONG).show()
                } else {
                    sendBluetoothMessage(msg)
                    input.text.clear()
                }
            }
        } })
        r.addView(composer)
        setContentView(r)
    }

    override fun onDestroy() {
        stopNearbyScan()
        super.onDestroy()
    }

    override fun onBackPressed() {
        if(inChat) { inChat=false; activeChatId=null; activeChatMessages=null; showContacts() } else showHome()
    }
}
