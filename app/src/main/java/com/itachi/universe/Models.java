package com.itachi.universe;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class Models {
    private Models() {}

    public static final int[] TINTS = {0xFFE63950, 0xFFFF5A36, 0xFFA3122A, 0xFFFF8A4D};

    public static class Lecture {
        public int id;
        public String title;
        public boolean hasVideo, hasPdf, free;
        public int duration;   // seconds, 0 = not known yet
        public String thumbV = "";   // changes when the admin sets another thumbnail link; empty = none
        public List<String> qualities = new ArrayList<>();
        public int sortOrder = 0;
        public boolean isNew = false;
    }

    public static class UnitItem {
        public String name;
        public int id;
        public String thumbV = "";
        public int sortOrder = 0;
        public boolean isNew = false;
        public List<Lecture> lectures = new ArrayList<>();

        public int videos() { int n = 0; for (Lecture l : lectures) if (l.hasVideo) n++; return n; }
        public int pdfs() { int n = 0; for (Lecture l : lectures) if (l.hasPdf) n++; return n; }
        public int freeCount() { int n = 0; for (Lecture l : lectures) if (l.free) n++; return n; }
    }

    public static class Subject {
        public String name;
        public int id;
        public String thumbV = "";
        public int sortOrder = 0;
        public boolean isNew = false;
        public int tint;
        public List<UnitItem> units = new ArrayList<>();
        /** Lectures added straight into the subject, outside any unit. */
        public UnitItem direct = new UnitItem();

        public int lectures() { int n = direct.videos(); for (UnitItem u : units) n += u.videos(); return n; }
    }

    public static class Batch {
        public String name;
        public int id;
        public String category = "courses";
        public boolean hidden = false;
        public String visibility = "public";
        public int price = 0;
        public int sortOrder = 0;
        public boolean isNew = false;
        public String thumbV = "";
        public boolean isDirectRoot() { return name != null && name.startsWith("__direct__"); }
        public int tint;
        public List<Subject> subjects = new ArrayList<>();
        /** Lectures added straight into the batch, outside any subject. */
        public UnitItem direct = new UnitItem();

        public int lectures() { int n = direct.videos(); for (Subject s : subjects) n += s.lectures(); return n; }
    }

    /** Where to get a video or PDF: a URL plus any headers the request needs. */
    /** One extracted video quality option returned by /play/{id}/streams. */
    public static class StreamOption {
        public String key = "";
        public String kind = "combined";   // "combined" (video+audio) or "video" (DASH video-only)
        public String label = "";          // e.g. "1080p"
        public int height;
        public int fps;
        public String ext = "mp4";
        public String size = "";           // e.g. "48.2 MB"
        public String url = "";

        public String displayTitle() {
            if (height >= 2160) return label + " • 4K Ultra HD";
            if (height >= 1440) return label + " • 2K QHD";
            if (height >= 1080) return label + " • Full HD";
            if (height >= 720) return label + " • HD";
            return label.isEmpty() ? "Default" : label;
        }

        public String displaySubtitle() {
            StringBuilder sb = new StringBuilder();
            if (fps >= 48) sb.append(fps).append("fps");
            if (!size.isEmpty()) {
                if (sb.length() > 0) sb.append(" • ");
                sb.append(size);
            }
            if (sb.length() > 0) sb.append(" • ");
            sb.append("combined".equals(kind) ? "Direct Audio+Video" : "HD Adaptive Stream");
            return sb.toString();
        }
    }

    /** Multi-quality stream response for Player 2 & fast downloads. */
    public static class StreamBundle {
        public String kind = "";          // "youtube_streams", "direct", "stream"
        public String url = "";           // set when kind == "direct"
        public String videoId = "";
        public String title = "";
        public int duration;
        public long expiresAtMs;
        public String audioUrl = "";
        public String downloadUrl = "";
        public List<StreamOption> streams = new ArrayList<>();

        public static StreamBundle from(JsonObject j) {
            StreamBundle b = new StreamBundle();
            b.kind = str(j, "kind");
            b.url = str(j, "url");
            b.videoId = str(j, "video_id");
            b.title = str(j, "title");
            b.duration = num(j, "duration");
            JsonElement exp = j.get("expires_at_ms");
            b.expiresAtMs = (exp == null || exp.isJsonNull()) ? 0L : exp.getAsLong();
            b.audioUrl = str(j, "audio_url");
            b.downloadUrl = str(j, "download_url");
            if (j.has("streams") && j.get("streams").isJsonArray()) {
                for (JsonElement e : j.getAsJsonArray("streams")) {
                    if (!e.isJsonObject()) continue;
                    JsonObject o = e.getAsJsonObject();
                    StreamOption opt = new StreamOption();
                    opt.key = str(o, "key");
                    opt.kind = str(o, "kind");
                    opt.label = str(o, "label");
                    opt.height = num(o, "height");
                    opt.fps = num(o, "fps");
                    opt.ext = str(o, "ext");
                    opt.size = str(o, "size");
                    opt.url = str(o, "url");
                    if (!opt.url.isEmpty()) b.streams.add(opt);
                }
            }
            return b;
        }
    }

    public static class PlaySource {
        public final String url;
        public final Map<String, String> headers;

        public PlaySource(String url, Map<String, String> headers) {
            this.url = url;
            this.headers = headers;
        }
    }

    public static class AdminKey {
        public String key, deviceId, note, status, expiresAt;
        public int daysLeft;
        public List<Integer> batchIds = new ArrayList<>();

        public static AdminKey from(JsonObject j) {
            AdminKey k = new AdminKey();
            k.key = str(j, "key");
            k.deviceId = str(j, "device_id");
            k.note = str(j, "note");
            k.status = str(j, "status");
            k.expiresAt = str(j, "expires_at");
            k.daysLeft = j.has("days_left") && !j.get("days_left").isJsonNull() ? j.get("days_left").getAsInt() : 0;
            if (j.has("batch_ids") && j.get("batch_ids").isJsonArray()) {
                for (JsonElement el : j.getAsJsonArray("batch_ids")) {
                    try { k.batchIds.add(el.getAsInt()); } catch (Exception ignored) {}
                }
            }
            return k;
        }
    }

    public static class AdminStats {
        public int total, active, expired, revoked;
        public int orders, revenue, ordersToday, revenueWeek;
        public List<String> top = new ArrayList<>();  // "title  -  12 views"

        public static AdminStats from(JsonObject j) {
            AdminStats s = new AdminStats();
            s.orders = num(j, "orders");
            s.revenue = num(j, "revenue");
            s.ordersToday = num(j, "orders_today");
            s.revenueWeek = num(j, "revenue_week");
            if (j.has("top_lectures") && j.get("top_lectures").isJsonArray()) {
                for (JsonElement e : j.getAsJsonArray("top_lectures")) {
                    JsonObject t = e.getAsJsonObject();
                    s.top.add(str(t, "title") + "  -  " + num(t, "views") + " views");
                }
            }
            s.total = num(j, "total");
            s.active = num(j, "active");
            s.expired = num(j, "expired");
            s.revoked = num(j, "revoked");
            return s;
        }
    }

    // ---------- JSON helpers ----------
    public static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return (e == null || e.isJsonNull()) ? "" : e.getAsString();
    }

    public static int num(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return (e == null || e.isJsonNull()) ? 0 : e.getAsInt();
    }

    public static boolean bool(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && !e.isJsonNull() && e.getAsBoolean();
    }

    /** Turns the server's /catalog "batches" array into model objects. Colors are picked by position. */
    private static void readLectures(JsonObject parent, UnitItem into) {
        if (!parent.has("lectures") || !parent.get("lectures").isJsonArray()) return;
        for (JsonElement le : parent.getAsJsonArray("lectures")) {
            JsonObject l = le.getAsJsonObject();
            Lecture lec = new Lecture();
            lec.id = num(l, "id");
            lec.title = str(l, "title");
            lec.hasVideo = bool(l, "has_video");
            lec.hasPdf = bool(l, "has_pdf");
            lec.free = bool(l, "free");
            lec.duration = num(l, "duration");
            lec.thumbV = str(l, "thumb_v");
            lec.sortOrder = num(l, "sort_order");
            lec.isNew = bool(l, "is_new");
            if (l.has("qualities") && l.get("qualities").isJsonArray()) {
                for (JsonElement qe : l.getAsJsonArray("qualities")) {
                    if (qe != null && !qe.isJsonNull()) lec.qualities.add(qe.getAsString());
                }
            }
            into.lectures.add(lec);
        }
    }

    public static List<Batch> parseCatalog(JsonArray json) {
        List<Batch> out = new ArrayList<>();
        for (int bi = 0; bi < json.size(); bi++) {
            JsonObject b = json.get(bi).getAsJsonObject();
            Batch batch = new Batch();
            batch.name = str(b, "name");
            batch.id = num(b, "id");
            String cat = str(b, "category");
            batch.category = (cat == null || cat.isEmpty()) ? "courses" : cat.toLowerCase();
            String vis = str(b, "visibility");
            batch.visibility = (vis == null || vis.isEmpty()) ? (bool(b, "hidden") ? "admin" : "public") : vis.toLowerCase();
            batch.hidden = !"public".equals(batch.visibility);
            batch.thumbV = str(b, "thumb_v");
            batch.price = num(b, "price");
            batch.sortOrder = num(b, "sort_order");
            batch.isNew = bool(b, "is_new");
            batch.tint = TINTS[bi % 4];
            batch.direct.name = "Videos";
            readLectures(b, batch.direct);
            JsonArray subjects = b.getAsJsonArray("subjects");
            for (int si = 0; si < subjects.size(); si++) {
                JsonObject s = subjects.get(si).getAsJsonObject();
                Subject subject = new Subject();
                subject.name = str(s, "name");
                subject.id = num(s, "id");
                subject.thumbV = str(s, "thumb_v");
                subject.sortOrder = num(s, "sort_order");
                subject.isNew = bool(s, "is_new");
                subject.tint = TINTS[si % 4];
                subject.direct.name = "Videos";
                readLectures(s, subject.direct);
                for (JsonElement ue : s.getAsJsonArray("units")) {
                    JsonObject u = ue.getAsJsonObject();
                    UnitItem unit = new UnitItem();
                    unit.name = str(u, "name");
                    unit.id = num(u, "id");
                    unit.thumbV = str(u, "thumb_v");
                    unit.sortOrder = num(u, "sort_order");
                    unit.isNew = bool(u, "is_new");
                    readLectures(u, unit);
                    subject.units.add(unit);
                }
                batch.subjects.add(subject);
            }
            out.add(batch);
        }
        return out;
    }
}
