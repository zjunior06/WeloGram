package org.telegram.ui;

import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.login.TelegramLogin;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;

import kotlin.Unit;

public final class WelogramSocialSession {
    private static final String LOGIN_LOG_TAG = "WeloGramFeedLogin";
    private static final String CLIENT_ID = "9277705333";
    private static final String LOGIN_HOST = "app2397386013-login.tg.dev";
    private static final String CONVEX = "https://curious-magpie-309.convex.cloud";
    static final int MAX_MEDIA_BYTES = 18 * 1024 * 1024;
    private static final String MEDIA_ENDPOINT = "https://curious-magpie-309.convex.site/feed/media";
    private static final long LOGIN_TTL_MS = 10 * 60 * 1000L;
    private static final Map<Long, Session> sessions = new HashMap<>();
    private static PendingLogin pending;

    interface Result {
        void complete(JSONObject response);
    }

    enum LoginStatus {
        SUCCESS, NO_ACCOUNT, AUTHORIZATION_FAILED, SESSION_EXPIRED, VALIDATION_FAILED, ACCOUNT_MISMATCH
    }

    interface LoginResult {
        void complete(LoginStatus status);
    }

    private WelogramSocialSession() {}

    static void login(Context context, int account, LoginResult result) {
        long id = UserConfig.getInstance(account).getClientUserId();
        if (id <= 0) {
            result.complete(LoginStatus.NO_ACCOUNT);
            return;
        }
        pending = new PendingLogin(id, result);
        TelegramLogin.init(CLIENT_ID, "https://" + LOGIN_HOST + "/tglogin", Collections.singletonList("profile"));
        try {
            TelegramLogin.startLogin(context);
        } catch (RuntimeException ignored) {
            pending = null;
            result.complete(LoginStatus.AUTHORIZATION_FAILED);
        }
    }

    private static boolean isLoginReturn(Uri uri) {
        return uri != null && "https".equals(uri.getScheme()) && LOGIN_HOST.equals(uri.getHost())
                && "/tglogin".equals(uri.getPath()) && uri.getPort() == -1 && uri.getUserInfo() == null;
    }

    public static boolean handleInAppBrowserReturn(Context context, Uri uri) {
        if (pending == null || !"com.welogram.app".equals(context.getPackageName()) || !isLoginReturn(uri)) {
            return false;
        }
        String code = uri.getQueryParameter("code");
        String error = uri.getQueryParameter("error");
        if ((code == null || code.isEmpty()) && (error == null || error.isEmpty())) return false;
        return handleCallback(uri);
    }

    static boolean handleCallback(Uri uri) {
        if (!isLoginReturn(uri)) return false;
        PendingLogin login = pending;
        pending = null;
        if (login == null) return true;
        if (SystemClock.elapsedRealtime() - login.startedAt > LOGIN_TTL_MS) {
            login.result.complete(LoginStatus.SESSION_EXPIRED);
            return true;
        }
        try {
            TelegramLogin.handleLoginResponse(uri, data -> {
                authenticate(login, data.getIdToken());
                return Unit.INSTANCE;
            }, error -> {
                login.result.complete(LoginStatus.AUTHORIZATION_FAILED);
                return Unit.INSTANCE;
            });
        } catch (RuntimeException ignored) {
            login.result.complete(LoginStatus.AUTHORIZATION_FAILED);
        }
        return true;
    }

    private static JSONObject parseLoginToken(String token) throws JSONException {
        if (token == null || !token.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Expected a compact JWT");
        }
        String[] segments = token.split("\\.", -1);
        int flags = Base64.URL_SAFE | Base64.NO_WRAP;
        new JSONObject(new String(Base64.decode(segments[0], flags), StandardCharsets.UTF_8));
        Base64.decode(segments[2], flags);
        return new JSONObject(new String(Base64.decode(segments[1], flags), StandardCharsets.UTF_8));
    }

    private static void authenticate(PendingLogin login, String token) {
        Utilities.externalNetworkQueue.postRunnable(() -> {
            JSONObject claims;
            try {
                claims = parseLoginToken(token);
            } catch (IllegalArgumentException | JSONException error) {
                Log.w(LOGIN_LOG_TAG, "Telegram returned a malformed login token");
                AndroidUtilities.runOnUIThread(() -> login.result.complete(LoginStatus.AUTHORIZATION_FAILED));
                return;
            }

            Session session = null;
            LoginStatus outcome = LoginStatus.VALIDATION_FAILED;
            try {
                JSONObject response = request(token, false, "social:viewer", new JSONObject());
                JSONObject author = response.optJSONObject("value");
                if ("success".equals(response.optString("status")) && author != null) {
                    long expires = claims.getLong("exp");
                    // Convex has already verified this token before returning the viewer.
                    String telegramId = author.optString("telegramId", claims.optString("id", ""));
                    if (expires <= System.currentTimeMillis() / 1000) {
                        outcome = LoginStatus.SESSION_EXPIRED;
                    } else if (telegramId.matches("[1-9][0-9]{0,18}")) {
                        if (Long.toString(login.userId).equals(telegramId)) {
                            session = new Session(token, expires);
                            outcome = LoginStatus.SUCCESS;
                        } else {
                            outcome = LoginStatus.ACCOUNT_MISMATCH;
                        }
                    }
                }
                if (outcome == LoginStatus.VALIDATION_FAILED) {
                    if ("TELEGRAM_LOGIN_REQUIRED".equals(response.optString("errorData"))) {
                        Log.w(LOGIN_LOG_TAG, "Convex viewer has no accepted Telegram identity");
                    } else if (!"success".equals(response.optString("status"))) {
                        Log.w(LOGIN_LOG_TAG, "Convex viewer returned an application error");
                    } else {
                        Log.w(LOGIN_LOG_TAG, "Convex viewer or token claims could not be validated");
                    }
                }
            } catch (Exception error) {
                Log.w(LOGIN_LOG_TAG, "Feed login validation failed: " + error.getClass().getSimpleName());
            }
            Session validated = session;
            LoginStatus result = outcome;
            AndroidUtilities.runOnUIThread(() -> {
                if (validated != null) {
                    sessions.put(login.userId, validated);
                }
                login.result.complete(result);
            });
        });
    }

    static boolean isSignedIn(int account) {
        long userId = UserConfig.getInstance(account).getClientUserId();
        Session session = sessions.get(userId);
        if (session != null && session.expires > System.currentTimeMillis() / 1000 + 5) {
            return true;
        }
        sessions.remove(userId);
        return false;
    }

    static void call(int account, boolean mutation, String path, JSONObject args, Result result) {
        boolean signedIn = isSignedIn(account);
        if (mutation && !signedIn) {
            result.complete(null);
            return;
        }
        String token = signedIn ? sessions.get(UserConfig.getInstance(account).getClientUserId()).token : null;
        Utilities.externalNetworkQueue.postRunnable(() -> {
            JSONObject response = null;
            try {
                response = request(token, mutation, path, args);
            } catch (Exception ignored) {
                // The caller displays an error and may retry.
            }
            JSONObject value = response;
            AndroidUtilities.runOnUIThread(() -> result.complete(value));
        });
    }

    static void upload(Context context, int account, Uri uri, String type, String caption, Result result) {
        if (!isSignedIn(account)) {
            result.complete(null);
            return;
        }
        String token = sessions.get(UserConfig.getInstance(account).getClientUserId()).token;
        Utilities.externalNetworkQueue.postRunnable(() -> {
            JSONObject response = null;
            try {
                response = uploadMedia(context, uri, type, caption, token);
            } catch (Exception ignored) {
                // Report the failure through the composer.
            }
            JSONObject value = response;
            AndroidUtilities.runOnUIThread(() -> result.complete(value));
        });
    }

    private static JSONObject uploadMedia(Context context, Uri uri, String type, String caption, String token) throws Exception {
        File local = File.createTempFile("feed-media-", ".upload", context.getCacheDir());
        try {
            try (InputStream source = context.getContentResolver().openInputStream(uri);
                 OutputStream sink = new FileOutputStream(local)) {
                if (source == null) throw new IOException("Attachment is unavailable");
                byte[] buffer = new byte[16384];
                int total = 0;
                int count;
                while ((count = source.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_MEDIA_BYTES) throw new IOException("Attachment exceeds the size limit");
                    sink.write(buffer, 0, count);
                }
                if (total == 0) throw new IOException("Attachment is empty");
            }
            return sendMedia(local, type, caption, token);
        } finally {
            // This file only stages the upload from the selected document.
            local.delete();
        }
    }

    private static JSONObject sendMedia(File local, String type, String caption, String token) throws Exception {
        byte[] captionBytes = caption.getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection connection = (HttpsURLConnection) new URL(MEDIA_ENDPOINT).openConnection();
        connection.setRequestMethod("POST");
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(60000);
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode((int) local.length() + 4 + captionBytes.length);
        connection.setRequestProperty("Content-Type", type);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        try {
            try (InputStream file = new FileInputStream(local);
                 DataOutputStream output = new DataOutputStream(connection.getOutputStream())) {
                output.writeInt(captionBytes.length);
                output.write(captionBytes);
                byte[] buffer = new byte[16384];
                int count;
                while ((count = file.read(buffer)) != -1) output.write(buffer, 0, count);
            }
            if (connection.getResponseCode() != 200) throw new IOException("Attachment upload failed");
            try (InputStream source = connection.getInputStream();
                 ByteArrayOutputStream response = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1024];
                int count;
                while ((count = source.read(buffer)) != -1) {
                    if (response.size() + count > 8192) throw new IOException("Invalid upload response");
                    response.write(buffer, 0, count);
                }
                return new JSONObject(new String(response.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static JSONObject request(String token, boolean mutation, String path, JSONObject args) throws Exception {
        URL endpoint = new URL(CONVEX + (mutation ? "/api/mutation" : "/api/query"));
        HttpsURLConnection connection = (HttpsURLConnection) endpoint.openConnection();
        connection.setRequestMethod("POST");
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        if (token != null) {
            connection.setRequestProperty("Authorization", "Bearer " + token);
        }
        try {
            JSONObject payload = new JSONObject().put("path", path).put("args", args).put("format", "json");
            try (OutputStream sink = connection.getOutputStream()) {
                sink.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            int httpStatus = connection.getResponseCode();
            if (httpStatus != 200) {
                if ("social:viewer".equals(path)) {
                    Log.w(LOGIN_LOG_TAG, "Convex viewer returned HTTP " + httpStatus);
                    if (httpStatus == HttpsURLConnection.HTTP_UNAUTHORIZED) {
                        logViewerAuthError(connection);
                    }
                }
                throw new IOException("Convex request failed");
            }
            try (InputStream source = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = source.read(buffer)) >= 0) {
                    if (output.size() + count > 1024 * 1024) {
                        throw new IOException("Convex response is too large");
                    }
                    output.write(buffer, 0, count);
                }
                return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void logViewerAuthError(HttpsURLConnection connection) {
        try (InputStream source = connection.getErrorStream()) {
            if (source == null) {
                Log.w(LOGIN_LOG_TAG, "Convex returned no authentication error details");
                return;
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int count;
            while ((count = source.read(buffer)) != -1) {
                if (output.size() + count > 4096) {
                    Log.w(LOGIN_LOG_TAG, "Convex authentication error response exceeded the size limit");
                    return;
                }
                output.write(buffer, 0, count);
            }
            JSONObject error = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
            String code = error.optString("code");
            String message = error.optString("message").toLowerCase(java.util.Locale.ROOT);
            String reason = "unclassified";
            if (message.contains("could not parse") || message.contains("malformed")) {
                reason = "malformed token";
            } else if (message.contains("no auth provider") || message.contains("noauthproviderfound")) {
                reason = "no matching auth provider";
            } else if (message.contains("expired")) {
                reason = "expired token";
            } else if (message.contains("audience")) {
                reason = "audience validation failed";
            } else if (message.contains("issuer")) {
                reason = "issuer validation failed";
            } else if (message.contains("signature") || message.contains("jwks") || message.contains("algorithm")) {
                reason = "signature, signing key, or algorithm validation failed";
            }
            switch (code) {
                case "InvalidAuthHeader":
                case "NoAuthProviderFound":
                case "Unauthenticated":
                case "InvalidAuthToken":
                    Log.w(LOGIN_LOG_TAG, "Convex authentication error: " + code + " (" + reason + ")");
                    break;
                default:
                    Log.w(LOGIN_LOG_TAG, "Convex authentication error: " + reason);
            }
        } catch (Exception error) {
            Log.w(LOGIN_LOG_TAG, "Convex authentication error details unavailable: " + error.getClass().getSimpleName());
        }
    }

    private static final class PendingLogin {
        final long userId;
        final LoginResult result;
        final long startedAt = SystemClock.elapsedRealtime();

        PendingLogin(long userId, LoginResult result) {
            this.userId = userId;
            this.result = result;
        }
    }

    private static final class Session {
        final String token;
        final long expires;

        Session(String token, long expires) {
            this.token = token;
            this.expires = expires;
        }
    }
}
