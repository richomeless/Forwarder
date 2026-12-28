package com.richomeless.forwarder

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.view.Gravity
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.autofill.AutofillValue
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val night get() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun color(dark: Int, light: Int) = getColor(if (night) dark else light)

    // Same Material You palette as Connector
    private val bg get() = color(android.R.color.system_neutral1_900, android.R.color.system_neutral1_10)
    private val cCard get() = color(android.R.color.system_neutral2_800, android.R.color.system_accent2_100)
    private val cText get() = color(android.R.color.system_neutral1_100, android.R.color.system_neutral1_900)
    private val cSub get() = color(android.R.color.system_neutral2_300, android.R.color.system_neutral2_700)
    private val primary get() = color(android.R.color.system_accent1_200, android.R.color.system_accent1_600)
    private val onPrimary get() = color(android.R.color.system_accent1_900, android.R.color.system_accent1_0)
    private val tonal get() = color(android.R.color.system_accent2_700, android.R.color.system_accent2_200)
    private val onTonal get() = color(android.R.color.system_accent2_100, android.R.color.system_accent2_900)

    private lateinit var status: StatusText
    private lateinit var toggle: Button
    private lateinit var grant: Button
    private lateinit var battery: Button
    private lateinit var pause: Button
    private lateinit var user: EditText
    private lateinit var pass: EditText
    private lateinit var to: EmailChips
    private lateinit var to2: EmailChips
    private lateinit var logText: TypeLog
    private val watcher = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "log") runOnUiThread { refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(bg)
        if (android.os.Build.VERSION.SDK_INT < 35) window.statusBarColor = bg
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(root)
            setOnApplyWindowInsetsListener { _, insets ->
                val b = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
                root.setPadding(dp(20) + b.left, dp(28) + b.top, dp(20) + b.right, dp(24) + maxOf(b.bottom, ime))
                insets
            }
            // Hide the status bar once content scrolls under it.
            setOnScrollChangeListener { _, _, y, _, _ ->
                if (android.os.Build.VERSION.SDK_INT < 35) return@setOnScrollChangeListener
                val c = window.insetsController
                if (y > dp(24)) c?.hide(WindowInsets.Type.statusBars()) else c?.show(WindowInsets.Type.statusBars())
            }
        }

        root.addView(LogoView(this).apply {
            colorA = color(android.R.color.system_accent1_300, android.R.color.system_accent1_600)
            colorB = color(android.R.color.system_accent3_300, android.R.color.system_accent3_600)
            pulseColor = if (night) 0xFFFFFFFF.toInt() else 0xFF1B1B1F.toInt()
            contentDescription = "Forwarder"
        })
        root.addView(label("SMS  →  your other device via email", 15f, cSub))

        val statusCard = card(root)
        status = StatusText(this).apply {
            textSize = 17f
            setTextColor(cText)
            setPadding(0, dp(4), 0, dp(4))
        }
        statusCard.addView(status)
        grant = button(statusCard, "Allow permissions", tonal, onTonal) {
            requestPermissions(Extra.PERMS, 1)
        }
        battery = button(statusCard, "Disable battery optimization", tonal, onTonal) { askBattery() }
        // Unused apps get paused and lose their permissions after a few months.
        pause = button(statusCard, "Keep active when unused", tonal, onTonal) {
            try {
                startActivityForResult(
                    Intent(Intent.ACTION_AUTO_REVOKE_PERMISSIONS, Uri.parse("package:$packageName")), 2
                )
            } catch (e: Exception) {
                Forward.log(this, "✗ Unused-app setting: ${e.message}")
            }
        }
        toggle = button(root, "", primary, onPrimary) {
            if (Forward.prefs(this).getBoolean("enabled", false) && allowed()) Extra.confirmStop(this) { toggle() }
            else toggle()
        }

        val mail = card(root)
        mail.addView(label("Email", 15f, cText))
        user = field(mail, "Your Gmail (sender)", "user", InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        pass = field(mail, "Gmail App Password", "pass", InputType.TYPE_TEXT_VARIATION_PASSWORD, autofill = false)
        to = EmailChips(this, "to", cText, cSub, tonal, onTonal, primary)
        mail.addView(to)
        to2 = EmailChips(this, "to2", cText, cSub, tonal, onTonal, primary)
        mail.addView(to2)
        mail.addView(Switch(this).apply {
            text = "Add arrival date and time"
            textSize = 15f
            setTextColor(cText)
            thumbTintList = ColorStateList.valueOf(primary)
            trackTintList = ColorStateList.valueOf(tonal)
            isChecked = Forward.prefs(this@MainActivity).getBoolean("stamp", true)
            setOnCheckedChangeListener { _, on -> Forward.prefs(this@MainActivity).edit().putBoolean("stamp", on).apply() }
        }, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(8) })
        button(mail, "Get an App Password ↗", tonal, onTonal) {
            open("https://myaccount.google.com/apppasswords")
        }
        button(mail, "Save and send a test", primary, onPrimary) {
            if (save()) {
                Extra.test(this)
                Toast.makeText(this, "Test queued", Toast.LENGTH_SHORT).show()
            }
        }

        val logCard = card(root)
        logCard.addView(label("Activity", 15f, cText))
        logText = TypeLog(this, primary).apply {
            textSize = 12f
            setTextColor(cSub)
            setPadding(0, dp(4), 0, dp(4))
            typeface = android.graphics.Typeface.MONOSPACE
        }
        logCard.addView(logText)

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        root.addView(UpdateButton(this, tonal, onTonal, primary, onPrimary),
            LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) })
        button(root, "GitHub · richomeless ↗", tonal, onTonal) { open("https://github.com/richomeless") }
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        root.addView(label("Forwarder v$version  ·  © $year richomeless", 12.5f, cSub).apply {
            gravity = Gravity.CENTER
        })
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.END
            addView(BugView(this@MainActivity).apply {
                tint = cSub
                contentDescription = "Copy logs"
                isClickable = true
                background = RippleDrawable(
                    ColorStateList.valueOf((cSub and 0x00FFFFFF) or 0x33000000), null,
                    GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) }
                )
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                setOnClickListener {
                    wiggle()
                    Haptics.blip(this@MainActivity)
                    bugChirp()
                    getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Forwarder log", fullLog()))
                    Toast.makeText(this@MainActivity, "Logs copied", Toast.LENGTH_SHORT).show()
                }
            })
        })

        setContentView(scroll)
        if (savedInstanceState == null && allowed() && !batteryExempt()) askBattery()
        if (!night) window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
        )
    }

    override fun onResume() {
        super.onResume()
        Forward.prefs(this).registerOnSharedPreferenceChangeListener(watcher)
        Extra.resume(this)
        refresh()
    }

    override fun onPause() {
        Forward.prefs(this).unregisterOnSharedPreferenceChangeListener(watcher)
        super.onPause()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        // Refused or blocked (sideloaded apps): open the app's settings page.
        if (results.firstOrNull() == PackageManager.PERMISSION_DENIED) {
            Toast.makeText(this, "Allow SMS in app settings (⋮ → Allow restricted settings)", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        Forward.log(this, "SMS permission: ${if (allowed()) "granted" else "denied"}")
        if (allowed() && !batteryExempt()) askBattery()
        refresh()
    }

    private fun batteryExempt() =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun askBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            Forward.log(this, "✗ Battery popup: ${e.message}")
        }
    }

    /** Safe to share: no message text, password, addresses or full numbers. */
    private fun fullLog(): String {
        val p = Forward.prefs(this)
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        val head = "Forwarder $version | Android SDK ${android.os.Build.VERSION.SDK_INT} | ${android.os.Build.MODEL}\n" +
            "enabled=${p.getBoolean("enabled", false)} sms=${allowed()} batteryExempt=${batteryExempt()} keptActive=${packageManager.isAutoRevokeWhitelisted} " +
            "recipients=${Mail.recipients(p.getString("to", "")!!)?.size ?: 0}\n\n"
        val crash = p.getString("crash", "")!!
        return Mail.redact(head + p.getString("log", "")!!.ifEmpty { "(no log yet)" } +
            if (crash.isEmpty()) "" else "\n\nLast crash:\n$crash")
    }

    /** A tiny two-note bug chirp, synthesized so no audio asset is needed. */
    private fun bugChirp() {
        Thread {
            try {
                val rate = 44100
                val frames = (rate * 0.22).toInt()
                val buf = ShortArray(frames)
                var phase = 0.0
                for (i in 0 until frames) {
                    val t = i.toDouble() / rate
                    val (freq, amp) = when {
                        t < 0.09 -> (1600 + 900 * (t / 0.09)) to kotlin.math.sin(Math.PI * t / 0.09)
                        t < 0.11 -> 0.0 to 0.0
                        else -> (2100 + 900 * ((t - 0.11) / 0.11)) to
                            kotlin.math.sin(Math.PI * (t - 0.11) / 0.11)
                    }
                    phase += 2 * Math.PI * freq / rate
                    buf[i] = (kotlin.math.sin(phase) * amp * 0.25 * Short.MAX_VALUE).toInt().toShort()
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(buf.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(buf, 0, buf.size)
                track.play()
                Thread.sleep(350)
                track.release()
            } catch (_: Throwable) {
            }
        }.start()
    }

    private fun allowed() = checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    private fun save(): Boolean {
        val list = Mail.recipients(to.text.toString())
        val from = Mail.recipients(user.text.toString())
        val list2 = Mail.recipients(to2.text.toString())
        val secret = pass.text.toString().replace(" ", "")
        if (from?.size != 1 || secret.isEmpty() || list == null || list2 == null || list.size + list2.size == 0) {
            Toast.makeText(this, "Check the emails and the App Password", Toast.LENGTH_LONG).show()
            return false
        }
        Forward.prefs(this).edit()
            .putString("user", from[0]).putString("pass", secret).putString("to", list.joinToString("\n")).putString("to2", list2.joinToString("\n")).apply()
        return true
    }

    private fun toggle() {
        val p = Forward.prefs(this)
        val on = !p.getBoolean("enabled", false)
        if (on && !allowed()) {
            Toast.makeText(this, "Allow SMS access first", Toast.LENGTH_SHORT).show()
            return
        }
        if (on && !save()) return
        p.edit().putBoolean("enabled", on).putLong("since", System.currentTimeMillis()).apply()
        Forward.log(this, "Forwarding ${if (on) "started" else "stopped"}")
        refresh()
    }

    private fun refresh() {
        val on = Forward.prefs(this).getBoolean("enabled", false) && allowed()
        status.show(on)
        grant.visibility = if (Extra.granted(this)) View.GONE else View.VISIBLE
        to.hint = Extra.hint(this, 0)
        to2.hint = Extra.hint(this, 1)
        val only = Extra.onlySlot(this)
        to.showField(only != 1)
        to2.showField(only != 0)
        battery.visibility = if (batteryExempt()) View.GONE else View.VISIBLE
        pause.visibility = if (packageManager.isAutoRevokeWhitelisted) View.GONE else View.VISIBLE
        toggle.text = if (on) "Stop forwarding" else "Start forwarding"
        logText.feed(Forward.prefs(this).getString("log", "")!!.lines().filter { it.isNotEmpty() }.take(20))
    }

    private fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun label(s: String, size: Float, c: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(c)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun card(parent: LinearLayout) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(18))
        background = GradientDrawable().apply { cornerRadius = dp(28).toFloat(); setColor(cCard) }
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    }

    private fun button(parent: LinearLayout, s: String, fill: Int, fg: Int, onClick: () -> Unit) =
        Button(this).apply {
            text = s
            isAllCaps = false
            textSize = 16f
            setTextColor(fg)
            stateListAnimator = null
            val shape = GradientDrawable().apply { cornerRadius = dp(28).toFloat(); setColor(fill) }
            background = RippleDrawable(ColorStateList.valueOf((fg and 0x00FFFFFF) or 0x33000000), shape, null)
            setOnClickListener { onClick() }
            parent.addView(this, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(12) })
        }

    private fun field(
        parent: LinearLayout, hintText: String, key: String, type: Int, autofill: Boolean = true
    ) = SmoothEditText(this, autofill, primary).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_TEXT or type
        textSize = 15f
        setTextColor(cText)
        setHintTextColor(cSub)
        setText(Forward.prefs(this@MainActivity).getString(key, ""))
        if (key == "pass") hideAsPassword()
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
}
