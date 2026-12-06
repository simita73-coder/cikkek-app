"""A `npx cap add android` által létrehozott Android-projekt kiegészítése:
- engedélyek (minden fájl kezelése) és megosztás-fogadás az AndroidManifest.xml-ben,
- a saját natív plugin (SQLite több adatbázissal, linknyitás, megosztás) és a MainActivity bemásolása,
- v1.5: a Hír-Radar gyűjtő (Gyujto, GyujtoWorker) – függőségek: jsoup (HTML/RSS), WorkManager (háttérmunka);
  engedélyek: értesítés (Android 13+), akkumulátorkímélő alóli kivétel kérése,
- v1.6: a tartalomírás előtér-szolgáltatása (TartalomSzolgaltatas, „specialUse” típus) + ébrenléti zár;
  sima http:// címek engedélyezése (pl. a VEZESS forrás – az Android alapból tiltja),
- v1.6.2: a gyűjtés pontos időzítése: ébresztő-fogadó (GyujtoRiaszto) + engedélyek: pontos riasztás,
  indulás újraindítás után (az ébresztő visszaállításához),
- állandó aláírókulcs (így az új verzió a régire ráfrissíthető).
A GitHub Actions futtatja, a projekt gyökeréből: python3 scripts/patch_android.py
"""
import json
import pathlib
import re
import shutil
import sys

cfg = json.loads(pathlib.Path("capacitor.config.json").read_text(encoding="utf-8"))
app_id = cfg["appId"]
root = pathlib.Path("android")
if not root.is_dir():
    sys.exit("Nincs android mappa: előbb futtasd az `npx cap add android` parancsot.")

# 1) manifest: engedélyek, megosztás-fogadás
manifest = root / "app/src/main/AndroidManifest.xml"
text = manifest.read_text(encoding="utf-8")

perms = [
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.POST_NOTIFICATIONS",                    # v1.5: a gyűjtés értesítése
    "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",  # v1.5: háttérfutás kérése
    "android.permission.FOREGROUND_SERVICE",                    # v1.6: tartalomírás (előtér-szolgáltatás)
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",        # v1.6: Android 14+: a szolgáltatás típusa
    "android.permission.WAKE_LOCK",                             # v1.6: zárolt képernyővel is fusson
    "android.permission.RECEIVE_BOOT_COMPLETED",                # v1.6.2: újraindítás után az ébresztő vissza
    "android.permission.USE_EXACT_ALARM",                       # v1.6.2: pontos gyűjtési időpont (Android 13+)
    ("android.permission.SCHEDULE_EXACT_ALARM", 'android:maxSdkVersion="32" '),  # v1.6.2: ugyanez Android 12-n
]
def _perm(p):
    name, extra = (p, "") if isinstance(p, str) else p
    return name, f'    <uses-permission android:name="{name}" {extra}/>\n'
add = "".join(line for name, line in map(_perm, perms) if f'"{name}"' not in text)
if add:
    if "<application" not in text:
        sys.exit("A manifestben nincs <application> elem.")
    text = text.replace("<application", add + "    <application", 1)

# Megosztás-fogadás: a böngésző "Megosztás" menüjében megjelenik az app (szöveg/link)
share_filter = """            <intent-filter>
                <action android:name="android.intent.action.SEND" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="text/plain" />
            </intent-filter>
"""
if "android.intent.action.SEND" not in text:
    marker = "</activity>"
    if marker not in text:
        sys.exit("A manifestben nincs </activity>.")
    text = text.replace(marker, share_filter + "        " + marker, 1)

# FileProvider: az offline (MHTML) fájlok megnyitásához a böngészőnek content:// címet kell adni.
# A Capacitor sablonja általában már tartalmazza (${applicationId}.fileprovider + @xml/file_paths); ha nem, hozzáadjuk.
if "androidx.core.content.FileProvider" not in text:
    provider = """        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="${applicationId}.fileprovider"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data
                android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/file_paths" />
        </provider>
"""
    if "</application>" not in text:
        sys.exit("A manifestben nincs </application>.")
    text = text.replace("</application>", provider + "    </application>", 1)

# v1.6: sima http:// címek (pl. http://www.vezess.hu/rss/) – az Android 9+ alapból tiltja
m = re.search(r"<application\b[^>]*>", text, re.S)
if not m:
    sys.exit("A manifestben nincs <application> elem.")
if "usesCleartextTraffic" not in m.group(0):
    text = text[:m.start()] + m.group(0).replace("<application", '<application android:usesCleartextTraffic="true"', 1) + text[m.end():]

# v1.6: a tartalomírás előtér-szolgáltatása (Android 14+: a típusát meg kell adni)
if "TartalomSzolgaltatas" not in text:
    service = f"""        <service
            android:name="{app_id}.TartalomSzolgaltatas"
            android:exported="false"
            android:foregroundServiceType="specialUse">
            <property
                android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
                android:value="Hírcikkek AI-összefoglalóinak készítése a felhasználó kérésére" />
        </service>
"""
    text = text.replace("</application>", service + "    </application>", 1)

# v1.11: a gyűjtő kör előtér-szolgáltatása (az ébresztő indítja – a WorkManager-munkát a gyártói energiakezelés visszatarthatja)
if "GyujtoSzolgaltatas" not in text:
    service = f"""        <service
            android:name="{app_id}.GyujtoSzolgaltatas"
            android:exported="false"
            android:foregroundServiceType="specialUse">
            <property
                android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
                android:value="A felhasználó által beállított, időzített hírcsatorna-letöltés (néhány perc)" />
        </service>
"""
    text = text.replace("</application>", service + "    </application>", 1)

# v1.8: a Triage előtér-szolgáltatása (profil, AI-javaslatok, megjegyzések)
if "TriageSzolgaltatas" not in text:
    service = f"""        <service
            android:name="{app_id}.TriageSzolgaltatas"
            android:exported="false"
            android:foregroundServiceType="specialUse">
            <property
                android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
                android:value="Hírcikkek AI-besorolása a felhasználó döntései alapján, a felhasználó kérésére" />
        </service>
"""
    text = text.replace("</application>", service + "    </application>", 1)

# v1.6.2: a gyűjtés ébresztőjének fogadója (és újraindítás / app-frissítés / óraállítás után az újraütemezés)
if "GyujtoRiaszto" not in text:
    receiver = f"""        <receiver
            android:name="{app_id}.GyujtoRiaszto"
            android:exported="false">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
                <action android:name="android.intent.action.TIME_SET" />
                <action android:name="android.intent.action.TIMEZONE_CHANGED" />
                <action android:name="android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" />
            </intent-filter>
        </receiver>
"""
    text = text.replace("</application>", receiver + "    </application>", 1)

manifest.write_text(text, encoding="utf-8")
print("Manifest rendben.")

# a FileProvider-útvonalak: a teljes külső tárhely (/storage/emulated/0) legyen elérhető
xml_dir = root / "app/src/main/res/xml"
xml_dir.mkdir(parents=True, exist_ok=True)
paths_xml = xml_dir / "file_paths.xml"
if not paths_xml.exists() or not re.search(r'<external-path[^>]*path="\."', paths_xml.read_text(encoding="utf-8")):
    paths_xml.write_text("""<?xml version="1.0" encoding="utf-8"?>
<paths xmlns:android="http://schemas.android.com/apk/res/android">
    <external-path name="ck_external" path="." />
    <cache-path name="ck_cache" path="." />
</paths>
""", encoding="utf-8")
print("FileProvider rendben.")

# 2) fájlok a csomagnak megfelelő mappába
pkg_dir = root / "app/src/main/java" / pathlib.Path(*app_id.split("."))
pkg_dir.mkdir(parents=True, exist_ok=True)
for src in sorted(pathlib.Path("android-extra").glob("*.java")):   # CikkPlugin, MainActivity, Gyujto, GyujtoWorker, Tartalom …
    (pkg_dir / src.name).write_text(src.read_text(encoding="utf-8").replace("__PACKAGE__", app_id), encoding="utf-8")
    print("Bemásolva:", pkg_dir / src.name)

# 3) állandó aláírókulcs
shutil.copyfile("android-extra/debug.keystore", root / "app/debug.keystore")
gradle = root / "app/build.gradle"
g = gradle.read_text(encoding="utf-8")
if "debug.keystore" not in g:
    g += """

// Állandó debug aláírás (a patch_android.py adta hozzá)
android {
    signingConfigs {
        debug {
            storeFile file('debug.keystore')
            storePassword 'android'
            keyAlias 'androiddebugkey'
            keyPassword 'android'
        }
    }
}
"""
    gradle.write_text(g, encoding="utf-8")
print("Aláírókulcs beállítva.")

# 4) v1.5: a gyűjtő függőségei (jsoup: RSS/HTML-feldolgozás · WorkManager: háttérmunka)
g = gradle.read_text(encoding="utf-8")
if "org.jsoup:jsoup" not in g:
    g += """

// A Hír-Radar gyűjtő függőségei (a patch_android.py adta hozzá)
dependencies {
    implementation 'org.jsoup:jsoup:1.15.3'
    implementation 'androidx.work:work-runtime:2.9.1'
}
"""
    gradle.write_text(g, encoding="utf-8")
print("Gyűjtő-függőségek rendben.")
