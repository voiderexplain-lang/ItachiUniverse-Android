package com.itachi.universe;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;


import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Offline videos. They are saved inside the app's own private folder (never the gallery or the
 * downloads folder), under a plain numeric name with no video extension, so no other app, file
 * manager or gallery can see them. Uninstalling the app removes them.
 */
public final class Downloads {
    private Downloads() {}

    public static final class Item {
        public int id;
        public String title = "", subtitle = "";
        public long size;
    }

    public static final class ActiveItem {
        public int id;
        public String title = "", subtitle = "";
        public int progress;
        public long doneBytes, totalBytes, bytesPerSec;
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.ExecutorService dlQueue = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build();
    private static final Map<Integer, Integer> progress = new ConcurrentHashMap<>();   // id -> 0..100
    private static final Map<Integer, long[]> stats = new ConcurrentHashMap<>();   // id -> {done, total, bytes/sec}
    private static final Map<Integer, AtomicBoolean> cancels = new ConcurrentHashMap<>();
    private static final Map<Integer, String[]> activeMeta = new ConcurrentHashMap<>();
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public static void addListener(Runnable r) { listeners.add(r); }
    public static void removeListener(Runnable r) { listeners.remove(r); }
    private static void ping() { main.post(() -> { for (Runnable r : listeners) r.run(); }); }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "vault");
        d.mkdirs();
        return d;
    }
    public static File file(Context c, int id) { return new File(dir(c), "v" + id + ".bin"); }
    private static File part(Context c, int id) { return new File(dir(c), "v" + id + ".part"); }

    public static boolean has(Context c, int id) { return file(c, id).length() > 0; }
    /** -1 = not downloading, otherwise 0..100. */
    /** {bytes done, total bytes (0 if unknown), bytes per second} while a video is downloading, else null. */
    public static long[] stats(int id) { return stats.get(id); }

    public static int progress(int id) { Integer p = progress.get(id); return p == null ? -1 : p; }
    public static int activeCount() { return progress.size(); }

    public static List<ActiveItem> activeItems() {
        List<ActiveItem> out = new ArrayList<>();
        for (Map.Entry<Integer, Integer> e : progress.entrySet()) {
            ActiveItem a = new ActiveItem();
            a.id = e.getKey();
            a.progress = e.getValue() != null ? e.getValue() : 0;
            String[] m = activeMeta.get(a.id);
            if (m != null && m.length >= 2) { a.title = m[0]; a.subtitle = m[1]; }
            else { a.title = "Video #" + a.id; }
            long[] st = stats.get(a.id);
            if (st != null && st.length >= 3) { a.doneBytes = st[0]; a.totalBytes = st[1]; a.bytesPerSec = st[2]; }
            out.add(a);
        }
        return out;
    }
    public static int averageProgress() {
        if (progress.isEmpty()) return 0;
        int t = 0;
        for (int p : progress.values()) t += p;
        return t / progress.size();
    }

    // ---------- offline PDFs ----------
    public static File pdfFile(Context c, int id) { return new File(dir(c), "p" + id + ".bin"); }
    public static boolean hasPdf(Context c, int id) { return pdfFile(c, id).length() > 0; }

    public static void savePdf(Context c, int id, String title, String subtitle, byte[] data) throws IOException {
        File tmp = new File(dir(c), "p" + id + ".part");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(data); }
        if (!tmp.renameTo(pdfFile(c, id))) throw new IOException("Could not save the PDF.");
        Item it = new Item();
        it.id = id; it.title = title; it.subtitle = subtitle == null ? "" : subtitle;
        rememberIn(c, "pdfs", it);
        ping();
    }

    public static void deletePdf(Context c, int id) {
        pdfFile(c, id).delete();
        JsonArray arr = new JsonArray();
        for (Item o : listPdfs(c)) if (o.id != id) arr.add(toJson(o));
        prefs(c).edit().putString("pdfs", arr.toString()).apply();
        ping();
    }

    public static List<Item> listPdfs(Context c) {
        List<Item> out = new ArrayList<>();
        for (Item it : readItems(c, "pdfs")) {
            if (hasPdf(c, it.id)) { it.size = pdfFile(c, it.id).length(); out.add(it); }
        }
        return out;
    }

    // ---------- list ----------
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("downloads", Context.MODE_PRIVATE); }

    public static List<Item> list(Context c) {
        List<Item> out = new ArrayList<>();
        for (Item it : readItems(c, "items")) {
            if (has(c, it.id)) { it.size = file(c, it.id).length(); out.add(it); }
        }
        return out;
    }

    private static List<Item> readItems(Context c, String key) {
        List<Item> out = new ArrayList<>();
        try {
            JsonArray arr = JsonParser.parseString(prefs(c).getString(key, "[]")).getAsJsonArray();
            for (JsonElement e : arr) {
                JsonObject o = e.getAsJsonObject();
                Item it = new Item();
                it.id = o.get("id").getAsInt();
                it.title = o.has("title") ? o.get("title").getAsString() : "";
                it.subtitle = o.has("subtitle") ? o.get("subtitle").getAsString() : "";
                out.add(it);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void remember(Context c, Item it) { rememberIn(c, "items", it); }

    private static void rememberIn(Context c, String key, Item it) {
        JsonArray arr = new JsonArray();
        for (Item o : readItems(c, key)) if (o.id != it.id) arr.add(toJson(o));
        arr.add(toJson(it));
        prefs(c).edit().putString(key, arr.toString()).apply();
    }

    private static JsonObject toJson(Item i) {
        JsonObject o = new JsonObject();
        o.addProperty("id", i.id);
        o.addProperty("title", i.title);
        o.addProperty("subtitle", i.subtitle);
        return o;
    }

    public static void delete(Context c, int id) {
        file(c, id).delete();
        part(c, id).delete();
        JsonArray arr = new JsonArray();
        for (Item o : list(c)) if (o.id != id) arr.add(toJson(o));
        prefs(c).edit().putString("items", arr.toString()).apply();
        ping();
    }

    public static long totalBytes(Context c) {
        long t = 0;
        for (Item i : list(c)) t += i.size;
        return t;
    }

    public static void cancel(int id) {
        AtomicBoolean f = cancels.get(id);
        if (f != null) f.set(true);
    }

    private static void downloadYoutube(Context c, int id, String url, AtomicBoolean cancel) throws Exception {
        throw new IOException("Direct stream URL unavailable for this video. Please retry.");
    }

    private static Request.Builder buildReq(String url, Map<String, String> headers) {
        Request.Builder rb = new Request.Builder().url(url);
        if (url != null && (url.contains("/s?t=v1.") || url.contains(".workers.dev/"))) {
            try {
                java.net.URL parsed = new java.net.URL(url);
                String origin = parsed.getProtocol() + "://" + parsed.getHost();
                rb.header("Origin", origin);
                rb.header("Referer", origin + "/");
            } catch (Exception ignored) { }
        }
        if (headers != null) {
            for (Map.Entry<String, String> h : headers.entrySet()) rb.header(h.getKey(), h.getValue());
        }
        return rb;
    }

    private static String fetchText(String url, Map<String, String> headers) throws IOException {
        try (Response resp = http.newCall(buildReq(url, headers).build()).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("Playlist fetch failed (" + resp.code() + ").");
            }
            return resp.body().string();
        }
    }

    private static byte[] fetchBytesWithRetry(String url, Map<String, String> headers, AtomicBoolean cancel) throws IOException {
        IOException lastErr = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            if (cancel.get()) throw new IOException("cancelled");
            try (Response resp = http.newCall(buildReq(url, headers).build()).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    lastErr = new IOException("Segment HTTP " + resp.code());
                } else {
                    return resp.body().bytes();
                }
            } catch (IOException e) {
                if (cancel.get()) throw new IOException("cancelled");
                lastErr = e;
            }
            try { Thread.sleep(400L * (attempt + 1)); } catch (InterruptedException ignored) { }
        }
        throw lastErr != null ? lastErr : new IOException("Segment download failed.");
    }

    private static String resolveUrl(String baseUrl, String ref) {
        if (ref == null) return "";
        String r = ref.trim();
        if (r.startsWith("http://") || r.startsWith("https://")) return r;
        try {
            return java.net.URI.create(baseUrl).resolve(r).toString();
        } catch (Exception e) {
            return r;
        }
    }

    private static String extractAttr(String line, String attrName) {
        String key = attrName + "=";
        int idx = line.indexOf(key);
        if (idx < 0) return null;
        int start = idx + key.length();
        if (start >= line.length()) return null;
        if (line.charAt(start) == '"') {
            int end = line.indexOf('"', start + 1);
            return end > start ? line.substring(start + 1, end) : null;
        }
        int end = line.indexOf(',', start);
        return (end > start ? line.substring(start, end) : line.substring(start)).trim();
    }

    private static byte[] parseIvHex(String hex, long seq) {
        byte[] iv = new byte[16];
        if (hex != null) {
            String h = hex.trim();
            if (h.startsWith("0x") || h.startsWith("0X")) h = h.substring(2);
            if (h.length() == 32) {
                for (int i = 0; i < 16; i++) {
                    iv[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
                }
                return iv;
            }
        }
        for (int i = 15; i >= 8; i--) {
            iv[i] = (byte) (seq & 0xFF);
            seq >>>= 8;
        }
        return iv;
    }

    /** Downloads an HLS (.m3u8) VOD lecture into a single playable offline file with live progress. */
    private static void downloadHls(Context c, int id, String m3u8Url, Map<String, String> headers, AtomicBoolean cancel) throws Exception {
        String playlistUrl = m3u8Url;
        String text = fetchText(playlistUrl, headers);

        // 1) If master playlist (#EXT-X-STREAM-INF), select best variant playlist
        if (text.contains("#EXT-X-STREAM-INF")) {
            String[] lines = text.split("\r?\n");
            long bestBw = -1;
            String bestUri = null;
            for (int i = 0; i < lines.length; i++) {
                String ln = lines[i].trim();
                if (ln.startsWith("#EXT-X-STREAM-INF")) {
                    long bw = 0;
                    String bwStr = extractAttr(ln, "BANDWIDTH");
                    if (bwStr != null) {
                        try { bw = Long.parseLong(bwStr.trim()); } catch (Exception ignored) { }
                    }
                    for (int j = i + 1; j < lines.length; j++) {
                        String cand = lines[j].trim();
                        if (cand.isEmpty() || cand.startsWith("#")) continue;
                        if (bestUri == null || bw > bestBw) {
                            bestBw = bw;
                            bestUri = cand;
                        }
                        break;
                    }
                }
            }
            if (bestUri == null) throw new IOException("No playable stream found in playlist.");
            playlistUrl = resolveUrl(playlistUrl, bestUri);
            text = fetchText(playlistUrl, headers);
        }

        // 2) Parse media playlist segments, optional init map, and optional standard HLS AES-128 key
        String[] lines = text.split("\r?\n");
        long mediaSeq = 0;
        String initMapUrl = null;
        String curKeyUri = null;
        String curKeyIv = null;
        List<String[]> segs = new ArrayList<>(); // {segUrl, keyUri, keyIv, seqStr}
        long seqCounter = 0;
        boolean seqSet = false;

        for (String raw : lines) {
            String ln = raw.trim();
            if (ln.isEmpty()) continue;
            if (ln.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                try {
                    mediaSeq = Long.parseLong(ln.substring("#EXT-X-MEDIA-SEQUENCE:".length()).trim());
                    if (!seqSet) { seqCounter = mediaSeq; seqSet = true; }
                } catch (Exception ignored) { }
            } else if (ln.startsWith("#EXT-X-MAP:")) {
                String u = extractAttr(ln, "URI");
                if (u != null && !u.isEmpty()) initMapUrl = resolveUrl(playlistUrl, u);
            } else if (ln.startsWith("#EXT-X-KEY:")) {
                String method = extractAttr(ln, "METHOD");
                if ("NONE".equalsIgnoreCase(method)) {
                    curKeyUri = null;
                    curKeyIv = null;
                } else if ("AES-128".equalsIgnoreCase(method)) {
                    String u = extractAttr(ln, "URI");
                    curKeyUri = (u != null && !u.isEmpty()) ? resolveUrl(playlistUrl, u) : null;
                    curKeyIv = extractAttr(ln, "IV");
                }
            } else if (!ln.startsWith("#")) {
                segs.add(new String[]{ resolveUrl(playlistUrl, ln), curKeyUri, curKeyIv, String.valueOf(seqCounter) });
                seqCounter++;
            }
        }

        if (segs.isEmpty()) throw new IOException("No video segments found in HLS playlist.");

        File part = part(c, id);
        if (part.exists()) part.delete();

        Map<String, byte[]> keyCache = new java.util.HashMap<>();
        long doneBytes = 0;
        long tick = System.currentTimeMillis();
        long tickBytes = 0;
        long bps = 0;
        int totalSegs = segs.size();

        try (java.io.OutputStream out = new java.io.BufferedOutputStream(new FileOutputStream(part, false), 262144)) {
            if (initMapUrl != null) {
                byte[] initData = fetchBytesWithRetry(initMapUrl, headers, cancel);
                out.write(initData);
                doneBytes += initData.length;
            }
            for (int i = 0; i < totalSegs; i++) {
                if (cancel.get()) throw new IOException("cancelled");
                String[] s = segs.get(i);
                byte[] segBytes = fetchBytesWithRetry(s[0], headers, cancel);
                if (s[1] != null) {
                    byte[] keyBytes = keyCache.get(s[1]);
                    if (keyBytes == null) {
                        keyBytes = fetchBytesWithRetry(s[1], headers, cancel);
                        keyCache.put(s[1], keyBytes);
                    }
                    long seqNum = Long.parseLong(s[3]);
                    javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
                    cipher.init(
                            javax.crypto.Cipher.DECRYPT_MODE,
                            new javax.crypto.spec.SecretKeySpec(keyBytes, "AES"),
                            new javax.crypto.spec.IvParameterSpec(parseIvHex(s[2], seqNum))
                    );
                    segBytes = cipher.doFinal(segBytes);
                }
                out.write(segBytes);
                doneBytes += segBytes.length;

                int pct = (int) Math.min(99, ((i + 1L) * 100L) / totalSegs);
                long estTotal = (i + 1) > 0 ? (doneBytes * totalSegs) / (i + 1) : 0;
                long now = System.currentTimeMillis();
                if (now - tick >= 450 || i == totalSegs - 1) {
                    long inst = (doneBytes - tickBytes) * 1000L / Math.max(1L, now - tick);
                    bps = bps == 0 ? inst : (bps * 6 + inst * 4) / 10;
                    tick = now;
                    tickBytes = doneBytes;
                    stats.put(id, new long[]{doneBytes, Math.max(estTotal, doneBytes), bps});
                    progress.put(id, pct);
                    ping();
                } else {
                    progress.put(id, pct);
                }
            }
            out.flush();
        }

        File fin = file(c, id);
        if (fin.exists()) fin.delete();
        if (!part.renameTo(fin)) throw new IOException("Could not save the downloaded video.");
    }

    private static void downloadDirectHttp(Context c, int id, String url, Map<String, String> headers, AtomicBoolean cancel) throws Exception {
        if (url != null && url.toLowerCase(java.util.Locale.US).contains(".m3u8")) {
            downloadHls(c, id, url, headers, cancel);
            return;
        }
        File part = part(c, id);
        long have = part.exists() ? part.length() : 0;
        Request.Builder rb = new Request.Builder().url(url);
        if (url != null && (url.contains("/s?t=v1.") || url.contains(".workers.dev/"))) {
            try {
                java.net.URL parsed = new java.net.URL(url);
                String origin = parsed.getProtocol() + "://" + parsed.getHost();
                rb.header("Origin", origin);
                rb.header("Referer", origin + "/");
            } catch (Exception ignored) { }
        }
        if (headers != null) {
            for (Map.Entry<String, String> h : headers.entrySet()) rb.header(h.getKey(), h.getValue());
        }
        if (have > 0) rb.header("Range", "bytes=" + have + "-");
        try (Response resp = http.newCall(rb.build()).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) throw new IOException("The server did not give the video (" + resp.code() + ").");
            String type = String.valueOf(resp.header("Content-Type", "")).toLowerCase();
            if (type.startsWith("text/")) throw new IOException("This link is a web page, not a video file.");
            boolean resumed = resp.code() == 206 && have > 0;
            if (!resumed) have = 0;
            long total = resp.body().contentLength() + have;
            try (InputStream in = resp.body().byteStream(); java.io.OutputStream out = new java.io.BufferedOutputStream(new FileOutputStream(part, resumed), 262144)) {
                byte[] buf = new byte[262144];
                long done = have;
                int n, last = -1;
                long tick = System.currentTimeMillis(), tickBytes = done, bps = 0;
                while ((n = in.read(buf)) > 0) {
                    if (cancel.get()) throw new IOException("cancelled");
                    out.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - tick >= 500) {
                        long inst = (done - tickBytes) * 1000 / Math.max(1, now - tick);
                        bps = bps == 0 ? inst : (bps * 6 + inst * 4) / 10;
                        tick = now;
                        tickBytes = done;
                        stats.put(id, new long[]{done, Math.max(total, 0), bps});
                        if (total > 0) progress.put(id, (int) Math.min(99, done * 100 / total));
                        ping();
                    } else if (total > 0) {
                        int p = (int) Math.min(99, done * 100 / total);
                        if (p != last) { last = p; progress.put(id, p); }
                    }
                }
            }
        }
        File fin = file(c, id);
        if (!part.renameTo(fin)) throw new IOException("Could not save the file.");
    }

    // ---------- download ----------
    /** Starts saving a lecture's video. onFail runs on the main thread with a readable message. */
    public static void start(Context ctx, int id, String title, String subtitle, java.util.function.Consumer<String> onFail) {
        start(ctx, id, title, subtitle, false, onFail);
    }

    /** Saves the PDF notes of a lecture next to its video so both sit in the same folder offline. */
    private static void savePdfFor(Context c, int id, String title, String subtitle) {
        try {
            if (hasPdf(c, id)) return;
            Models.PlaySource src = Api.playSource(id, "pdf");
            byte[] data = Api.download(MediaLinks.directPdfUrl(src.url), src.headers);
            savePdf(c, id, title, subtitle, data);
        } catch (Exception ignored) {
            // the video is already saved; the PDF can still be saved from the PDF screen
        }
    }

    public static void start(Context ctx, int id, String title, String subtitle, boolean withPdf, java.util.function.Consumer<String> onFail) {
        final Context c = ctx.getApplicationContext();
        if (progress.containsKey(id) || has(c, id)) return;
        final AtomicBoolean cancel = new AtomicBoolean(false);
        cancels.put(id, cancel);
        activeMeta.put(id, new String[]{title == null ? "" : title, subtitle == null ? "" : subtitle});
        progress.put(id, 0);
        ping();
        ContextCompat.startForegroundService(c, new Intent(c, DownloadService.class));

        dlQueue.execute(() -> {
            String error = null;
            try {
                Models.PlaySource src = Api.playSource(id, "video");
                if (MediaLinks.youtubeId(src.url) != null) {
                    boolean downloaded = false;
                    // 1) Try backend extractor: downloadUrl (MP4 or HLS), then muxed/HLS stream options
                    java.util.List<String> candidates = new java.util.ArrayList<>();
                    try {
                        Models.StreamBundle bundle = Api.playStreams(id, false);
                        if (bundle != null) {
                            if (bundle.downloadUrl != null && !bundle.downloadUrl.trim().isEmpty()) {
                                candidates.add(bundle.downloadUrl.trim());
                            }
                            if (bundle.streams != null) {
                                // Prefer muxed MP4 first, then HLS (.m3u8), then any other playable stream
                                for (Models.StreamOption opt : bundle.streams) {
                                    if (opt != null && opt.url != null && !opt.url.trim().isEmpty()
                                            && ("muxed".equalsIgnoreCase(opt.kind) || "mp4".equalsIgnoreCase(opt.kind))) {
                                        if (!candidates.contains(opt.url.trim())) candidates.add(opt.url.trim());
                                    }
                                }
                                for (Models.StreamOption opt : bundle.streams) {
                                    if (opt != null && opt.url != null && !opt.url.trim().isEmpty()
                                            && ("hls".equalsIgnoreCase(opt.kind) || opt.url.toLowerCase(java.util.Locale.US).contains(".m3u8"))) {
                                        if (!candidates.contains(opt.url.trim())) candidates.add(opt.url.trim());
                                    }
                                }
                                for (Models.StreamOption opt : bundle.streams) {
                                    if (opt != null && opt.url != null && !opt.url.trim().isEmpty()) {
                                        if (!candidates.contains(opt.url.trim())) candidates.add(opt.url.trim());
                                    }
                                }
                            }
                            if (bundle.url != null && !bundle.url.trim().isEmpty() && !candidates.contains(bundle.url.trim())) {
                                candidates.add(bundle.url.trim());
                            }
                        }
                    } catch (Exception ignored) {}

                    for (String candUrl : candidates) {
                        if (cancel.get()) throw new IOException("cancelled");
                        try {
                            downloadDirectHttp(c, id, candUrl, java.util.Collections.emptyMap(), cancel);
                            downloaded = true;
                            break;
                        } catch (Exception ignored) {
                            if (cancel.get()) throw new IOException("cancelled");
                            part(c, id).delete();
                        }
                    }
                    if (!downloaded) {
                        downloadYoutube(c, id, src.url, cancel);
                    }
                    Item it = new Item();
                    it.id = id; it.title = title; it.subtitle = subtitle;
                    it.size = file(c, id).length();
                    remember(c, it);
                } else {
                    downloadDirectHttp(c, id, src.url, src.headers, cancel);
                    Item it = new Item();
                    it.id = id; it.title = title; it.subtitle = subtitle;
                    it.size = file(c, id).length();
                    remember(c, it);
                }
                if (withPdf) { progress.put(id, 99); ping(); savePdfFor(c, id, title, subtitle); }
            } catch (Exception e) {
                boolean wasCancelled = cancel.get() || "cancelled".equals(e.getMessage());
                error = wasCancelled ? null : (e.getMessage() == null ? "Download failed." : e.getMessage());
                if (wasCancelled) {
                    part(c, id).delete();
                    File[] ytFiles = dir(c).listFiles((parent, name) -> name.startsWith("yt" + id + "."));
                    if (ytFiles != null) for (File f : ytFiles) f.delete();
                }
            } finally {
                progress.remove(id);
                activeMeta.remove(id);
                stats.remove(id);
                cancels.remove(id);
                ping();
            }
            if (error != null && onFail != null) { final String m = error; main.post(() -> onFail.accept(m)); }
        });
    }

    public static int liveVaultId(int sessionId, String courseId, String itemId) {
        String key = "live:" + sessionId + ":" + (courseId == null ? "" : courseId) + ":" + (itemId == null ? "" : itemId);
        return (key.hashCode() & 0x1FFFFFFF) | 0x20000000;
    }

    /** Downloads any AppX / Live Institute video (MP4 or HLS .m3u8) into the private offline vault. */
    public static void startLiveVideo(
            Context ctx,
            int sessionId,
            String courseId,
            String itemId,
            String title,
            String subtitle,
            boolean folderWise,
            int ytFlag,
            java.util.function.Consumer<String> onFail
    ) {
        final Context c = ctx.getApplicationContext();
        final int id = liveVaultId(sessionId, courseId, itemId);
        if (progress.containsKey(id) || has(c, id)) return;
        final AtomicBoolean cancel = new AtomicBoolean(false);
        cancels.put(id, cancel);
        activeMeta.put(id, new String[]{title == null ? "Video" : title, subtitle == null ? "Live Batch" : subtitle});
        progress.put(id, 0);
        ping();
        ContextCompat.startForegroundService(c, new Intent(c, DownloadService.class));

        dlQueue.execute(() -> {
            String error = null;
            try {
                JsonObject res = Api.liveVideo(sessionId, courseId, itemId, title, folderWise, ytFlag);
                JsonArray arr = (res != null && res.has("streams") && res.get("streams").isJsonArray())
                        ? res.getAsJsonArray("streams") : new JsonArray();
                java.util.List<String> urls = new java.util.ArrayList<>();
                // Prefer direct MP4/non-HLS first, then HLS (.m3u8), skipping raw youtube watch URLs
                for (JsonElement el : arr) {
                    if (!el.isJsonObject()) continue;
                    String u = Models.str(el.getAsJsonObject(), "url");
                    if (u.startsWith("http") && MediaLinks.youtubeId(u) == null && !u.toLowerCase(java.util.Locale.US).contains(".m3u8")) {
                        if (!urls.contains(u)) urls.add(u);
                    }
                }
                for (JsonElement el : arr) {
                    if (!el.isJsonObject()) continue;
                    String u = Models.str(el.getAsJsonObject(), "url");
                    if (u.startsWith("http") && MediaLinks.youtubeId(u) == null && u.toLowerCase(java.util.Locale.US).contains(".m3u8")) {
                        if (!urls.contains(u)) urls.add(u);
                    }
                }
                if (urls.isEmpty()) {
                    throw new IOException("No downloadable video stream found for this lecture.");
                }
                boolean ok = false;
                Exception lastEx = null;
                for (String u : urls) {
                    if (cancel.get()) throw new IOException("cancelled");
                    try {
                        downloadDirectHttp(c, id, u, java.util.Collections.emptyMap(), cancel);
                        ok = true;
                        break;
                    } catch (Exception ex) {
                        if (cancel.get()) throw new IOException("cancelled");
                        part(c, id).delete();
                        lastEx = ex;
                    }
                }
                if (!ok) {
                    throw lastEx != null ? lastEx : new IOException("Download failed.");
                }
                Item it = new Item();
                it.id = id;
                it.title = title == null ? "Video" : title;
                it.subtitle = subtitle == null ? "Live Batch" : subtitle;
                it.size = file(c, id).length();
                remember(c, it);
            } catch (Exception e) {
                boolean wasCancelled = cancel.get() || "cancelled".equals(e.getMessage());
                error = wasCancelled ? null : (e.getMessage() == null ? "Download failed." : e.getMessage());
                if (wasCancelled) part(c, id).delete();
            } finally {
                progress.remove(id);
                activeMeta.remove(id);
                stats.remove(id);
                cancels.remove(id);
                ping();
            }
            if (error != null && onFail != null) {
                final String m = error;
                main.post(() -> onFail.accept(m));
            }
        });
    }
}
