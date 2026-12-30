"""发版前自检：确认 Kotlin 类真的编译进了 classes.dex，避免空壳 APK 流出。"""
import sys
import zipfile

apk = sys.argv[1]
with zipfile.ZipFile(apk) as z:
    dex = z.read('classes.dex')
    init = z.read('assets/xposed_init').decode('utf-8').strip()
    assert b'com/zhaoshanhe/xpeng/mqttbridge/HookEntry' in dex, 'HookEntry missing from classes.dex'
    assert b'com/zhaoshanhe/xpeng/mqttbridge/MqttBridgeProvider' in dex, 'Provider missing'
    assert b'com/zhaoshanhe/xpeng/mqttbridge/CredentialStore' in dex, 'CredentialStore missing'
    assert init == 'com.zhaoshanhe.xpeng.mqttbridge.HookEntry', f'unexpected xposed_init: {init}'
    print(f'APK verified: classes.dex = {len(dex)} bytes, entry = {init}')
