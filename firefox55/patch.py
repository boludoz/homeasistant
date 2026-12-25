"""Convierte el Firefox 55.0.2 desarmado con apktool en la app Casa."""
import os, re, sys
src, icon = sys.argv[1], sys.argv[2]
G = src + '/smali/org/mozilla/gecko/'

def edit(path, *subs):
    s = open(path, encoding='utf-8').read()
    for pat, rep in subs:
        s, n = re.subn(pat, rep, s, count=1, flags=re.S)
        assert n == 1, (path, pat)
    open(path, 'w', encoding='utf-8').write(s)

# Nombre de paquete propio: convive con un Firefox ya instalado
for root, _, files in os.walk(src):
    if '/original' in root or '/assets' in root: continue
    for f in files:
        if not f.endswith(('.smali', '.xml', '.txt')): continue
        p = os.path.join(root, f)
        s = open(p, encoding='utf-8').read()
        if 'org.mozilla.firefox' in s:
            open(p, 'w', encoding='utf-8').write(s.replace('org.mozilla.firefox', 'com.casa.kiosk'))

edit(src + '/AndroidManifest.xml',
     (r' android:sharedUserId="[^"]*"', ''),
     (r' android:label="@string/moz_app_displayname"', ' android:label="Casa"'),
     (r'(<application [^>]*)android:icon="@drawable/icon"', r'\1android:icon="@drawable/casa"'),
     (r'(<activity-alias android:label=")Firefox(" android:name="\.App"[^>]*)>.*?</activity-alias>', r'\1Casa\2/>'),
     (r'</application>', '''    <activity android:name="com.casa.kiosk.KioskActivity" android:exported="true" android:label="Casa"
            android:launchMode="singleTask" android:theme="@android:style/Theme.Holo.NoActionBar.Fullscreen"
            android:configChanges="keyboard|keyboardHidden|navigation|orientation|screenSize|smallestScreenSize|screenLayout|uiMode">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.HOME"/>
                <category android:name="android.intent.category.DEFAULT"/>
            </intent-filter>
        </activity>
    </application>'''))
os.makedirs(src + '/res/drawable-mdpi', exist_ok=True)
open(src + '/res/drawable-mdpi/casa.png', 'wb').write(open(icon, 'rb').read())

edit(G + 'GeckoApplication.smali', (r'(\.method public onCreate\(\)V\s+\.locals \d+\s+\.prologue)',
     r'\1\n    invoke-static {p0}, Lcom/casa/kiosk/Kiosk;->init(Landroid/app/Application;)V\n'))
# Sin barra de direcciones: su altura es siempre cero
edit(G + 'BrowserApp.smali', (r'(\.method public refreshToolbarHeight\(\)V.*?ViewGroup;->getHeight\(\)I\s+move-result v0)',
     r'\1\n    const/4 v0, 0x0'))
# Es una versión modificada: no enviar telemetría a Mozilla
edit(G + 'telemetry/TelemetryUploadService.smali', (r'(\.method public static isUploadEnabledByAppConfig\(Landroid/content/Context;\)Z\s+\.locals \d+)',
     r'\1\n    const/4 v0, 0x0\n    return v0'))
edit(src + '/apktool.yml', (r'versionCode: \d+', 'versionCode: 8'), (r'versionName: [\d.]+', 'versionName: 2.5'))

# El panel siempre se dibuja como pestaña visible: Firefox limita a 1 cuadro por segundo
# (y frena los temporizadores) lo que considera en segundo plano.
import zipfile
omni = src + '/assets/omni.ja'
PREFS = '''
pref("layout.throttled_frame_rate", 60);
pref("dom.min_background_timeout_value", 1000);
'''
KEEP = '''
var CasaKeepActive = setInterval(function() {
  try {
    let tab = BrowserApp.selectedTab;
    if (tab && !tab.getActive()) { Cu.reportError("Casa: pestaña inactiva, la reactivo"); tab.setActive(true); }
  } catch (e) { Cu.reportError("Casa: " + e); }
}, 2000);
'''
with zipfile.ZipFile(omni) as z, zipfile.ZipFile(omni + '.new', 'w') as out:
    done = 0
    for i in z.infolist():
        data = z.read(i)
        extra = {'defaults/pref/mobile.js': PREFS, 'chrome/chrome/content/browser.js': KEEP}.get(i.filename)
        if extra: data += extra.encode(); done += 1
        n = zipfile.ZipInfo(i.filename, (2010, 1, 1, 0, 0, 0)); n.compress_type = i.compress_type
        out.writestr(n, data)
    assert done == 2
os.replace(omni + '.new', omni)
