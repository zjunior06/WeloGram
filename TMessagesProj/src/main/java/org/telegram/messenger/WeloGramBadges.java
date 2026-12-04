package org.telegram.messenger;

import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;

/** The WeloGram-only verification registry. Public methods run on the UI thread. */
public final class WeloGramBadges {
    public static final long REFRESH_INTERVAL_MS = 120_000;
    private static final long MAX_CACHE_AGE_MS = 900_000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final String URL = "https://raw.githubusercontent.com/zjunior06/WeloGram/master/welogram/verified.json";

    private static final ArrayList<Runnable> listeners = new ArrayList<>();
    private static Map<String, String> badges = new HashMap<>();
    private static long nextAttempt;
    private static long validUntil;
    private static boolean loading;

    private WeloGramBadges() {
    }

    public static boolean isEnabled() {
        return "com.welogram.app".equals(ApplicationLoader.applicationContext.getPackageName());
    }

    public static String getDescription(String type, long id) {
        if (SystemClock.elapsedRealtime() >= validUntil) {
            return null;
        }
        return badges.get(type + ":" + id);
    }

    public static void refresh(Runnable listener) {
        long now = SystemClock.elapsedRealtime();
        if (loading) {
            if (!listeners.contains(listener)) {
                listeners.add(listener);
            }
            return;
        }
        if (now < nextAttempt) {
            return;
        }

        nextAttempt = now + REFRESH_INTERVAL_MS;
        listeners.add(listener);
        loading = true;
        Utilities.externalNetworkQueue.postRunnable(() -> {
            Map<String, String> result = fetch();
            AndroidUtilities.runOnUIThread(() -> {
                if (result != null) {
                    badges = result;
                    validUntil = SystemClock.elapsedRealtime() + MAX_CACHE_AGE_MS;
                }
                loading = false;
                ArrayList<Runnable> callbacks = new ArrayList<>(listeners);
                listeners.clear();
                for (Runnable callback : callbacks) {
                    callback.run();
                }
            });
        });
    }

    public static void removeRefreshListener(Runnable listener) {
        listeners.remove(listener);
    }

    private static Map<String, String> fetch() {
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) new URL(URL).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json");
            if (connection.getResponseCode() != HttpsURLConnection.HTTP_OK) {
                return null;
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > MAX_RESPONSE_BYTES) {
                        return null;
                    }
                    output.write(buffer, 0, count);
                }
                return parse(new String(output.toByteArray(), StandardCharsets.UTF_8));
            }
        } catch (IOException | JSONException e) {
            FileLog.e(e);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    static Map<String, String> parse(String source) throws JSONException {
        JSONObject registry = new JSONObject(source);
        if (registry.getInt("version") != 1) {
            throw new JSONException("Unsupported verification registry version");
        }
        Map<String, String> result = new HashMap<>();
        for (String type : new String[]{"user", "chat", "channel"}) {
            JSONObject entries = registry.getJSONObject(type);
            Iterator<String> ids = entries.keys();
            while (ids.hasNext()) {
                String id = ids.next();
                Object value = entries.get(id);
                if (!id.matches("[1-9][0-9]{0,18}") || !(value instanceof String)) {
                    throw new JSONException("Invalid verification entry");
                }
                String description = ((String) value).trim();
                if (description.isEmpty() || description.length() > 240) {
                    throw new JSONException("Invalid verification description");
                }
                result.put(type + ":" + id, description);
            }
        }
        return result;
    }
}
