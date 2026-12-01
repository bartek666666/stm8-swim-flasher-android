package pl.bartek.stm8flash

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Typeface
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.util.Log
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Jeden ekran: ST-Link przez OTG → Info / Kopia / Wybór .ihx / Wgraj / Reset; „Obudź” = display_always_on przez
 * MQTT (Zigbee2MQTT), bo uśpiony MCU nie odpowiada na SWIM.
 */
class MainActivity : Activity() {
    private lateinit var usbManager: UsbManager
    private lateinit var status: TextView
    private lateinit var fileView: TextView
    private lateinit var bar: ProgressBar
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private val buttons = mutableListOf<Button>()

    private val worker = Executors.newSingleThreadExecutor()
    private var stlink: UsbDevice? = null
    private var hexUri: Uri? = null
    private val dev = Stm8Device.STM8L052C6
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                ACTION_PERMISSION -> refreshDevice()
                UsbManager.ACTION_USB_DEVICE_DETACHED -> refreshDevice()
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> refreshDevice(ask = true)
            }
        }
    }

    /** Język z ustawień aplikacji ("" = systemowy) — nadpisuje locale przed utworzeniem widoków. */
    override fun attachBaseContext(base: Context) {
        val lang = base.getSharedPreferences("settings", MODE_PRIVATE).getString("lang", "") ?: ""
        if (lang.isEmpty()) return super.attachBaseContext(base)
        val cfg = Configuration(base.resources.configuration).apply { setLocale(Locale(lang)) }
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        usbManager = getSystemService(UsbManager::class.java)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        status = TextView(this).apply { textSize = 18f; setTypeface(typeface, Typeface.BOLD) }
        root.addView(status)
        root.addView(TextView(this).apply { text = getString(R.string.target, dev.name); textSize = 14f })
        fileView = TextView(this).apply { textSize = 14f; setPadding(0, pad / 2, 0, pad / 2) }
        root.addView(fileView)

        root.addView(row(
            button(R.string.btn_wake) { wake(true) },
            button(R.string.btn_sleep) { wake(false) },
            button(R.string.btn_mqtt, needsUsb = false) { mqttDialog() },
            button(R.string.btn_lang, needsUsb = false) { langDialog() },
        ))
        root.addView(row(
            button(R.string.btn_info) { run(getString(R.string.btn_info)) { it.info() } },
            button(R.string.btn_backup) { run(getString(R.string.btn_backup)) { it.backup(backupDir()) } },
            button(R.string.btn_reset) { run(getString(R.string.btn_reset)) { it.reset() } },
        ))
        root.addView(row(
            button(R.string.btn_pick, needsUsb = false) { pickHex() },
            button(R.string.btn_write) { confirmWrite() },
        ))
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(bar)
        logView = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 12f; setTextIsSelectable(true) }
        logScroll = ScrollView(this).apply { addView(logView) }
        root.addView(logScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        prefs.getString("hex", null)?.let { hexUri = Uri.parse(it) }
        showFile()

        val f = IntentFilter().apply {
            addAction(ACTION_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, f, RECEIVER_NOT_EXPORTED)
        else registerReceiver(usbReceiver, f)
        log(getString(R.string.hint_power))
        refreshDevice(ask = true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        refreshDevice(ask = true)                       // ST-Link podłączony przy otwartej aplikacji
    }

    override fun onDestroy() {
        unregisterReceiver(usbReceiver)
        worker.shutdown()
        super.onDestroy()
    }

    // ---- USB ----

    private fun refreshDevice(ask: Boolean = false) {
        val d = usbManager.deviceList.values.firstOrNull { StLink.isStLink(it) }
        stlink = null
        when {
            d == null -> status.setText(R.string.st_none)
            usbManager.hasPermission(d) -> { stlink = d; status.text = getString(R.string.st_ready, "%04X:%04X".format(d.vendorId, d.productId)) }
            else -> {
                status.setText(R.string.st_permission)
                if (ask) {
                    // FLAG_MUTABLE od API 31 (system dopisuje EXTRA_PERMISSION_GRANTED); niżej PendingIntent jest mutowalny domyślnie
                    val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                    val pi = PendingIntent.getBroadcast(this, 0, Intent(ACTION_PERMISSION).setPackage(packageName), flags)
                    usbManager.requestPermission(d, pi)
                }
            }
        }
        setBusy(false)
    }

    private fun run(title: String, op: (Flasher) -> Unit) {
        val d = stlink ?: return
        setBusy(true)
        log("— $title —")
        worker.execute {
            val t0 = System.currentTimeMillis()
            try {
                op(Flasher(usbManager, d, dev, ::log) { p -> runOnUiThread { bar.progress = p } })
                log(getString(R.string.done, (System.currentTimeMillis() - t0) / 1000.0))
            } catch (e: Exception) {
                Log.e(TAG, title, e)
                log("ERROR: ${e.message}")
            }
            runOnUiThread { setBusy(false) }
        }
    }

    private fun setBusy(busy: Boolean) {
        for (b in buttons) {
            val needsUsb = b.tag as Boolean
            b.isEnabled = !busy && (!needsUsb || stlink != null)
        }
        if (!busy) bar.progress = 0
    }

    // ---- plik .ihx ----

    private fun pickHex() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
        }, REQ_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || uri == null) return
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        hexUri = uri
        prefs.edit().putString("hex", uri.toString()).apply()
        showFile()
    }

    private fun fileName(uri: Uri): String = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "?"
    } catch (_: Exception) { uri.lastPathSegment ?: "?" }

    private fun showFile() {
        fileView.text = hexUri?.let { getString(R.string.file, fileName(it)) } ?: getString(R.string.file_none)
    }

    /** Plik czytany przy każdym wgraniu — po aktualizacji (np. Syncthing) idzie nowa wersja. */
    private fun loadHex(): HexImage {
        val uri = hexUri ?: throw IllegalStateException(getString(R.string.file_none))
        val text = contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            ?: throw IllegalStateException("cannot read ${fileName(uri)}")
        return IntelHex.parse(text, dev.flashStart, dev.flashSize)
    }

    private fun confirmWrite() {
        val img = try { loadHex() } catch (e: Exception) { log("ERROR: ${e.message}"); return }
        AlertDialog.Builder(this)
            .setTitle(R.string.btn_write)
            .setMessage(getString(R.string.confirm_write, fileName(hexUri!!), img.dataBytes, dev.name))
            .setPositiveButton(R.string.btn_write) { _, _ -> run(getString(R.string.btn_write)) { it.write(img) } }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun backupDir() = java.io.File(getExternalFilesDir(null), "backups")

    // ---- MQTT ----

    private fun wake(on: Boolean) {
        val host = prefs.getString("mqtt_host", "") ?: ""
        val name = prefs.getString("mqtt_device", "") ?: ""
        if (host.isEmpty() || name.isEmpty()) { mqttDialog(); return }
        val topic = "${prefs.getString("mqtt_base", "zigbee2mqtt")}/$name/set"
        val payload = """{"display_always_on":"${if (on) "ON" else "OFF"}"}"""
        log("MQTT → $topic $payload")
        worker.execute {
            try {
                val (h, p) = host.split(":").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 1883) }
                Mqtt.publish(h, p, prefs.getString("mqtt_user", "")!!, prefs.getString("mqtt_pass", "")!!, topic, payload)
                log(getString(if (on) R.string.wake_sent else R.string.sleep_sent))
            } catch (e: Exception) {
                log("MQTT ERROR: ${e.message}")
            }
        }
    }

    private fun mqttDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 16, 48, 0) }
        fun field(key: String, hint: Int, def: String = "", password: Boolean = false) = EditText(this).apply {
            setHint(hint)
            setText(prefs.getString(key, def))
            inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        else InputType.TYPE_CLASS_TEXT
            box.addView(this)
        }
        val host = field("mqtt_host", R.string.mqtt_host)
        val user = field("mqtt_user", R.string.mqtt_user)
        val pass = field("mqtt_pass", R.string.mqtt_pass, password = true)
        val base = field("mqtt_base", R.string.mqtt_base, "zigbee2mqtt")
        val device = field("mqtt_device", R.string.mqtt_device)
        AlertDialog.Builder(this)
            .setTitle(R.string.btn_mqtt)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.edit()
                    .putString("mqtt_host", host.text.toString().trim())
                    .putString("mqtt_user", user.text.toString())
                    .putString("mqtt_pass", pass.text.toString())
                    .putString("mqtt_base", base.text.toString().trim().ifEmpty { "zigbee2mqtt" })
                    .putString("mqtt_device", device.text.toString().trim())
                    .apply()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- język ----

    private fun langDialog() {
        val codes = arrayOf("", "en", "pl")
        val names = arrayOf(getString(R.string.lang_system), getString(R.string.lang_en), getString(R.string.lang_pl))
        val cur = codes.indexOf(prefs.getString("lang", "") ?: "").coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.lang_title)
            .setSingleChoiceItems(names, cur) { d, i ->
                d.dismiss()
                if (i != cur) { prefs.edit().putString("lang", codes[i]).apply(); recreate() }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- UI ----

    private fun button(label: Int, needsUsb: Boolean = true, onClick: () -> Unit) = Button(this).apply {
        setText(label)
        tag = needsUsb
        isAllCaps = false
        setOnClickListener { onClick() }
        buttons += this
    }

    private fun row(vararg views: Button) = LinearLayout(this).apply {
        for (v in views) addView(v, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
        runOnUiThread {
            logView.append(msg + "\n")
            logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    companion object {
        private const val TAG = "Stm8Flash"
        private const val REQ_PICK = 1
        private const val ACTION_PERMISSION = "pl.bartek.stm8flash.USB_PERMISSION"
    }
}
