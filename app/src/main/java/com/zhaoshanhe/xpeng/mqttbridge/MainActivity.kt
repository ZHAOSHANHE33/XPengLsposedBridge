package com.zhaoshanhe.xpeng.mqttbridge

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * 模块控制面板：状态一览、调试日志开关、一键打开小鹏友。
 * 不显示密码等敏感字段，只看是否已捕获及 uid / 有效期。
 */
class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var debugCheck: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Color.rgb(0xF6, 0xF0, 0xEA))
        }
        val title = TextView(this).apply {
            text = "小鹏 MQTT 旁听桥"
            textSize = 22f
            setTextColor(Color.rgb(0x2A, 0x26, 0x22))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        statusView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.rgb(0x4A, 0x42, 0x38))
            setPadding(0, pad, 0, pad)
        }
        debugCheck = CheckBox(this).apply {
            text = "启用调试日志（默认关闭）"
            isChecked = BridgePrefs.isDebugLog(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                BridgePrefs.setDebugLog(this@MainActivity, checked)
            }
        }
        val openCompanion = Button(this).apply {
            text = "打开小鹏友（旁听版）"
            setOnClickListener { launchPackage("com.logiconsole.xpcarinfo") }
        }
        val openOfficial = Button(this).apply {
            text = "打开小鹏官方 App"
            setOnClickListener { launchPackage("com.xiaopeng.mycarinfo") }
        }
        val refresh = Button(this).apply {
            text = "刷新状态"
            setOnClickListener { refreshStatus() }
        }
        root.addView(title)
        root.addView(statusView)
        root.addView(debugCheck)
        root.addView(openCompanion)
        root.addView(openOfficial)
        root.addView(refresh)
        setContentView(root)
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        debugCheck.isChecked = BridgePrefs.isDebugLog(this)
        refreshStatus()
    }

    private fun refreshStatus() {
        val raw = readCredentialJson()
        if (raw == null) {
            statusView.text = "状态：尚未捕获凭据\n\n请在 LSPosed 中启用本模块并勾选「小鹏汽车」，然后重启一次官方 App 并登录、刷新车况。"
            return
        }
        val info = runCatching {
            val o = JSONObject(raw)
            val uid = o.optString("clientId").split(":").getOrElse(2) { "?" }
            val expire = o.optLong("expireTime", 0L)
            val expireText = if (expire > 0) {
                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                    .format(java.util.Date(expire))
            } else "由官方 App 会话决定"
            "状态：已捕获凭据 ✅\nuid：$uid\n凭据有效期上限：$expireText\n\n凭据会自动随官方 App 重签更新，无需手动操作。"
        }.getOrDefault("状态：凭据文件异常，请重启官方 App 重试")
        statusView.text = info
    }

    private fun readCredentialJson(): String? = runCatching {
        val cursor = contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME}=?",
            arrayOf("mqtt-owner.json"),
            null,
        )
        cursor?.use { c ->
            if (!c.moveToFirst()) return null
            val uri = android.net.Uri.withAppendedPath(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0).toString(),
            )
            contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
        }
    }.getOrNull()

    private fun launchPackage(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            statusView.text = "未找到 $pkg，请先安装。"
            return
        }
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { statusView.text = "启动失败：${it.message}" }
    }
}
