package org.telegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

final class WelogramUpdater {
    private static final String PACKAGE = "com.welogram.app";
    private static final String RELEASE = "https://api.github.com/repos/zjunior06/WeloGram/releases/tags/welogram-latest";
    private static final String DOWNLOAD = "https://github.com/zjunior06/WeloGram/releases/download/welogram-latest/";
    private static final long MAX_APK_BYTES = 256L * 1024 * 1024;
    private static final long DOWNLOAD_RETENTION_MS = 12L * 60 * 60 * 1000;
    private static final Pattern METADATA = Pattern.compile(
            "<!-- welogram-update:([1-9][0-9]*):([1-9][0-9]*):([a-f0-9]{64}) -->\\s*\\z");

    private static boolean busy;
    private final BaseFragment fragment;

    WelogramUpdater(BaseFragment fragment) {
        this.fragment = fragment;
    }

    void check() {
        Activity activity = fragment.getParentActivity();
        if (busy || activity == null || !PACKAGE.equals(activity.getPackageName())) {
            return;
        }
        busy = true;
        AlertDialog progress = showProgress(R.string.WeloGramUpdateChecking);
        Utilities.externalNetworkQueue.postRunnable(() -> {
            Update update = null;
            boolean failed = false;
            try {
                update = findUpdate(activity);
            } catch (Exception error) {
                FileLog.e(error);
                failed = true;
            }
            Update available = update;
            boolean error = failed;
            AndroidUtilities.runOnUIThread(() -> {
                busy = false;
                if (progress != null) {
                    progress.dismiss();
                }
                if (!canShow()) {
                    return;
                }
                if (available != null) {
                    showAvailable(available);
                } else {
                    showMessage(error ? R.string.WeloGramUpdateCheckFailed : R.string.WeloGramUpdateCurrent);
                }
            });
        });
    }

    private void showAvailable(Update update) {
        Activity activity = fragment.getParentActivity();
        if (activity == null) {
            return;
        }
        String details = activity.getString(R.string.WeloGramUpdateDetails,
                update.build, update.bytes / (1024d * 1024d));
        if (!update.notes.isEmpty()) {
            details += "\n\n" + update.notes;
        }
        fragment.showDialog(new AlertDialog.Builder(activity, fragment.getResourceProvider())
                .setTitle(activity.getString(R.string.WeloGramUpdateAvailable))
                .setMessage(details)
                .setNegativeButton(activity.getString(android.R.string.cancel), null)
                .setPositiveButton(activity.getString(R.string.WeloGramUpdateDownload), (dialog, which) ->
                        AndroidUtilities.runOnUIThread(() -> download(update)))
                .create());
    }

    private void download(Update update) {
        Activity activity = fragment.getParentActivity();
        if (busy || activity == null) {
            return;
        }
        busy = true;
        AlertDialog progress = showProgress(R.string.WeloGramUpdateDownloading);
        Utilities.externalNetworkQueue.postRunnable(() -> {
            File result = null;
            try {
                result = downloadAndVerify(activity, update);
            } catch (Exception error) {
                FileLog.e(error);
            }
            File apk = result;
            AndroidUtilities.runOnUIThread(() -> {
                busy = false;
                progress.dismiss();
                if (!canShow()) {
                    return;
                }
                if (apk == null) {
                    showMessage(R.string.WeloGramUpdateDownloadFailed);
                    return;
                }
                try {
                    Intent install = new Intent(Intent.ACTION_VIEW);
                    install.setDataAndType(FileProvider.getUriForFile(activity, PACKAGE + ".provider", apk),
                            "application/vnd.android.package-archive");
                    install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    activity.startActivity(install);
                } catch (RuntimeException error) {
                    FileLog.e(error);
                    showMessage(R.string.WeloGramUpdateInstallFailed);
                }
            });
        });
    }

    private boolean canShow() {
        return !fragment.isFinished && fragment.getParentActivity() != null && !ApplicationLoader.mainInterfacePaused;
    }

    private AlertDialog showProgress(int text) {
        Activity activity = fragment.getParentActivity();
        AlertDialog progress = new AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER);
        progress.setMessage(activity.getString(text));
        progress.setCancelable(false);
        fragment.showDialog(progress);
        return progress;
    }

    private void showMessage(int text) {
        Activity activity = fragment.getParentActivity();
        if (activity != null) {
            fragment.showDialog(new AlertDialog.Builder(activity, fragment.getResourceProvider())
                    .setMessage(activity.getString(text))
                    .setPositiveButton(activity.getString(android.R.string.ok), null)
                    .create());
        }
    }

    private static Update findUpdate(Context context) throws Exception {
        HttpsURLConnection connection = connect(RELEASE, true);
        JSONObject release;
        try (InputStream input = connection.getInputStream()) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > 1024 * 1024) {
                    throw new IOException("Update response is too large");
                }
                output.write(buffer, 0, count);
            }
            release = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            connection.disconnect();
        }
        String notes = release.optString("body");
        Matcher metadata = METADATA.matcher(notes);
        if (!"welogram-latest".equals(release.optString("tag_name")) || release.optBoolean("draft")
                || release.optBoolean("prerelease") || !metadata.find()) {
            throw new IOException("Missing update metadata");
        }
        long version = Long.parseLong(metadata.group(2));
        if (version <= versionCode(context.getPackageManager().getPackageInfo(PACKAGE, 0))) {
            return null;
        }
        String name = "WeloGram-arm64-v8a-" + metadata.group(1) + ".apk";
        JSONArray assets = release.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            long size = asset.optLong("size");
            if (name.equals(asset.optString("name")) && "uploaded".equals(asset.optString("state"))
                    && (DOWNLOAD + name).equals(asset.optString("browser_download_url"))
                    && size > 0 && size <= MAX_APK_BYTES) {
                String checksum = metadata.group(3);
                String assetDigest = asset.optString("digest", "");
                if (!assetDigest.isEmpty() && !("sha256:" + checksum).equals(assetDigest)) {
                    throw new IOException("Update asset metadata does not match");
                }
                String changes = notes.substring(0, metadata.start()).trim();
                int notesStart = changes.indexOf("\n\n");
                changes = notesStart < 0 ? "" : changes.substring(notesStart + 2).trim();
                return new Update(metadata.group(1), version, checksum, name, size, changes);
            }
        }
        throw new IOException("Update APK is missing");
    }

    private static File downloadAndVerify(Context context, Update update) throws Exception {
        File directory = new File(context.getCacheDir(), "welogram-updates");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Could not create update directory");
        }
        File[] oldFiles = directory.listFiles();
        if (oldFiles != null) {
            for (File old : oldFiles) {
                if (old.lastModified() < System.currentTimeMillis() - DOWNLOAD_RETENTION_MS) {
                    old.delete();
                }
            }
        }
        File apk = File.createTempFile("update-", ".apk", directory);
        boolean verified = false;
        try {
            HttpsURLConnection connection = connect(DOWNLOAD + update.name, false);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long copied = 0;
            try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(apk)) {
                byte[] buffer = new byte[32 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    copied += count;
                    if (copied > update.bytes) {
                        throw new IOException("Update APK exceeds the expected size");
                    }
                    digest.update(buffer, 0, count);
                    output.write(buffer, 0, count);
                }
            } finally {
                connection.disconnect();
            }
            if (copied != update.bytes || !update.sha256.equals(hex(digest.digest()))) {
                throw new IOException("Update checksum does not match");
            }

            PackageManager manager = context.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
            PackageInfo current = manager.getPackageInfo(PACKAGE, flags);
            PackageInfo candidate = manager.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            if (candidate == null || !PACKAGE.equals(candidate.packageName) || versionCode(candidate) != update.version
                    || versionCode(candidate) <= versionCode(current) || !sameSigner(current, candidate)) {
                throw new IOException("Update package, version or signer does not match");
            }
            verified = true;
            return apk;
        } finally {
            if (!verified) {
                apk.delete();
            }
        }
    }

    private static HttpsURLConnection connect(String address, boolean metadata) throws IOException {
        URL url = new URL(address);
        for (int i = 0; i < 5; i++) {
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null
                    || !(metadata ? "api.github.com".equals(host) :
                    "github.com".equals(host) || "release-assets.githubusercontent.com".equals(host)
                            || "objects.githubusercontent.com".equals(host))) {
                throw new IOException("Unexpected update URL");
            }
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(metadata ? 10000 : 30000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "Welogram-Android");
            int status = connection.getResponseCode();
            if (status == 200) {
                return connection;
            }
            String location = connection.getHeaderField("Location");
            connection.disconnect();
            if (status < 300 || status >= 400 || location == null) {
                throw new IOException("Update request failed with HTTP " + status);
            }
            url = new URL(url, location);
        }
        throw new IOException("Too many update redirects");
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static boolean sameSigner(PackageInfo first, PackageInfo second) {
        if (Build.VERSION.SDK_INT >= 28) {
            return first.signingInfo != null && second.signingInfo != null
                    && Arrays.equals(first.signingInfo.getApkContentsSigners(), second.signingInfo.getApkContentsSigners());
        }
        return first.signatures != null && Arrays.equals(first.signatures, second.signatures);
    }

    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder(bytes.length * 2);
        for (byte item : bytes) {
            value.append(String.format(Locale.ROOT, "%02x", item & 0xff));
        }
        return value.toString();
    }

    private static final class Update {
        final String build;
        final long version;
        final String sha256;
        final String name;
        final long bytes;
        final String notes;

        Update(String build, long version, String sha256, String name, long bytes, String notes) {
            this.build = build;
            this.version = version;
            this.sha256 = sha256;
            this.name = name;
            this.bytes = bytes;
            this.notes = notes;
        }
    }
}
