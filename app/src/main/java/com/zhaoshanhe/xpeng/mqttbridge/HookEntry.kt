package com.zhaoshanhe.xpeng.mqttbridge

import android.content.Context
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * LSPosed 入口：只挂小鹏官方 App，纯旁路观察，不改动任何返回值。
 *
 * Hook 点一：OkHttp `ResponseBody.string()`
 *   覆盖 `createMqttAccount/app` 响应，一次拿到 clientId / username / password /
 *   serverSsl / expireTime，以及车辆列表响应里的 vin。
 *
 * Hook 点二：Eclipse Paho `MqttConnectOptions.setUserName / setPassword`
 *   官方 App 的 HTTP 栈若被加固混淆，仍能从 MQTT 连接参数兜底拿到用户名密码。
 */
class HookEntry : IXposedHookLoadPackage {

    companion object {
        private const val TARGET = "com.xiaopeng.mycarinfo"
        private const val TAG = "XPengMqttBridge"
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != TARGET) return
        val cl = lpparam.classLoader
        runCatching { bindContext(cl) }
        runCatching { hookOkHttp(cl) }
            .onFailure { de.robv.android.xposed.XposedBridge.log("$TAG hookOkHttp failed: $it") }
        runCatching { hookPaho(cl) }
            .onFailure { de.robv.android.xposed.XposedBridge.log("$TAG hookPaho failed: $it") }
        runCatching { hookJsonObject() }
            .onFailure { de.robv.android.xposed.XposedBridge.log("$TAG hookJsonObject failed: $it") }
        if (CredentialStore.debugEnabled()) {
            de.robv.android.xposed.XposedBridge.log("$TAG installed for $TARGET")
        }
    }

    private fun bindContext(cl: ClassLoader) {
        val at = XposedHelpers.findClass("android.app.ActivityThread", cl)
        val app = XposedHelpers.callStaticMethod(at, "currentApplication") as? Context
        if (app != null) CredentialStore.bindContext(app, cl)
    }

    private fun hookOkHttp(cl: ClassLoader) {
        val body = XposedHelpers.findClassIfExists("okhttp3.ResponseBody", cl) ?: return
        XposedHelpers.findAndHookMethod(body, "string", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val text = param.result as? String ?: return
                CredentialStore.onHttpBody(text)
            }
        })
        if (CredentialStore.debugEnabled()) {
            de.robv.android.xposed.XposedBridge.log("$TAG hooked okhttp3.ResponseBody.string")
        }
    }

    /** 兜底：官方 App 解析 JSON 必经过 JSONObject(String)，不依赖 HTTP 库是否混淆。 */
    private fun hookJsonObject() {
        XposedHelpers.findAndHookMethod(
            org.json.JSONObject::class.java, "<init>", String::class.java,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val obj = param.thisObject as? org.json.JSONObject ?: return
                    if (!obj.has("clientId") && !obj.has("vehicles")) return
                    CredentialStore.onJsonObject(obj)
                }
            },
        )
        if (CredentialStore.debugEnabled()) {
            de.robv.android.xposed.XposedBridge.log("$TAG hooked JSONObject(String)")
        }
    }

    private fun hookPaho(cl: ClassLoader) {
        val opts = XposedHelpers.findClassIfExists(
            "org.eclipse.paho.client.mqttv3.MqttConnectOptions", cl,
        ) ?: return
        XposedHelpers.findAndHookMethod(
            opts, "setUserName", String::class.java, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    (param.args[0] as? String)?.let { CredentialStore.onPahoUser(it) }
                }
            },
        )
        XposedHelpers.findAndHookMethod(
            opts, "setPassword", CharArray::class.java, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    (param.args[0] as? CharArray)?.concatToString()?.let {
                        CredentialStore.onPahoPassword(it)
                    }
                }
            },
        )
        if (CredentialStore.debugEnabled()) {
            de.robv.android.xposed.XposedBridge.log("$TAG hooked Paho MqttConnectOptions")
        }
    }
}
