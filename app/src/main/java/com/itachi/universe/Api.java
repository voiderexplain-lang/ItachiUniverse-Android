package com.itachi.universe;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URLEncoder;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Talks to the Render backend. Same endpoints as the old Flutter app. */
public final class Api {
    private Api() {}

    public static final String DEFAULT_BASE_URL = BuildConfig.DEFAULT_BASE_URL;
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    public static class ApiException extends Exception {
        public final boolean unauthorized;
        public int httpCode;   // set for answers the server gave (4xx/5xx); 0 for network trouble
        public ApiException(String message, boolean unauthorized) { super(message); this.unauthorized = unauthorized; }
        public ApiException(String message) { this(message, false); }
    }

    public interface Callback<T> {
        void onSuccess(T result);
        void onError(ApiException e);
    }

    public interface Job<T> {
        T run() throws ApiException;
    }

    private static final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(60, TimeUnit.SECONDS)   // free servers wake up slowly
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build();
    private static final ExecutorService io = Executors.newFixedThreadPool(4);
    private static final Handler main = new Handler(Looper.getMainLooper());

    private static SharedPreferences prefs;
    private static SharedPreferences backupPrefs;
    private static String baseUrl = DEFAULT_BASE_URL;
    private static String adminToken;
    private static String premiumToken;

    private static Context appCtx;

    public static void init(Context ctx) {
        appCtx = ctx.getApplicationContext();
        try {
            MasterKey key = new MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
            prefs = EncryptedSharedPreferences.create(ctx, "secure", key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
        } catch (Exception e) {
            prefs = ctx.getSharedPreferences("secure_fallback", Context.MODE_PRIVATE);
        }
        backupPrefs = ctx.getSharedPreferences("admin_session_persist", Context.MODE_PRIVATE);
        baseUrl = prefs.getString("base_url", null);
        if (baseUrl == null || baseUrl.isEmpty()) baseUrl = backupPrefs.getString("base_url", DEFAULT_BASE_URL);
        if (baseUrl == null || baseUrl.contains("itachi-backend.onrender.com")) {
            baseUrl = DEFAULT_BASE_URL;
            prefs.edit().putString("base_url", baseUrl).apply();
            backupPrefs.edit().putString("base_url", baseUrl).commit();
        }
        adminToken = prefs.getString("admin_token", null);
        if (adminToken == null || adminToken.isEmpty()) {
            adminToken = backupPrefs.getString("admin_token", null);
            if (adminToken != null && !adminToken.isEmpty()) {
                prefs.edit().putString("admin_token", adminToken).apply();
            }
        }
        String savedPw = prefs.getString("admin_pw", null);
        if ((savedPw == null || savedPw.isEmpty()) && backupPrefs != null) {
            String bpw = backupPrefs.getString("admin_pw", null);
            if (bpw != null && !bpw.isEmpty()) {
                prefs.edit().putString("admin_pw", bpw).apply();
            }
        }
        premiumToken = prefs.getString("premium_token", null);
    }

    /** Runs [job] on a background thread and delivers the result on the main thread. */
    public static <T> void async(Job<T> job, Callback<T> cb) {
        io.execute(() -> {
            try {
                T r = job.run();
                main.post(() -> cb.onSuccess(r));
            } catch (ApiException e) {
                main.post(() -> cb.onError(e));
            } catch (Exception e) {
                main.post(() -> cb.onError(new ApiException("Something went wrong.")));
            }
        });
    }

    // ---------- server address ----------
    public static String baseUrl() { return baseUrl; }

    public static void setBaseUrl(String url) {
        baseUrl = url.trim().replaceAll("/+$", "");
        prefs.edit().putString("base_url", baseUrl).apply();
    }

    // ---------- student (premium) session ----------
    public static boolean hasPremiumToken() { return premiumToken != null; }

    public static String rawPremiumToken() { return premiumToken; }

    public static String rawAdminToken() { return adminToken; }

    public static void syncTokensFromWeb(String prem, String adm) {
        if (prefs == null) return;
        SharedPreferences.Editor ed = prefs.edit();
        if (prem != null && !prem.trim().isEmpty()) {
            premiumToken = prem.trim();
            ed.putString("premium_token", premiumToken);
        }
        if (adm != null && !adm.trim().isEmpty()) {
            adminToken = adm.trim();
            ed.putString("admin_token", adminToken);
        }
        ed.apply();
    }

    public static Map<String, String> authHeaders() {
        if (premiumToken == null) return Collections.emptyMap();
        Map<String, String> m = new HashMap<>();
        m.put("Authorization", "Bearer " + premiumToken);
        return m;
    }


    /** Returns {premium, expires_at, has_password, phone, email} for the logged-in student. */
    public static JsonObject accountInfo() throws ApiException {
        return call("GET", "/me", null, 15).getAsJsonObject();
    }

    /** Updates phone number and/or email separately (requires current password when set). */
    public static JsonObject updateContact(String currentPassword, String phone, String email) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("current", currentPassword == null ? "" : currentPassword);
        body.addProperty("phone", phone == null ? "" : phone);
        body.addProperty("email", email == null ? "" : email);
        return call("POST", "/account/contact", body).getAsJsonObject();
    }

    /** Saves phone, email and password (the current password is needed only when one already exists). */
    public static void setAccount(String current, String newPassword, String phone, String email) throws ApiException {
        JsonObject body = new JsonObject();
        if (current != null && !current.isEmpty()) body.addProperty("current", current);
        body.addProperty("new", newPassword);
        body.addProperty("phone", phone);
        body.addProperty("email", email);
        call("POST", "/password", body);
    }

    /** Sends a reset code. channel = "email" or "whatsapp". Returns the masked place it went to. */
    public static JsonObject forgotSend(String deviceId, String channel) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("device_id", deviceId);
        body.addProperty("channel", channel);
        return call("POST", "/forgot/send", body).getAsJsonObject();
    }

    /** Checks the code, sets the new password and logs in. */
    public static void forgotReset(String deviceId, String code, String newPassword) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("device_id", deviceId);
        body.addProperty("code", code);
        body.addProperty("new", newPassword);
        JsonObject data = call("POST", "/forgot/reset", body).getAsJsonObject();
        premiumToken = data.get("token").getAsString();
        prefs.edit().putString("premium_token", premiumToken)
                .putString("premium_key", data.get("key").getAsString()).putString("premium_device", deviceId).apply();
    }

    /** Sends a login code for the account with this email / phone (only if it belongs to this device). */
    public static JsonObject otpSend(String deviceId, String identifier, String channel) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("device_id", deviceId);
        body.addProperty("identifier", identifier);
        body.addProperty("channel", channel);
        return call("POST", "/otp/send", body).getAsJsonObject();
    }

    public static void otpVerify(String deviceId, String identifier, String code) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("device_id", deviceId);
        body.addProperty("identifier", identifier);
        body.addProperty("code", code);
        JsonObject data = call("POST", "/otp/verify", body).getAsJsonObject();
        premiumToken = data.get("token").getAsString();
        prefs.edit().putString("premium_token", premiumToken)
                .putString("premium_key", data.get("key").getAsString()).putString("premium_device", deviceId).apply();
    }

    /** Logs in with the password the student created when activating. Only works on the key's own device. */
    public static void login(String deviceId, String password) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("device_id", deviceId);
        body.addProperty("password", password);
        JsonObject data = call("POST", "/login", body).getAsJsonObject();
        premiumToken = data.get("token").getAsString();
        prefs.edit().putString("premium_token", premiumToken)
                .putString("premium_key", data.get("key").getAsString()).putString("premium_device", deviceId).apply();
    }

    /** Whether the key just activated already has a login password (then the account step is skipped). */
    public static boolean hasPassword;

    public static void activate(String key, String deviceId) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("key", key);
        body.addProperty("device_id", deviceId);
        JsonObject data = call("POST", "/activate", body).getAsJsonObject();
        hasPassword = data.has("has_password") && data.get("has_password").getAsBoolean();
        premiumToken = data.get("token").getAsString();
        // Remembered so an expired login token can be renewed quietly instead of logging the student out.
        prefs.edit().putString("premium_token", premiumToken)
                .putString("premium_key", key).putString("premium_device", deviceId).apply();
    }

    /** true = renewed, false = the server refused the key (revoked / expired / other phone), null = could not reach it. */
    private static Boolean renewToken() {
        String key = prefs.getString("premium_key", null), dev = prefs.getString("premium_device", null);
        if (key == null || dev == null) return false;
        try {
            activate(key, dev);
            return true;
        } catch (ApiException e) {
            return (e.httpCode == 403 || e.httpCode == 404) ? Boolean.FALSE : null;
        }
    }

    public static void clearPremium() {
        premiumToken = null;
        prefs.edit().remove("premium_token").remove("premium_key").remove("premium_device").apply();
    }

    /** true = key valid, false = server says it is not, null = could not tell (no internet / server asleep). */
    public static Boolean checkPremium() {
        try {
            call("GET", "/me", null, 8);
            return true;
        } catch (ApiException e) {
            return e.unauthorized ? Boolean.FALSE : null;
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<Integer, Models.StreamBundle> streamMemCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Models.PlaySource> sourceMemCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> sourceMemExp =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Asks the server where a lecture's video or PDF is. kind = "video" or "pdf". */
    public static Models.PlaySource playSource(int lectureId, String kind) throws ApiException {
        String cKey = lectureId + ":" + kind;
        long now = System.currentTimeMillis();
        Long exp = sourceMemExp.get(cKey);
        Models.PlaySource cached = sourceMemCache.get(cKey);
        if (cached != null && exp != null && exp > now) {
            return cached;
        }
        String prefKey = "source_cache_" + lectureId + "_" + kind;
        if (prefs != null) {
            String raw = prefs.getString(prefKey, null);
            if (raw != null && !raw.isEmpty()) {
                try {
                    JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
                    long pExp = obj.has("exp") ? obj.get("exp").getAsLong() : 0L;
                    if (pExp > now + 60_000L && obj.has("url")) {
                        String u = obj.get("url").getAsString();
                        boolean useAuth = obj.has("auth") && obj.get("auth").getAsBoolean();
                        Models.PlaySource disk = new Models.PlaySource(u, useAuth ? authHeaders() : Collections.emptyMap());
                        sourceMemCache.put(cKey, disk);
                        sourceMemExp.put(cKey, pExp);
                        return disk;
                    }
                } catch (Exception ignored) {}
            }
        }
        JsonObject data = call("GET", "/play/" + lectureId + "/" + kind, null).getAsJsonObject();
        Models.PlaySource out;
        boolean useAuth = false;
        if (data.has("kind") && "link".equals(data.get("kind").getAsString())) {
            out = new Models.PlaySource(data.get("url").getAsString(), Collections.emptyMap());
        } else {
            out = new Models.PlaySource(baseUrl + "/media/" + lectureId + "/" + kind, authHeaders());
            useAuth = true;
        }
        long ttlMs = (out.url != null && out.url.contains("/tg/stream")) ? 90 * 60_000L : 25 * 60_000L;
        long expAt = now + ttlMs;
        sourceMemCache.put(cKey, out);
        sourceMemExp.put(cKey, expAt);
        if (prefs != null && out.url != null && !out.url.isEmpty()) {
            JsonObject save = new JsonObject();
            save.addProperty("url", out.url);
            save.addProperty("auth", useAuth);
            save.addProperty("exp", expAt);
            prefs.edit().putString(prefKey, save.toString()).apply();
        }
        return out;
    }

    /** Extracts direct multi-quality stream URLs (plus expiry) and caches until 60s before expiry. */
    public static Models.StreamBundle playStreams(int lectureId, boolean refresh) throws ApiException {
        long now = System.currentTimeMillis();
        if (!refresh) {
            Models.StreamBundle mem = streamMemCache.get(lectureId);
            if (mem != null && mem.expiresAtMs > now + 60_000L) {
                return mem;
            }
            if (prefs != null) {
                String raw = prefs.getString("stream_cache_" + lectureId, null);
                if (raw != null && !raw.isEmpty()) {
                    try {
                        JsonObject cachedJson = JsonParser.parseString(raw).getAsJsonObject();
                        Models.StreamBundle disk = Models.StreamBundle.from(cachedJson);
                        if (disk.expiresAtMs > now + 60_000L
                                && ((disk.streams != null && !disk.streams.isEmpty())
                                || (disk.url != null && !disk.url.isEmpty()))) {
                            streamMemCache.put(lectureId, disk);
                            return disk;
                        }
                    } catch (Exception ignored) {}
                }
            }
        }
        String path = "/play/" + lectureId + "/streams" + (refresh ? "?refresh=1" : "");
        JsonObject data = call("GET", path, null, 75).getAsJsonObject();
        Models.StreamBundle fresh = Models.StreamBundle.from(data);
        if (fresh.expiresAtMs <= 0L && ((fresh.streams != null && !fresh.streams.isEmpty())
                || (fresh.url != null && !fresh.url.isEmpty()))) {
            fresh.expiresAtMs = now + 15 * 60_000L;
            data.addProperty("expires_at_ms", fresh.expiresAtMs);
        }
        if (fresh.expiresAtMs > now + 60_000L) {
            streamMemCache.put(lectureId, fresh);
            if (prefs != null) {
                prefs.edit().putString("stream_cache_" + lectureId, data.toString()).apply();
            }
        }
        return fresh;
    }

    /** Tells the server how long a lecture video is (stored only if it did not know yet). */
    public static void reportDuration(int lectureId, int seconds) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("seconds", seconds);
        call("POST", "/lectures/" + lectureId + "/duration", b);
    }

    public static JsonArray catalogJson() throws ApiException {
        return call("GET", "/catalog", null).getAsJsonObject().getAsJsonArray("batches");
    }


    // ---------- Free Link Downloader & 1-Hour Expiry Streamer ----------
    public static JsonObject dlProbe(String url) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("url", url);
        return call("POST", "/dl/probe", b, 60).getAsJsonObject();
    }

    public static JsonObject dlExtract(String url) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("url", url);
        return call("POST", "/dl/extract", b, 60).getAsJsonObject();
    }

    public static JsonObject dlSubtitles(String url, String lang) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("url", url);
        b.addProperty("lang", lang == null || lang.isEmpty() ? "auto" : lang);
        return call("POST", "/dl/subtitles", b, 60).getAsJsonObject();
    }

    public static JsonObject dlStart(String url, String formatId, String title, String quality) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("url", url);
        b.addProperty("format_id", formatId == null ? "best" : formatId);
        b.addProperty("title", title == null ? "" : title);
        b.addProperty("quality", quality == null ? "" : quality);
        return call("POST", "/dl/start", b, 30).getAsJsonObject();
    }

    public static JsonObject dlStatus(String jobId) throws ApiException {
        return call("GET", "/dl/status/" + jobId, null, 20).getAsJsonObject();
    }

    public static void dlDelete(String jobId) throws ApiException {
        call("DELETE", "/dl/job/" + jobId, null, 20);
    }

    // ---------- admin session ----------
    public static boolean hasAdminSession() { return adminToken != null; }

    public static void adminLogin(String password) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("password", password);
        body.addProperty("device_id", DeviceId.get(appCtx));   // the server only lets the owner's phone in
        JsonObject data = call("POST", "/admin/login", body).getAsJsonObject();
        adminToken = data.get("token").getAsString();
        // Kept in both EncryptedSharedPreferences and synchronous backup so low-RAM restarts never log out.
        prefs.edit().putString("admin_token", adminToken).putString("admin_pw", password).apply();
        if (backupPrefs != null) {
            backupPrefs.edit().putString("admin_token", adminToken).putString("admin_pw", password).putString("base_url", baseUrl).commit();
        }
    }

    public static int adminClearStreamUrls() throws ApiException {
        JsonObject d = call("POST", "/admin/streams/clear", null).getAsJsonObject();
        return d.has("cleared") && !d.get("cleared").isJsonNull() ? d.get("cleared").getAsInt() : 0;
    }

    public static JsonObject adminListCookies() throws ApiException {
        return call("GET", "/admin/cookies", null).getAsJsonObject();
    }

    public static JsonObject adminUploadCookies(String site, String encryptedBlob, String passphrase) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("site", site);
        b.addProperty("encrypted_blob", encryptedBlob);
        b.addProperty("passphrase", passphrase);
        return call("POST", "/admin/cookies", b).getAsJsonObject();
    }

    public static JsonObject appConfig() throws ApiException {
        return call("GET", "/app-config", null, 20).getAsJsonObject();
    }

    public static JsonObject adminGetAppConfig() throws ApiException {
        return call("GET", "/admin/app-config", null).getAsJsonObject();
    }

    public static JsonObject adminSaveAppConfig(JsonObject cfg) throws ApiException {
        return call("PUT", "/admin/app-config", cfg).getAsJsonObject();
    }

    public static JsonObject adminResetAppConfig() throws ApiException {
        return call("POST", "/admin/app-config/reset", null).getAsJsonObject();
    }

    public static void adminDeleteCookies(String site) throws ApiException {
        call("DELETE", "/admin/cookies/" + site, null);
    }

    public static void adminRefreshStreamUrls() throws ApiException {
        call("POST", "/admin/streams/refresh", null);
    }

    public static java.util.List<String> adminConsoleLogs(int lines) throws ApiException {
        JsonObject d = call("GET", "/admin/console/logs?lines=" + lines, null).getAsJsonObject();
        java.util.List<String> out = new java.util.ArrayList<>();
        if (d.has("lines") && d.get("lines").isJsonArray()) {
            for (JsonElement e : d.getAsJsonArray("lines")) out.add(e.getAsString());
        }
        return out;
    }

    public static JsonObject adminConsoleExec(String command) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("command", command);
        return call("POST", "/admin/console/exec", body).getAsJsonObject();
    }

    public static void adminLogout() {
        adminToken = null;
        prefs.edit().remove("admin_token").remove("admin_pw").apply();
        if (backupPrefs != null) {
            backupPrefs.edit().remove("admin_token").remove("admin_pw").commit();
        }
    }

    /** Quietly signs in again with the remembered admin code. true = renewed, false = refused, null = no connection. */
    private static Boolean renewAdmin() {
        String pw = prefs.getString("admin_pw", null);
        if ((pw == null || pw.isEmpty()) && backupPrefs != null) pw = backupPrefs.getString("admin_pw", null);
        if (pw == null || pw.isEmpty()) return false;
        try {
            adminLogin(pw);
            return true;
        } catch (ApiException e) {
            return (e.httpCode == 401 || e.httpCode == 403) ? Boolean.FALSE : null;
        }
    }

    // ---------- admin: keys ----------
    public static Models.AdminStats adminStats() throws ApiException {
        return Models.AdminStats.from(call("GET", "/admin/stats", null).getAsJsonObject());
    }


    public static void registerDevice(android.content.Context ctx) {
        if (ctx == null) return;
        try {
            JsonObject b = new JsonObject();
            b.addProperty("device_id", DeviceId.get(ctx));
            b.addProperty("model", (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim());
            String un = ctx.getSharedPreferences("itachi", android.content.Context.MODE_PRIVATE).getString("user_name", "");
            b.addProperty("name", un == null ? "" : un);
            b.addProperty("app_ver", BuildConfig.VERSION_NAME);
            call("POST", "/device/register", b, 15);
        } catch (Exception ignored) {}
    }

    public static JsonArray adminDevices() throws ApiException {
        JsonElement el = call("GET", "/admin/devices/android", null, 25);
        return (el != null && el.isJsonArray()) ? el.getAsJsonArray() : new JsonArray();
    }

    public static JsonObject adminClearWebDevices() throws ApiException {
        return call("DELETE", "/admin/devices/clear-web", null, 25).getAsJsonObject();
    }

    public static JsonObject adminKeyBatchesMap() throws ApiException {
        JsonObject res = call("GET", "/admin/keys/batches-map", null, 25).getAsJsonObject();
        return res.has("map") && res.get("map").isJsonObject() ? res.getAsJsonObject("map") : new JsonObject();
    }

    public static Models.AdminKey createKeyWithBatches(String deviceId, int days, String note, java.util.List<Integer> batchIds) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("device_id", deviceId);
        body.addProperty("days", days);
        body.addProperty("note", note == null ? "" : note);
        JsonArray arr = new JsonArray();
        if (batchIds != null) {
            for (Integer id : batchIds) arr.add(id);
        }
        body.add("batch_ids", arr);
        return Models.AdminKey.from(call("POST", "/admin/keys/create-with-batches", body).getAsJsonObject());
    }

    public static JsonObject updateKeyBatches(String key, java.util.List<Integer> batchIds) throws ApiException {
        JsonObject body = new JsonObject();
        JsonArray arr = new JsonArray();
        if (batchIds != null) {
            for (Integer id : batchIds) arr.add(id);
        }
        body.add("batch_ids", arr);
        return call("POST", "/admin/keys/" + key + "/batches", body, 25).getAsJsonObject();
    }

    public static JsonArray adminTxtHistory() throws ApiException {
        JsonObject res = call("GET", "/admin/txt/history", null, 30).getAsJsonObject();
        return (res.has("items") && res.get("items").isJsonArray()) ? res.getAsJsonArray("items") : new JsonArray();
    }

    public static JsonObject adminTxtHistoryDetail(String jobId, boolean decrypt) throws ApiException {
        String jid = "";
        try { jid = URLEncoder.encode(jobId == null ? "" : jobId.trim(), "UTF-8"); } catch (Exception ignored) {}
        return call("GET", "/admin/txt/history/" + jid + "?decrypt=" + (decrypt ? "true" : "false"), null, 30).getAsJsonObject();
    }

    public static Models.AdminKey approveDevice(String deviceId, int days, String note, java.util.List<Integer> batchIds) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("device_id", deviceId);
        body.addProperty("days", days);
        body.addProperty("note", note == null ? "" : note);
        JsonArray arr = new JsonArray();
        if (batchIds != null) {
            for (Integer id : batchIds) arr.add(id);
        }
        body.add("batch_ids", arr);
        return Models.AdminKey.from(call("POST", "/admin/devices/" + deviceId + "/approve", body).getAsJsonObject());
    }

    public static java.util.List<Models.AdminKey> adminKeys(String q) throws ApiException {
        String enc;
        try { enc = URLEncoder.encode(q, "UTF-8"); } catch (Exception e) { enc = ""; }
        JsonArray arr = call("GET", "/admin/keys?q=" + enc, null).getAsJsonArray();
        java.util.List<Models.AdminKey> out = new java.util.ArrayList<>();
        for (JsonElement e : arr) out.add(Models.AdminKey.from(e.getAsJsonObject()));
        return out;
    }

    public static Models.AdminKey createKey(String deviceId, int days, String note) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("device_id", deviceId);
        body.addProperty("days", days);
        body.addProperty("note", note);
        return Models.AdminKey.from(call("POST", "/admin/keys", body).getAsJsonObject());
    }

    public static void revokeKey(String key) throws ApiException { call("POST", "/admin/keys/" + key + "/revoke", null); }
    public static void restoreKey(String key) throws ApiException { call("POST", "/admin/keys/" + key + "/restore", null); }

    public static void extendKey(String key, int days) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("days", days);
        call("POST", "/admin/keys/" + key + "/extend", body);
    }

    public static void deleteKey(String key) throws ApiException { call("DELETE", "/admin/keys/" + key, null); }

    /** Moves a key to another device. The old phone is logged out. */
    public static void changeKeyDevice(String key, String deviceId) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("device_id", deviceId);
        call("POST", "/admin/keys/" + key + "/device", body);
    }

    /** The About Developer page. Public. */
    public static JsonObject about() throws ApiException {
        return call("GET", "/about", null, 30).getAsJsonObject();
    }

    /** The notice banner for the Home screen. Public. Empty text means none. */
    public static JsonObject announce() throws ApiException {
        return call("GET", "/announce", null, 20).getAsJsonObject();
    }

    /** Admin only. Empty text hides the banner. */
    public static JsonObject saveAnnounce(String text, String link) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("text", text);
        body.addProperty("link", link);
        return call("PUT", "/admin/announce", body).getAsJsonObject();
    }

    /** Admin only: replaces the whole About Developer page and returns what the server kept. */
    public static JsonObject saveAbout(JsonObject doc) throws ApiException {
        return call("PUT", "/admin/about", doc).getAsJsonObject();
    }

    /** Shop bot username and prices: {"bot": "...", "plans": [{name, days, price}]}. */
    public static JsonObject shopInfo() throws ApiException {
        return call("GET", "/shop/info", null, 30).getAsJsonObject();
    }

    // ---------- admin: content ----------
    public static JsonArray adminContent() throws ApiException {
        return call("GET", "/admin/content", null).getAsJsonArray();
    }

    /** kind: batches | subjects | units. parentId is the batch/subject it goes into (null for batches). */
    public static void addItem(String kind, String name, Integer parentId, String thumb) throws ApiException {
        addItem(kind, name, parentId, thumb, null);
    }

    public static void addItem(String kind, String name, Integer parentId, String thumb, String category) throws ApiException {
        addItem(kind, name, parentId, thumb, category, null);
    }

    public static JsonObject addItemVis(String kind, String name, Integer parentId, String thumb, String category, String visibility) throws ApiException {
        return addItemVis(kind, name, parentId, thumb, category, visibility, null, null);
    }

    public static JsonObject addItemVis(String kind, String name, Integer parentId, String thumb, String category, String visibility, Integer sortOrder, Boolean isNew) throws ApiException {
        return addItemVis(kind, name, parentId, thumb, category, visibility, sortOrder, isNew, null);
    }

    public static JsonObject addItemVis(String kind, String name, Integer parentId, String thumb, String category, String visibility, Integer sortOrder, Boolean isNew, Integer price) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("thumb_url", thumb);
        body.addProperty("parent_id", parentId);
        if (category != null && !category.isEmpty()) body.addProperty("category", category);
        if (visibility != null && !visibility.isEmpty()) body.addProperty("visibility", visibility);
        if (sortOrder != null) body.addProperty("sort_order", sortOrder);
        if (isNew != null) body.addProperty("is_new", isNew);
        if (price != null) body.addProperty("price", price);
        JsonElement el = call("POST", "/admin/" + kind, body);
        return (el != null && el.isJsonObject()) ? el.getAsJsonObject() : new JsonObject();
    }

    public static JsonObject renameItemVis(String kind, int id, String name, String thumb, String category, String visibility) throws ApiException {
        return renameItemVis(kind, id, name, thumb, category, visibility, null, null);
    }

    public static JsonObject renameItemVis(String kind, int id, String name, String thumb, String category, String visibility, Integer sortOrder, Boolean isNew) throws ApiException {
        return renameItemVis(kind, id, name, thumb, category, visibility, sortOrder, isNew, null);
    }

    public static JsonObject renameItemVis(String kind, int id, String name, String thumb, String category, String visibility, Integer sortOrder, Boolean isNew, Integer price) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("thumb_url", thumb);
        if (category != null && !category.isEmpty()) body.addProperty("category", category);
        if (visibility != null && !visibility.isEmpty()) body.addProperty("visibility", visibility);
        if (sortOrder != null) body.addProperty("sort_order", sortOrder);
        if (isNew != null) body.addProperty("is_new", isNew);
        if (price != null) body.addProperty("price", price);
        JsonElement el = call("PATCH", "/admin/" + kind + "/" + id, body);
        return (el != null && el.isJsonObject()) ? el.getAsJsonObject() : new JsonObject();
    }

    public static void addItem(String kind, String name, Integer parentId, String thumb, String category, Boolean hidden) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("thumb_url", thumb);
        body.addProperty("parent_id", parentId);
        if (category != null && !category.isEmpty()) body.addProperty("category", category);
        if (hidden != null) body.addProperty("hidden", hidden);
        call("POST", "/admin/" + kind, body);
    }

    public static void renameItem(String kind, int id, String name, String thumb) throws ApiException {
        renameItem(kind, id, name, thumb, null);
    }

    public static void renameItem(String kind, int id, String name, String thumb, String category) throws ApiException {
        renameItem(kind, id, name, thumb, category, null);
    }

    public static void renameItem(String kind, int id, String name, String thumb, String category, Boolean hidden) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("thumb_url", thumb);
        if (category != null && !category.isEmpty()) body.addProperty("category", category);
        if (hidden != null) body.addProperty("hidden", hidden);
        call("PATCH", "/admin/" + kind + "/" + id, body);
    }

    /** kind: batches | subjects | units | lectures. Everything inside goes too. */
    public static void deleteItem(String kind, int id) throws ApiException {
        call("DELETE", "/admin/" + kind + "/" + id, null);
    }

    /** folderKind is "unit", "subject" or "batch": where a NEW item goes (ignored when editing). */
    public static void saveLecture(Integer id, String folderKind, Integer folderId, String title, String video, String pdf, boolean free, String thumb)
            throws ApiException {
        saveLecture(id, folderKind, folderId, title, video, pdf, free, thumb, null);
    }

    public static void saveLecture(Integer id, String folderKind, Integer folderId, String title, String video, String pdf, boolean free, String thumb,
                                   java.util.Map<String, String> qualityUrls) throws ApiException {
        saveLecture(id, folderKind, folderId, title, video, pdf, free, thumb, qualityUrls, null, null, null);
    }

    public static void saveLecture(Integer id, String folderKind, Integer folderId, String title, String video, String pdf, boolean free, String thumb,
                                   java.util.Map<String, String> qualityUrls, String directCategory, Integer sortOrder, Boolean isNew)
            throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("title", title);
        body.addProperty("video_url", video);
        body.addProperty("pdf_url", pdf);
        body.addProperty("free", free);
        body.addProperty("thumb_url", thumb);
        if (qualityUrls != null && !qualityUrls.isEmpty()) {
            JsonObject qObj = new JsonObject();
            for (java.util.Map.Entry<String, String> e : qualityUrls.entrySet()) {
                if (e.getValue() != null && !e.getValue().trim().isEmpty()) {
                    qObj.addProperty(e.getKey(), e.getValue().trim());
                }
            }
            body.add("quality_urls", qObj);
        }
        if (id == null) {
            if (directCategory != null && !directCategory.isEmpty() && folderId == null) {
                body.addProperty("direct_category", directCategory);
            } else if (folderKind != null && folderId != null) {
                body.addProperty(folderKind + "_id", folderId);
            }
        }
        if (sortOrder != null) body.addProperty("sort_order", sortOrder);
        if (isNew != null) body.addProperty("is_new", isNew);
        if (id == null) call("POST", "/admin/lectures", body);
        else call("PUT", "/admin/lectures/" + id, body);
    }

    public static JsonObject importTgMultiQuality(
            String folderKind, Integer folderId, String chatId,
            java.util.Map<String, String> topics, boolean free, boolean skipDuplicates)
            throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("chat_id", chatId == null ? "" : chatId.trim());
        JsonObject tObj = new JsonObject();
        if (topics != null) {
            for (java.util.Map.Entry<String, String> e : topics.entrySet()) {
                if (e.getValue() != null && !e.getValue().trim().isEmpty()) {
                    tObj.addProperty(e.getKey(), e.getValue().trim());
                }
            }
        }
        body.add("topics", tObj);
        body.addProperty("free", free);
        body.addProperty("skip_duplicates", skipDuplicates);
        if (folderKind != null && folderId != null) body.addProperty(folderKind + "_id", folderId);
        return call("POST", "/admin/lectures/import-tg-multi-quality", body, 120).getAsJsonObject();
    }


    /** Bulk-import videos from a Telegram forum group topic into a batch, subject, or unit. */
    public static JsonObject importTgTopic(
            String folderKind, Integer folderId, String chatId, String topicId,
            boolean free, boolean skipDuplicates, boolean autoSync, boolean removeDeleted)
            throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("topic_id", topicId == null ? "" : topicId.trim());
        body.addProperty("chat_id", chatId == null ? "" : chatId.trim());
        body.addProperty("free", free);
        body.addProperty("skip_duplicates", skipDuplicates);
        body.addProperty("auto_sync", autoSync);
        body.addProperty("remove_deleted", removeDeleted);
        if (folderKind != null && folderId != null) body.addProperty(folderKind + "_id", folderId);
        return call("POST", "/admin/lectures/import-tg-topic", body, 90).getAsJsonObject();
    }

    /** Bulk-import lectures + multi-quality URLs + auto folders from a TXT file or pasted text. */
    public static JsonObject importTxt(
            String folderKind, Integer folderId, String content,
            String batchName, String category, boolean free, boolean usePath)
            throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("content", content == null ? "" : content);
        if (batchName != null && !batchName.trim().isEmpty()) {
            body.addProperty("batch_name", batchName.trim());
        }
        body.addProperty("category", category == null || category.trim().isEmpty() ? "courses" : category.trim());
        body.addProperty("free", free);
        body.addProperty("use_path", usePath);
        if (folderKind != null && folderId != null) {
            body.addProperty(folderKind + "_id", folderId);
        }
        return call("POST", "/admin/lectures/import-txt", body, 120).getAsJsonObject();
    }

    public static JsonObject linkSubjectsToBatch(int batchId, java.util.List<Integer> subjectIds) throws ApiException {
        JsonObject body = new JsonObject();
        JsonArray arr = new JsonArray();
        if (subjectIds != null) {
            for (Integer id : subjectIds) {
                if (id != null && id > 0) arr.add(id);
            }
        }
        body.add("subject_ids", arr);
        return call("POST", "/admin/batches/" + batchId + "/link-subjects", body, 30).getAsJsonObject();
    }

    public static void unlinkSubjectFromBatch(int batchId, int subjectId) throws ApiException {
        call("DELETE", "/admin/batches/" + batchId + "/link-subjects/" + subjectId, null, 30);
    }

    public static JsonObject importTgSmart(
            String folderKind, Integer folderId, String chatId, String topicId, boolean free)
            throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("topic_id", topicId == null ? "" : topicId.trim());
        body.addProperty("chat_id", chatId == null ? "" : chatId.trim());
        body.addProperty("free", free);
        if (folderKind != null && folderId != null) body.addProperty(folderKind + "_id", folderId);
        return call("POST", "/admin/lectures/import-tg-smart", body, 120).getAsJsonObject();
    }

    public static JsonObject listTgTopics() throws ApiException {
        return call("GET", "/admin/lectures/tg-topics", null, 30).getAsJsonObject();
    }

    public static JsonObject syncTgTopicsNow() throws ApiException {
        return call("POST", "/admin/lectures/tg-topics/sync", new JsonObject(), 90).getAsJsonObject();
    }

    public static void deleteTgTopicLink(String key) throws ApiException {
        try {
            String enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20");
            call("DELETE", "/admin/lectures/tg-topics/" + enc, null, 30);
        } catch (java.io.UnsupportedEncodingException e) {
            call("DELETE", "/admin/lectures/tg-topics/" + key, null, 30);
        }
    }

    // ---------- Study Hub (Tests + VVI Questions + Gemini AI) ----------
    public static JsonObject studyList(Integer batchId, Integer subjectId, Integer unitId) throws ApiException {
        StringBuilder q = new StringBuilder("/study/list");
        String sep = "?";
        if (batchId != null) { q.append(sep).append("batch_id=").append(batchId); sep = "&"; }
        if (subjectId != null) { q.append(sep).append("subject_id=").append(subjectId); sep = "&"; }
        if (unitId != null) { q.append(sep).append("unit_id=").append(unitId); }
        return call("GET", q.toString(), null, 30).getAsJsonObject();
    }

    public static JsonObject studyGetTest(int testId) throws ApiException {
        return call("GET", "/study/tests/" + testId, null, 30).getAsJsonObject();
    }

    public static JsonObject studySubmitScore(int testId, int score, int total, String unitFilter) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("score", score);
        b.addProperty("total", total);
        b.addProperty("unit_filter", unitFilter == null ? "All" : unitFilter);
        if (appCtx != null) b.addProperty("device_id", DeviceId.get(appCtx));
        return call("POST", "/study/tests/" + testId + "/score", b, 30).getAsJsonObject();
    }

    public static JsonObject studyGetVvi(int vviId) throws ApiException {
        return call("GET", "/study/vvi/" + vviId, null, 30).getAsJsonObject();
    }

    public static JsonObject studyAskVvi(int vviId, int questionIndex, String mode, String lang, boolean refresh) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("question_index", questionIndex);
        b.addProperty("mode", mode == null ? "exam" : mode);
        b.addProperty("lang", lang == null ? "hi" : lang);
        b.addProperty("refresh", refresh);
        return call("POST", "/study/vvi/" + vviId + "/ask", b, 90).getAsJsonObject();
    }

    public static String studySampleTestTxt() throws ApiException {
        return fetchPlainText("/study/sample-test.txt");
    }

    public static String studySampleVviTxt() throws ApiException {
        return fetchPlainText("/study/sample-vvi.txt");
    }

    public static JsonArray adminListTests() throws ApiException {
        JsonElement el = call("GET", "/admin/study/tests", null, 30);
        return el.isJsonArray() ? el.getAsJsonArray() : new JsonArray();
    }

    public static JsonObject adminCreateTest(String title, String txtContent, Integer batchId, Integer subjectId, Integer unitId) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("title", title);
        b.addProperty("txt_content", txtContent);
        if (batchId != null) b.addProperty("batch_id", batchId);
        if (subjectId != null) b.addProperty("subject_id", subjectId);
        if (unitId != null) b.addProperty("unit_id", unitId);
        return call("POST", "/admin/study/tests", b, 60).getAsJsonObject();
    }

    public static void adminDeleteTest(int testId) throws ApiException {
        call("DELETE", "/admin/study/tests/" + testId, null, 30);
    }

    public static JsonArray adminListVvi() throws ApiException {
        JsonElement el = call("GET", "/admin/study/vvi", null, 30);
        return el.isJsonArray() ? el.getAsJsonArray() : new JsonArray();
    }

    public static JsonObject adminCreateVvi(String title, String txtContent, Integer batchId, Integer subjectId, Integer unitId) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("title", title);
        b.addProperty("txt_content", txtContent);
        if (batchId != null) b.addProperty("batch_id", batchId);
        if (subjectId != null) b.addProperty("subject_id", subjectId);
        if (unitId != null) b.addProperty("unit_id", unitId);
        return call("POST", "/admin/study/vvi", b, 60).getAsJsonObject();
    }

    public static void adminDeleteVvi(int vviId) throws ApiException {
        call("DELETE", "/admin/study/vvi/" + vviId, null, 30);
    }

    public static JsonObject adminGetAiConfig() throws ApiException {
        return call("GET", "/admin/study/ai-config", null, 30).getAsJsonObject();
    }

    public static JsonObject adminSaveAiConfig(String apiKey, String model) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("api_key", apiKey == null ? "" : apiKey);
        b.addProperty("model", model == null ? "gemini-2.5-flash" : model);
        return call("PUT", "/admin/study/ai-config", b, 30).getAsJsonObject();
    }

    private static String fetchPlainText(String path) throws ApiException {
        Request req = new Request.Builder().url(baseUrl + path).get().build();
        OkHttpClient c = client.newBuilder().callTimeout(30, TimeUnit.SECONDS).build();
        try (Response r = c.newCall(req).execute()) {
            if (r.code() >= 400 || r.body() == null) {
                throw new ApiException("Could not load template (" + r.code() + ").");
            }
            return r.body().string();
        } catch (IOException e) {
            throw new ApiException("Cannot reach the server. Check your internet and try again.");
        }
    }


    // ---------- Live Institutes & AppX Admin Controls ----------
    public static JsonObject adminInstituteSessions() throws ApiException {
        return call("GET", "/admin/institutes/sessions?scope=all", null, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteBatches(boolean refresh) throws ApiException {
        return call("GET", "/admin/institutes/batches?refresh=" + (refresh ? "true" : "false"), null, 90).getAsJsonObject();
    }

    public static JsonObject adminSaveInstituteBatchMeta(
            int sessionId,
            String courseId,
            int parentBatchId,
            String customName,
            String thumbUrl,
            String category,
            boolean hidden,
            int sortOrder,
            int price,
            boolean isNew
    ) throws ApiException {
        java.util.List<Integer> list = new java.util.ArrayList<>();
        if (parentBatchId > 0) list.add(parentBatchId);
        return adminSaveInstituteBatchMeta(sessionId, courseId, list, customName, thumbUrl, category, hidden, sortOrder, price, isNew);
    }

    public static JsonObject adminSaveInstituteBatchMeta(
            int sessionId,
            String courseId,
            java.util.List<Integer> parentBatchIds,
            String customName,
            String thumbUrl,
            String category,
            boolean hidden,
            int sortOrder,
            int price,
            boolean isNew
    ) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("session_id", sessionId);
        b.addProperty("course_id", courseId == null ? "" : courseId);
        JsonArray pidsArr = new JsonArray();
        int firstPid = 0;
        if (parentBatchIds != null) {
            for (Integer id : parentBatchIds) {
                if (id != null && id > 0) {
                    if (firstPid == 0) firstPid = id;
                    pidsArr.add(id);
                }
            }
        }
        b.addProperty("parent_batch_id", firstPid);
        b.add("parent_batch_ids", pidsArr);
        b.addProperty("custom_name", customName == null ? "" : customName.trim());
        b.addProperty("thumb_url", thumbUrl == null ? "" : thumbUrl.trim());
        b.addProperty("category", (category == null || category.trim().isEmpty()) ? "courses" : category.trim());
        b.addProperty("hidden", hidden);
        b.addProperty("sort_order", sortOrder);
        b.addProperty("price", Math.max(0, price));
        b.addProperty("is_new", isNew);
        return call("POST", "/admin/institutes/batch-meta", b, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteFolder(
            int sessionId,
            String courseId,
            String parentId,
            String fwHint,
            boolean refresh
    ) throws ApiException {
        String cid = "", pid = "-1", fw = "";
        try {
            cid = URLEncoder.encode(courseId == null ? "" : courseId, "UTF-8");
            pid = URLEncoder.encode((parentId == null || parentId.isEmpty()) ? "-1" : parentId, "UTF-8");
            fw = URLEncoder.encode(fwHint == null ? "" : fwHint, "UTF-8");
        } catch (Exception ignored) {}
        String qs = "?session_id=" + sessionId + "&course_id=" + cid + "&parent_id=" + pid
                + "&fw_hint=" + fw + "&refresh=" + (refresh ? "true" : "false");
        return call("GET", "/admin/institutes/folder" + qs, null, 60).getAsJsonObject();
    }

    public static JsonObject adminSaveInstituteItemMeta(
            int sessionId,
            String courseId,
            String itemId,
            String customTitle,
            boolean hidden,
            int sortOrder
    ) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("session_id", sessionId);
        b.addProperty("course_id", courseId == null ? "" : courseId);
        b.addProperty("item_id", itemId == null ? "" : itemId);
        b.addProperty("custom_title", customTitle == null ? "" : customTitle.trim());
        b.addProperty("hidden", hidden);
        b.addProperty("sort_order", sortOrder);
        return call("POST", "/admin/institutes/item-meta", b, 45).getAsJsonObject();
    }

    public static JsonObject adminResetInstituteItemMeta(int sessionId, String courseId, String itemId) throws ApiException {
        String cid = "", iid = "";
        try {
            cid = URLEncoder.encode(courseId == null ? "" : courseId, "UTF-8");
            iid = URLEncoder.encode(itemId == null ? "" : itemId, "UTF-8");
        } catch (Exception ignored) {}
        return call("DELETE", "/admin/institutes/item-meta?session_id=" + sessionId + "&course_id=" + cid + "&item_id=" + iid, null, 45).getAsJsonObject();
    }

    public static JsonObject adminResetInstituteBatchMeta(int sessionId, String courseId) throws ApiException {
        String cid = "";
        try { cid = URLEncoder.encode(courseId == null ? "" : courseId, "UTF-8"); } catch (Exception ignored) {}
        return call("DELETE", "/admin/institutes/batch-meta?session_id=" + sessionId + "&course_id=" + cid, null, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteToggleSession(int sessionId) throws ApiException {
        return call("POST", "/admin/institutes/sessions/" + sessionId + "/toggle", null, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteDeleteSession(int sessionId) throws ApiException {
        return call("DELETE", "/admin/institutes/sessions/" + sessionId, null, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteSyncNow() throws ApiException {
        return call("POST", "/admin/institutes/sync-now", null, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteCacheStats() throws ApiException {
        return call("GET", "/admin/institutes/cache/stats", null, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteClearCache(boolean clearDbVideos, boolean clearDbFolders) throws ApiException {
        String qs = "?clear_db_videos=" + (clearDbVideos ? "true" : "false")
                + "&clear_db_folders=" + (clearDbFolders ? "true" : "false");
        return call("POST", "/admin/institutes/cache/clear" + qs, null, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteDirectory(String q) throws ApiException {
        String enc = "";
        try { enc = URLEncoder.encode(q == null ? "" : q.trim(), "UTF-8"); } catch (Exception ignored) {}
        return call("GET", "/api/appx/directory?q=" + enc + "&offset=0&limit=40", null, 45).getAsJsonObject();
    }


    public static JsonObject adminInstituteSessionBatches(int sessionId, boolean refresh) throws ApiException {
        return call("GET", "/admin/institutes/sessions/" + sessionId + "/batches?refresh=" + (refresh ? "true" : "false"), null, 90).getAsJsonObject();
    }

    public static JsonObject adminInstituteDeleteBatch(int sessionId, String courseId) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("session_id", sessionId);
        b.addProperty("course_id", courseId == null ? "" : courseId.trim());
        return call("POST", "/admin/institutes/batch/delete", b, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteStartExtract(int sessionId, String courseId, boolean forceRefresh) throws ApiException {
        return adminInstituteStartExtract(sessionId, courseId, null, forceRefresh);
    }

    public static JsonObject adminInstituteStartExtract(int sessionId, String courseId, java.util.List<String> courseIds, boolean forceRefresh) throws ApiException {
        return adminInstituteStartExtract(sessionId, courseId, courseIds, null, forceRefresh);
    }

    public static JsonObject adminInstituteStartExtract(int sessionId, String courseId, java.util.List<String> courseIds, java.util.List<String> folderIds, boolean forceRefresh) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("session_id", sessionId);
        b.addProperty("course_id", courseId == null ? "" : courseId.trim());
        if (courseIds != null && !courseIds.isEmpty()) {
            JsonArray arr = new JsonArray();
            for (String cid : courseIds) arr.add(cid);
            b.add("course_ids", arr);
        }
        if (folderIds != null && !folderIds.isEmpty()) {
            JsonArray farr = new JsonArray();
            for (String fid : folderIds) farr.add(fid);
            b.add("folder_ids", farr);
        }
        b.addProperty("force_refresh", forceRefresh);
        return call("POST", "/admin/institutes/extract/start", b, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteSyncPdfs(int sessionId, String courseId, java.util.List<String> folderIds, boolean forceRefresh) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("session_id", sessionId);
        b.addProperty("course_id", courseId == null ? "" : courseId.trim());
        if (folderIds != null && !folderIds.isEmpty()) {
            JsonArray farr = new JsonArray();
            for (String fid : folderIds) farr.add(fid);
            b.add("folder_ids", farr);
        }
        b.addProperty("force_refresh", forceRefresh);
        return call("POST", "/admin/institutes/pdfs/sync-telegram", b, 45).getAsJsonObject();
    }

    public static JsonObject adminInstituteItemDetails(int sessionId, String courseId, String itemId) throws ApiException {
        String cid = "", iid = "";
        try {
            cid = URLEncoder.encode(courseId == null ? "" : courseId.trim(), "UTF-8");
            iid = URLEncoder.encode(itemId == null ? "" : itemId.trim(), "UTF-8");
        } catch (Exception ignored) {}
        return call("GET", "/admin/institutes/item/details?session_id=" + sessionId + "&course_id=" + cid + "&item_id=" + iid, null, 30).getAsJsonObject();
    }

    public static JsonObject adminInstituteSaveItemLinks(
            int sessionId,
            String courseId,
            String itemId,
            String title,
            String customTitle,
            boolean hidden,
            int sortOrder,
            String videoUrl,
            String q360,
            String q480,
            String q720,
            String q1080,
            String q2k,
            String pdfUrl
    ) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("session_id", sessionId);
        b.addProperty("course_id", courseId == null ? "" : courseId.trim());
        b.addProperty("item_id", itemId == null ? "" : itemId.trim());
        b.addProperty("title", title == null ? "" : title.trim());
        b.addProperty("custom_title", customTitle == null ? "" : customTitle.trim());
        b.addProperty("hidden", hidden);
        b.addProperty("sort_order", sortOrder);
        b.addProperty("video_url", videoUrl == null ? "" : videoUrl.trim());
        b.addProperty("q360", q360 == null ? "" : q360.trim());
        b.addProperty("q480", q480 == null ? "" : q480.trim());
        b.addProperty("q720", q720 == null ? "" : q720.trim());
        b.addProperty("q1080", q1080 == null ? "" : q1080.trim());
        b.addProperty("q2k", q2k == null ? "" : q2k.trim());
        b.addProperty("pdf_url", pdfUrl == null ? "" : pdfUrl.trim());
        return call("POST", "/admin/institutes/item/save-links", b, 30).getAsJsonObject();
    }

    public static JsonObject adminInstituteCloneToCatalog(int sessionId, String courseId, int targetBatchId, String customName, String category) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("session_id", sessionId);
        b.addProperty("course_id", courseId == null ? "" : courseId.trim());
        b.addProperty("target_batch_id", targetBatchId);
        b.addProperty("custom_name", customName == null ? "" : customName.trim());
        b.addProperty("category", category == null || category.trim().isEmpty() ? "courses" : category.trim());
        return call("POST", "/admin/institutes/batch/clone-to-catalog", b, 90).getAsJsonObject();
    }

    public static String adminInstituteBatchTxtUrl(int sessionId, String courseId) {
        String cid = "", tok = "";
        try {
            cid = URLEncoder.encode(courseId == null ? "" : courseId.trim(), "UTF-8");
            tok = URLEncoder.encode(adminToken == null ? "" : adminToken.trim(), "UTF-8");
        } catch (Exception ignored) {}
        return baseUrl() + "/admin/institutes/batch/txt?session_id=" + sessionId + "&course_id=" + cid + "&token=" + tok;
    }


    public static JsonObject adminInstituteExtractOneVideo(
            int sessionId,
            String courseId,
            String itemId,
            String title,
            boolean folderWise,
            int ytFlag
    ) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("session_id", sessionId);
        b.addProperty("course_id", courseId == null ? "" : courseId.trim());
        b.addProperty("item_id", itemId == null ? "" : itemId.trim());
        b.addProperty("title", title == null ? "" : title.trim());
        b.addProperty("folder_wise", folderWise);
        b.addProperty("yt_flag", ytFlag);
        return call("POST", "/admin/institutes/video/extract-one", b, 60).getAsJsonObject();
    }

    public static JsonObject adminInstituteExtractStatus(String jobId) throws ApiException {
        String jid = "";
        try { jid = URLEncoder.encode(jobId == null ? "" : jobId.trim(), "UTF-8"); } catch (Exception ignored) {}
        return call("GET", "/admin/institutes/extract/status/" + jid, null, 30).getAsJsonObject();
    }

    public static JsonObject adminInstituteExtractJobs() throws ApiException {
        return call("GET", "/admin/institutes/extract/jobs", null, 30).getAsJsonObject();
    }

    public static JsonObject adminInstituteCancelExtract(String jobId) throws ApiException {
        String jid = "";
        try { jid = URLEncoder.encode(jobId == null ? "" : jobId.trim(), "UTF-8"); } catch (Exception ignored) {}
        return call("POST", "/admin/institutes/extract/cancel/" + jid, null, 30).getAsJsonObject();
    }

    public static JsonObject adminInstituteLoginPassword(String name, String apiUrl, String email, String password) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("institute_name", name == null ? "" : name.trim());
        b.addProperty("api_url", apiUrl == null ? "" : apiUrl.trim());
        b.addProperty("email", email == null ? "" : email.trim());
        b.addProperty("password", password == null ? "" : password.trim());
        b.addProperty("auto_extract", false);
        return call("POST", "/admin/institutes/appx/login/password", b, 60).getAsJsonObject();
    }

    public static JsonObject adminInstituteLoginOtpSend(String name, String apiUrl, String mobile) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("institute_name", name == null ? "" : name.trim());
        b.addProperty("api_url", apiUrl == null ? "" : apiUrl.trim());
        b.addProperty("mobile", mobile == null ? "" : mobile.trim());
        return call("POST", "/admin/institutes/appx/login/otp/send", b, 60).getAsJsonObject();
    }

    public static JsonObject adminInstituteLoginOtpVerify(String name, String apiUrl, String mobile, String otp) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("institute_name", name == null ? "" : name.trim());
        b.addProperty("api_url", apiUrl == null ? "" : apiUrl.trim());
        b.addProperty("mobile", mobile == null ? "" : mobile.trim());
        b.addProperty("otp", otp == null ? "" : otp.trim());
        b.addProperty("auto_extract", false);
        return call("POST", "/admin/institutes/appx/login/otp/verify", b, 60).getAsJsonObject();
    }

    public static JsonObject adminInstituteLoginToken(String name, String apiUrl, String userid, String token) throws ApiException {
        JsonObject b = new JsonObject();
        b.addProperty("institute_name", name == null ? "" : name.trim());
        b.addProperty("api_url", apiUrl == null ? "" : apiUrl.trim());
        b.addProperty("userid", userid == null ? "" : userid.trim());
        b.addProperty("token", token == null ? "" : token.trim());
        b.addProperty("auto_extract", false);
        return call("POST", "/admin/institutes/appx/login/token", b, 60).getAsJsonObject();
    }


    // ---------- student/admin live batches & feed ----------
    public static JsonObject liveBatches(boolean refresh) throws ApiException {
        return call("GET", "/api/batches/live?refresh=" + (refresh ? "true" : "false"), null, 60).getAsJsonObject();
    }

    public static JsonObject liveFeed() throws ApiException {
        return liveFeed(false);
    }

    public static JsonObject liveFeed(boolean refresh) throws ApiException {
        return call("GET", "/api/live/feed?refresh=" + (refresh ? "true" : "false"), null, 30).getAsJsonObject();
    }


    public static JsonObject liveTree(int sessionId, String courseId, String fwHint, boolean refresh) throws ApiException {
        String cid = "", fw = "";
        try {
            cid = URLEncoder.encode(courseId == null ? "" : courseId, "UTF-8");
            fw = URLEncoder.encode(fwHint == null ? "" : fwHint, "UTF-8");
        } catch (Exception ignored) {}
        String qs = "?session_id=" + sessionId + "&course_id=" + cid
                + "&fw_hint=" + fw + "&refresh=" + (refresh ? "true" : "false");
        return call("GET", "/api/live/tree" + qs, null, 60).getAsJsonObject();
    }

    public static JsonObject liveFolder(int sessionId, String courseId, String parentId, String fwHint, boolean refresh) throws ApiException {
        String cid = "", pid = "-1", fw = "";
        try {
            cid = URLEncoder.encode(courseId == null ? "" : courseId, "UTF-8");
            pid = URLEncoder.encode((parentId == null || parentId.isEmpty()) ? "-1" : parentId, "UTF-8");
            fw = URLEncoder.encode(fwHint == null ? "" : fwHint, "UTF-8");
        } catch (Exception ignored) {}
        String qs = "?session_id=" + sessionId + "&course_id=" + cid + "&parent_id=" + pid
                + "&fw_hint=" + fw + "&refresh=" + (refresh ? "true" : "false");
        return call("GET", "/api/live/folder" + qs, null, 45).getAsJsonObject();
    }

    public static JsonObject liveVideo(int sessionId, String courseId, String itemId, String title, boolean folderWise, int ytFlag) throws ApiException {
        String cid = "", iid = "", ttl = "";
        try {
            cid = URLEncoder.encode(courseId == null ? "" : courseId, "UTF-8");
            iid = URLEncoder.encode(itemId == null ? "" : itemId, "UTF-8");
            ttl = URLEncoder.encode(title == null ? "" : title, "UTF-8");
        } catch (Exception ignored) {}
        String qs = "?session_id=" + sessionId + "&course_id=" + cid + "&item_id=" + iid
                + "&title=" + ttl + "&folder_wise=" + (folderWise ? "true" : "false") + "&yt_flag=" + ytFlag;
        return call("GET", "/api/live/video" + qs, null, 60).getAsJsonObject();
    }

    public static String livePdfUrl(int sessionId, String courseId, String itemId, String title, boolean folderWise) {
        String cid = "", iid = "", ttl = "", tok = "", dev = "";
        try {
            cid = URLEncoder.encode(courseId == null ? "" : courseId, "UTF-8");
            iid = URLEncoder.encode(itemId == null ? "" : itemId, "UTF-8");
            ttl = URLEncoder.encode(title == null ? "document" : title, "UTF-8");
            String rawTok = premiumToken != null ? premiumToken : (adminToken != null ? adminToken : "");
            tok = URLEncoder.encode(rawTok, "UTF-8");
            dev = appCtx != null ? URLEncoder.encode(DeviceId.get(appCtx), "UTF-8") : "";
        } catch (Exception ignored) {}
        return baseUrl + "/api/live/pdf?session_id=" + sessionId + "&course_id=" + cid + "&item_id=" + iid
                + "&title=" + ttl + "&folder_wise=" + (folderWise ? "true" : "false")
                + (tok.isEmpty() ? "" : "&token=" + tok)
                + (dev.isEmpty() ? "" : "&device_id=" + dev);
    }

    // ---------- plumbing ----------
    private static JsonElement call(String method, String path, JsonObject body) throws ApiException {
        return call(method, path, body, 60);
    }

    private static JsonElement call(String method, String path, JsonObject body, int timeoutSeconds)
            throws ApiException {
        return call(method, path, body, timeoutSeconds, false);
    }

    private static JsonElement call(String method, String path, JsonObject body, int timeoutSeconds, boolean renewed)
            throws ApiException {
        boolean isAdmin = path.startsWith("/admin") || path.startsWith("/api/appx/directory");
        String token = isAdmin ? adminToken : (premiumToken != null ? premiumToken : adminToken);

        Request.Builder rb = new Request.Builder().url(baseUrl + path);
        if (token != null) rb.header("Authorization", "Bearer " + token);
        if (adminToken != null && !adminToken.isEmpty()) rb.header("X-Admin-Token", adminToken);
        if ((path.startsWith("/study") || path.startsWith("/api/")) && appCtx != null) rb.header("X-Device-Id", DeviceId.get(appCtx));
        String payload = body == null ? "{}" : body.toString();
        switch (method) {
            case "GET": rb.get(); break;
            case "DELETE": rb.delete(); break;
            case "PATCH": rb.patch(RequestBody.create(payload, JSON)); break;
            case "PUT": rb.put(RequestBody.create(payload, JSON)); break;
            default: rb.post(RequestBody.create(payload, JSON));
        }

        OkHttpClient c = timeoutSeconds == 60 ? client
                : client.newBuilder().callTimeout(timeoutSeconds, TimeUnit.SECONDS).build();

        int code;
        String text;
        try (Response r = c.newCall(rb.build()).execute()) {
            code = r.code();
            text = r.body() == null ? "" : r.body().string();
        } catch (InterruptedIOException e) {
            throw new ApiException("The server is waking up. Try again in a minute.");
        } catch (IOException e) {
            throw new ApiException("Cannot reach the server. Check your internet and try again.");
        }

        JsonElement decoded = null;
        try { decoded = JsonParser.parseString(text); } catch (Exception ignored) {}

        if (code == 401 && !path.equals("/admin/login")) {
            if (isAdmin) {
                if (!renewed) {
                    Boolean ok = renewAdmin();
                    if (ok == null) throw new ApiException("Cannot reach the server. Check your internet and try again.");
                    if (ok) return call(method, path, body, timeoutSeconds, true);
                }
                adminLogout();
                throw new ApiException("Session expired. Please log in again.", true);
            }
            if (!renewed && !path.equals("/activate")) {   // the login token may just have run out: renew it quietly
                Boolean ok = renewToken();
                if (ok == null) throw new ApiException("Cannot reach the server. Check your internet and try again.");
                if (ok) return call(method, path, body, timeoutSeconds, true);
            }
            clearPremium();
            throw new ApiException("Your premium key is no longer valid.", true);
        }
        if (code >= 400) {
            String message = "Something went wrong (" + code + ").";
            if (decoded != null && decoded.isJsonObject()) {
                JsonElement d = decoded.getAsJsonObject().get("detail");
                if (d != null && d.isJsonPrimitive()) message = d.getAsString();
            }
            ApiException ex = new ApiException(message);
            ex.httpCode = code;
            throw ex;
        }
        return decoded == null ? new JsonObject() : decoded;
    }

    /** Fetches a small public image (a lecture thumbnail). */
    public static byte[] fetchImage(String url) throws ApiException {
        Request req = new Request.Builder().url(url).build();
        OkHttpClient c = client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build();
        try (Response r = c.newCall(req).execute()) {
            if (r.code() != 200 || r.body() == null) throw new ApiException("No thumbnail.");
            return r.body().bytes();
        } catch (IOException e) {
            throw new ApiException("No thumbnail.");
        }
    }

    /** Downloads a file (PDF). Used by the PDF screen. */
    public static byte[] download(String url, Map<String, String> headers) throws ApiException {
        return download(url, headers, false);
    }

    private static byte[] download(String url, Map<String, String> headers, boolean renewed) throws ApiException {
        Request.Builder rb = new Request.Builder().url(url);
        boolean hasUa = false;
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                rb.header(e.getKey(), e.getValue());
                if ("User-Agent".equalsIgnoreCase(e.getKey())) hasUa = true;
            }
        }
        if (!hasUa) {
            rb.header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36");
        }
        OkHttpClient c = client.newBuilder().callTimeout(90, TimeUnit.SECONDS).followRedirects(true).build();
        try (Response r = c.newCall(rb.build()).execute()) {
            if (r.code() == 401) {
                Boolean ok = renewed ? Boolean.FALSE : renewToken();
                if (ok == null) throw new ApiException("Cannot reach the server. Check your internet and try again.");
                if (ok && headers != null && headers.containsKey("Authorization")) {
                    Map<String, String> h2 = new HashMap<>(headers);
                    h2.putAll(authHeaders());
                    return download(url, h2, true);
                }
                clearPremium();
                throw new ApiException("Your premium key is no longer valid.", true);
            }
            if (!r.isSuccessful() || r.body() == null) {
                throw new ApiException("Could not load PDF (HTTP " + r.code() + "). Please check the PDF link.");
            }
            byte[] b = r.body().bytes();
            int pdfOffset = -1;
            int scanMax = Math.min(b.length - 4, 1024);
            for (int i = 0; i <= scanMax; i++) {
                if (b[i] == 0x25 && b[i + 1] == 0x50 && b[i + 2] == 0x44 && b[i + 3] == 0x46) {
                    pdfOffset = i;
                    break;
                }
            }
            if (pdfOffset < 0) {
                throw new ApiException("This link is not a direct PDF file, so it cannot be shown here.");
            }
            if (pdfOffset > 0) {
                byte[] trimmed = new byte[b.length - pdfOffset];
                System.arraycopy(b, pdfOffset, trimmed, 0, trimmed.length);
                return trimmed;
            }
            return b;
        } catch (IOException e) {
            throw new ApiException("Could not load this PDF. Check your internet and try again.");
        }
    }
}
