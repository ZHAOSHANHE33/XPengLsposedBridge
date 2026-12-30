package com.zhaoshanhe.xpeng.mqttbridge

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import de.robv.android.xposed.XposedBridge
import org.json.JSONObject

/**
 * 凭据归集与去重发布。两条互补来源：
 *  1. OkHttp 响应体里的 `createMqttAccount/app` JSON（字段最全，含 expireTime / serverSsl）；
 *  2. Paho `MqttConnectOptions.setUserName/setPassword`（壳混淆 HTTP 栈时的兜底）。
 *
 * 纯旁路观察：绝不修改官方 App 的返回值、参数或调用顺序。
 */
object CredentialStore {

    private const val TAG = "XPengMqttBridge"
    private const val BROKER = "iot-app.xiaopeng.com:8883"

    private var appContext: Context? = null
    private var hostClassLoader: ClassLoader? = null
    private var lastPublished: String = ""
    private var lastVin: String = ""
    private var userName: String = ""
    private var password: String = ""

    /** 仅当模块界面打开调试日志开关时才写 LSPosed 日志；默认静默。 */
    fun debugEnabled(): Boolean = appContext?.let { BridgePrefs.isDebugLog(it) } ?: false

    private fun dbg(msg: String) {
        if (debugEnabled()) XposedBridge.log("$TAG $msg")
    }

    fun bindContext(context: Context, cl: ClassLoader? = null) {
        appContext = context.applicationContext
        if (cl != null) hostClassLoader = cl
    }

    /** handleLoadPackage 时 Application 尚未创建，第一次拿到凭据时再补一次绑定。 */
    private fun ensureContext(): Context? {
        if (appContext != null) return appContext
        val cl = hostClassLoader ?: return null
        return runCatching {
            val at = Class.forName("android.app.ActivityThread", false, cl)
            val app = at.getDeclaredMethod("currentApplication").invoke(null) as? Context
            if (app != null) bindContext(app, cl)
            app
        }.getOrNull()
    }

    /** 在 HTTP 响应里发现了 MQTT 凭据 JSON（可能包在 code/data 里）。 */
    fun onHttpBody(body: String) {
        if (body.length > 500_000) return
        // 顺手记下车辆列表里的 VIN，供旁听模式跳过 myVehicles 请求。
        if (body.contains("\"vehicles\"") && body.contains("\"vin\"")) {
            runCatching { extractFirstVin(body) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { lastVin = it }
        }
        if (!body.contains("xmart:app:") || !body.contains("serverSsl")) return
        dbg("http body matched mqtt account, len=${body.length}")
        runCatching {
            val obj = findMqttAccount(JSONObject(body)) ?: return
            onJsonObject(obj)
        }.onFailure { dbg("http parse failed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    /** JSONObject 构造兜底：即使 HTTP 栈被加固混淆，也能在解析处截到凭据。 */
    fun onJsonObject(obj: JSONObject) {
        if (obj.has("vehicles")) {
            runCatching { extractFirstVin(obj) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { lastVin = it }
        }
        val account = findMqttAccount(obj) ?: return
        val clientId = account.optString("clientId")
        val user = account.optString("username").ifBlank { clientId }
        val pass = account.optString("password")
        if (!clientId.startsWith("xmart:app:") || pass.isBlank()) return
        userName = user
        password = pass
        val server = account.optString("serverSsl").ifBlank { BROKER }
        val expire = account.optLong("expireTime", 0L)
        publish(clientId, user, pass, server, expire)
    }

    /** Paho 连接参数兜底：clientId 即 username，格式为 xmart:app:<uid>:<deviceId>。 */
    fun onPahoUser(user: String) {
        if (!user.startsWith("xmart:app:")) return
        userName = user
        if (password.isNotBlank()) publish(user, user, password, BROKER, 0L)
    }

    fun onPahoPassword(pass: String) {
        if (pass.isBlank()) return
        password = pass
        if (userName.startsWith("xmart:app:")) publish(userName, userName, pass, BROKER, 0L)
    }

    private fun publish(
        clientId: String,
        user: String,
        pass: String,
        server: String,
        expire: Long,
    ) {
        val json = JSONObject().apply {
            put("clientId", clientId)
            put("username", user)
            put("password", pass)
            put("serverSsl", server)
            if (expire > 0) put("expireTime", expire)
            if (lastVin.isNotBlank()) put("vin", lastVin)
        }.toString()
        if (json == lastPublished) return
        lastPublished = json
        val ctx = ensureContext() ?: run {
            dbg("publish skipped: no host context")
            return
        }
        // 直接写公共 Download（MediaStore），不依赖跨 App 启动本模块 Provider：
        // ColorOS 的 OplusAppStartupManager 会拦截第三方经 ContentProvider 拉起模块进程。
        runCatching {
            writeDownload(ctx, json)
            dbg("credential published to Download/mqtt-owner.json")
        }.onFailure { dbg("publish failed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun findMqttAccount(obj: JSONObject): JSONObject? {
        if (obj.has("clientId") && obj.has("password") && obj.has("serverSsl")) return obj
        val keys = obj.keys()
        while (keys.hasNext()) {
            val child = obj.optJSONObject(keys.next()) ?: continue
            val hit = findMqttAccount(child)
            if (hit != null) return hit
        }
        return null
    }

    private fun extractFirstVin(body: String): String = extractFirstVin(JSONObject(body))

    private fun extractFirstVin(root: JSONObject): String {
        val vehicles = root.optJSONArray("vehicles")
            ?: root.optJSONObject("data")?.optJSONArray("vehicles")
            ?: return ""
        for (i in 0 until vehicles.length()) {
            val vin = vehicles.optJSONObject(i)?.optString("vin") ?: continue
            if (vin.length >= 17) return vin
        }
        return ""
    }

    private fun writeDownload(ctx: Context, json: String) {
        val resolver = ctx.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        // 先查同名条目复用，避免凭据刷新时在 Download 里堆积一堆 (1)(2)(3)。
        val existing = resolver.query(
            collection,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME}=?",
            arrayOf("mqtt-owner.json"),
            null,
        )?.use { c ->
            if (c.moveToFirst()) Uri.withAppendedPath(collection, c.getLong(0).toString()) else null
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "mqtt-owner.json")
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = existing ?: resolver.insert(collection, values) ?: return
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    }
}
