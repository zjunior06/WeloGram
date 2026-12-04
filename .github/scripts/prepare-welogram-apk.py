import base64
import binascii
import json
import os
import re
from pathlib import Path


required_secrets = (
    "TELEGRAM_API_ID",
    "TELEGRAM_API_HASH",
    "GOOGLE_SERVICES_JSON",
    "RELEASE_KEYSTORE_BASE64",
    "RELEASE_STORE_PASSWORD",
    "RELEASE_KEY_ALIAS",
    "RELEASE_KEY_PASSWORD",
)
missing = [name for name in required_secrets if not os.environ.get(name)]
if missing:
    raise SystemExit("Missing GitHub Actions secrets: " + ", ".join(missing))

api_id = os.environ["TELEGRAM_API_ID"].strip()
api_hash = os.environ["TELEGRAM_API_HASH"].strip()
if not re.fullmatch(r"[1-9][0-9]{0,9}", api_id) or int(api_id) > 2_147_483_647:
    raise SystemExit("TELEGRAM_API_ID must be a positive Java int")
if not re.fullmatch(r"[0-9a-fA-F]{32}", api_hash):
    raise SystemExit("TELEGRAM_API_HASH must contain 32 hexadecimal characters")

firebase = os.environ["GOOGLE_SERVICES_JSON"]
try:
    clients = json.loads(firebase)["client"]
    packages = {
        client["client_info"]["android_client_info"]["package_name"]
        for client in clients
    }
except (ValueError, KeyError, TypeError):
    raise SystemExit("GOOGLE_SERVICES_JSON must contain a Firebase Android configuration") from None
if "com.welogram.app" not in packages:
    raise SystemExit("GOOGLE_SERVICES_JSON must include the Android package com.welogram.app")

try:
    keystore = base64.b64decode(
        "".join(os.environ["RELEASE_KEYSTORE_BASE64"].split()), validate=True
    )
except (ValueError, binascii.Error):
    raise SystemExit("RELEASE_KEYSTORE_BASE64 must contain a base64-encoded keystore") from None
if not keystore:
    raise SystemExit("The decoded release keystore is empty")

build_vars = Path("TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java")
source = build_vars.read_text(encoding="utf-8")
for pattern, replacement in (
    (r"public static int APP_ID = \d+;", f"public static int APP_ID = {api_id};"),
    (r'public static String APP_HASH = "[^"]*";', f'public static String APP_HASH = "{api_hash}";'),
    (r"public static boolean CHECK_UPDATES = true;", "public static boolean CHECK_UPDATES = false;"),
):
    source, count = re.subn(pattern, replacement, source)
    if count != 1:
        raise SystemExit("BuildVars.java changed upstream. Review the distribution configuration.")

manifest = Path("TMessagesProj/config/release/AndroidManifest_standalone.xml")
manifest_source = manifest.read_text(encoding="utf-8")
app_label = 'android:label="@string/AppName"'
if manifest_source.count(app_label) != 1:
    raise SystemExit("Standalone manifest changed upstream. Review the WeloGram app label.")

upstream_icon = "@mipmap/ic_launcher_sa"
if manifest_source.count(upstream_icon + '"') != 2:
    raise SystemExit("Standalone manifest changed upstream. Review the WeloGram launcher icon.")

upstream_theme = 'android:theme="@style/Theme.TMessages.Start"'
if manifest_source.count(upstream_theme) != 1:
    raise SystemExit("Standalone manifest changed upstream. Review the Welogram startup theme.")

manifest_source = manifest_source.replace(app_label, 'android:label="@string/WeloGramName"')
manifest_source = manifest_source.replace(upstream_theme, 'android:theme="@style/Theme.WeloGram.Start"')
app_merge_override = 'tools:replace="android:supportsRtl"'
if manifest_source.count(app_merge_override) != 1:
    raise SystemExit("Standalone application manifest merge rules changed upstream.")
manifest_source = manifest_source.replace(app_merge_override, 'tools:replace="android:supportsRtl,android:theme"')
manifest_source = manifest_source.replace(upstream_icon + '"', '@mipmap/welogram_launcher"')
for upstream_variant, welogram_variant in (
    ('@mipmap/icon_6_launcher_sa"', '@mipmap/welogram_launcher_lavender"'),
    ('@mipmap/icon_4_launcher_sa"', '@mipmap/welogram_launcher_mint"'),
    ('@mipmap/icon_3_launcher_sa"', '@mipmap/welogram_launcher_rose"'),
    ('@mipmap/icon_5_launcher_sa"', '@mipmap/welogram_launcher_ocean"'),
    ('@mipmap/icon_2_launcher_sa"', '@mipmap/welogram_launcher_night"'),
):
    if manifest_source.count(upstream_variant) != 2:
        raise SystemExit("An alternate launcher icon changed upstream. Review the Welogram icon aliases.")
    manifest_source = manifest_source.replace(upstream_variant, welogram_variant)
manifest_source, alias_count = re.subn(
    r"(<activity-alias\b[\s\S]*?</activity-alias>)",
    lambda match: match[1].replace(
        "</activity-alias>",
        '<meta-data android:name="android.app.shortcuts" android:resource="@xml/shortcuts" />\n        </activity-alias>',
    ),
    manifest_source,
)
if alias_count != 5:
    raise SystemExit("Standalone launcher aliases changed upstream.")

shortcuts_path = Path("TMessagesProj/src/main/res/xml/shortcuts.xml")
shortcuts = shortcuts_path.read_text(encoding="utf-8")
welcome_shortcuts = Path("welogram/launcher-shortcuts.xml").read_text(encoding="utf-8")
start_tag = '<shortcuts xmlns:android="http://schemas.android.com/apk/res/android">'
if shortcuts.count(start_tag) != 1:
    raise SystemExit("Standalone shortcuts resource changed upstream.")
start, end = welcome_shortcuts.index("<shortcut "), welcome_shortcuts.rindex("</shortcuts>")
shortcuts_path.write_text(shortcuts.replace(start_tag, start_tag + "\n    " + welcome_shortcuts[start:end]), encoding="utf-8")
manifest.write_text(manifest_source, encoding="utf-8")
build_vars.write_text(source, encoding="utf-8")
Path("TMessagesProj_AppStandalone/google-services.json").write_text(firebase, encoding="utf-8")
Path("TMessagesProj/config/release.keystore").write_bytes(keystore)

library_manifest = Path("TMessagesProj/src/main/AndroidManifest.xml")
library_source = library_manifest.read_text(encoding="utf-8")
launch_block = re.search(r'<activity\s+android:name="org\.telegram\.ui\.LaunchActivity"[\s\S]*?</activity>', library_source)
if launch_block is None:
    raise SystemExit("The Android login callback could not be added to LaunchActivity.")
callback = """            <intent-filter android:autoVerify="true">
                <action android:name="android.intent.action.VIEW" />
                <category android:name="android.intent.category.DEFAULT" />
                <category android:name="android.intent.category.BROWSABLE" />
                <data android:scheme="https" android:host="app2397386013-login.tg.dev" android:path="/tglogin" />
            </intent-filter>
"""
launch_activity = launch_block.group()
if launch_activity.count(upstream_theme) != 1:
    raise SystemExit("LaunchActivity theme changed upstream. Review the WeloGram startup theme.")
launch_activity = launch_activity.replace(upstream_theme, 'android:theme="@style/Theme.WeloGram.Start"')
launch_activity = launch_activity.replace("</activity>", callback.lstrip() + "        </activity>", 1)
library_source = library_source[:launch_block.start()] + launch_activity + library_source[launch_block.end():]
library_manifest.write_text(library_source, encoding="utf-8")
