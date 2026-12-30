"""发版前自检：确认 Kotlin 类与关键 Hook 逻辑真的编译进了 classes.dex，避免空壳/旧逻辑 APK 流出。"""
import sys
import zipfile

apk = sys.argv[1]
with zipfile.ZipFile(apk) as z:
    dex = z.read('classes.dex')
    init = z.read('assets/xposed_init').decode('utf-8').strip()
    assert b'com/zhaoshanhe/xpeng/mqttbridge/HookEntry' in dex, 'HookEntry missing from classes.dex'
    assert b'com/zhaoshanhe/xpeng/mqttbridge/MqttBridgeProvider' in dex, 'Provider missing'
    assert b'com/zhaoshanhe/xpeng/mqttbridge/CredentialStore' in dex, 'CredentialStore missing'
    assert b'com/zhaoshanhe/xpeng/mqttbridge/MainActivity' in dex, 'MainActivity missing'
    # 延迟挂载（加固壳兼容）必须存在：没有它就还是旧版「handleLoadPackage 找不到类」的行为
    assert b'callApplicationOnCreate' in dex, 'delayed hook (callApplicationOnCreate) missing — stale build?'
    # 跨进程通道关键字
    assert b'xpeng-bridge-status-' in dex, 'status file writer missing'
    assert b'com.logiconsole.xpcarinfo.action.MQTT_CREDENTIAL' in dex, 'companion broadcast missing'
    assert b'onMqttPayload' in dex, 'MQTT payload (VIN) capture missing — stale build?'
    assert b'hookMqttMessage' in dex, 'MqttMessage hook missing — stale build?'
    assert b'hookJsonObject' not in dex, 'dead hookJsonObject still present'
    assert init == 'com.zhaoshanhe.xpeng.mqttbridge.HookEntry', f'unexpected xposed_init: {init}'
    print(f'APK verified: classes.dex = {len(dex)} bytes, entry = {init}')
