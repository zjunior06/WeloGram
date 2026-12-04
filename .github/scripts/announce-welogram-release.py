import html
import json
import os
import re
import urllib.error
import urllib.request


def build_post(build, apk, latest, notes):
    description = notes.strip() or "Nova versão do Welogram disponível."
    if len(description) > 3000:
        description = description[:2997].rstrip() + "…"
    return "\n".join((
        f"<b>Welogram · Build #{html.escape(build)}</b>",
        html.escape(description),
        f'📥 <a href="{html.escape(apk, quote=True)}">Baixar APK ARM64</a>'
        f' · 🔄 <a href="{html.escape(latest, quote=True)}">Buscar atualizações</a>',
        "💬 Encontrou um problema? Conte nos comentários.",
    ))


def main():
    channel = os.environ["TELEGRAM_UPDATES_CHANNEL"].strip()
    token = os.environ["TELEGRAM_UPDATES_BOT_TOKEN"].strip()
    if not re.fullmatch(r"@[A-Za-z0-9_]{5,32}", channel):
        raise SystemExit("TELEGRAM_UPDATES_CHANNEL must be the public @username of the channel.")
    if not re.fullmatch(r"[0-9]+:[A-Za-z0-9_-]+", token):
        raise SystemExit("Configure the TELEGRAM_UPDATES_BOT_TOKEN Actions secret.")

    build = os.environ["GITHUB_RUN_NUMBER"]
    repository = os.environ["GITHUB_REPOSITORY"]
    release_name = "welogram-latest"
    asset_name = f"WeloGram-arm64-v8a-{build}.apk"
    latest = f"https://github.com/{repository}/releases/latest"
    apk = f"https://github.com/{repository}/releases/download/{release_name}/{asset_name}"
    request = urllib.request.Request(
        f"https://api.github.com/repos/{repository}/releases/tags/{release_name}",
        headers={"Accept": "application/vnd.github+json", "User-Agent": "Welogram-release-workflow"},
    )
    with urllib.request.urlopen(request, timeout=20) as response:
        release = json.load(response)
    marker = rf"<!-- welogram-update:{re.escape(build)}:[0-9]+:[a-f0-9]{{64}} -->\s*\Z"
    if release.get("draft") or release.get("prerelease") or not re.search(marker, release.get("body") or ""):
        print("This run is not the published release. No announcement sent.")
        return
    if not any(asset.get("name") == asset_name and asset.get("state") == "uploaded"
               and asset.get("browser_download_url") == apk for asset in release["assets"]):
        raise SystemExit("The published APK is missing. No announcement sent.")

    post = build_post(build, apk, latest, os.environ.get("RELEASE_NOTES", ""))
    request = urllib.request.Request(
        f"https://api.telegram.org/bot{token}/sendMessage",
        data=json.dumps({
            "chat_id": channel,
            "text": post,
            "parse_mode": "HTML",
            "link_preview_options": {"is_disabled": True},
        }).encode(),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=25) as response:
            result = json.load(response)
    except urllib.error.HTTPError as error:
        raise SystemExit(f"Telegram rejected the post (HTTP {error.code}). Check the bot and channel permissions.") from None
    except (urllib.error.URLError, TimeoutError, ValueError):
        raise SystemExit("Could not confirm that Telegram accepted the post. Check the channel before retrying.") from None
    if not result.get("ok"):
        raise SystemExit("Telegram did not accept the channel post.")
    print("Posted the update to the Telegram channel.")


if __name__ == "__main__":
    main()
