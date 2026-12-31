package com.itachi.universe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Thumbnails of lectures and folders: loaded once from the server, then kept in memory and on the phone. */
public final class Thumbs {
    private Thumbs() {}

    private static final LruCache<String, Bitmap> mem = new LruCache<String, Bitmap>(8 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };

    private static Bitmap decodeSampled(byte[] data, File file, int maxDim) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        if (data != null) BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        else BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int w = bounds.outWidth, h = bounds.outHeight;
        int sample = 1;
        while (w / sample > maxDim || h / sample > maxDim) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        return data != null ? BitmapFactory.decodeByteArray(data, 0, data.length, opts)
                : BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
    }
    private static final Set<String> missing = Collections.synchronizedSet(new HashSet<>());

    private static File file(Context c, String key) {
        File d = new File(c.getCacheDir(), "thumbs");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return new File(d, key + ".jpg");
    }

    /** Thumbnail of a lecture (its own custom picture, else the YouTube / Telegram preview). */
    public static void load(Context c, ImageView iv, int id, String version) {
        fetch(c, iv, "l" + id + "_" + version, "/media/" + id + "/thumb", true);
    }

    /** Custom thumbnail of a folder. kind = batch | subject | unit. */
    public static void loadFolder(Context c, ImageView iv, String kind, int id, String version) {
        fetch(c, iv, kind.charAt(0) + "" + id + "_" + version, "/thumb/" + kind + "/" + id, false);
    }

    /** Same as loadFolder, but hands the picture to [cb] (on the main thread) instead of an ImageView. Used by the Compose screens. */
    public static void loadFolderBitmap(Context c, String kind, int id, String version, java.util.function.Consumer<Bitmap> cb) {
        ImageView proxy = new ImageView(c) {
            @Override public void setImageBitmap(Bitmap b) { if (b != null) cb.accept(b); }
        };
        loadFolder(c, proxy, kind, id, version);
    }

    /** Same as load, but hands the lecture picture to [cb] (main thread). Used by the Compose screens. */
    public static void loadLectureBitmap(Context c, int id, String version, java.util.function.Consumer<Bitmap> cb) {
        ImageView proxy = new ImageView(c) {
            @Override public void setImageBitmap(Bitmap b) { if (b != null) cb.accept(b); }
        };
        load(c, proxy, id, version);
    }


    /** Loads any relative backend thumbnail path (e.g. /api/live/batch-thumb?... or /thumb/default?...) with disk+memory cache. */
    public static void loadPathBitmap(Context c, String cacheKey, String path, java.util.function.Consumer<Bitmap> cb) {
        if (cacheKey == null || cacheKey.isEmpty() || path == null || path.isEmpty()) return;
        ImageView proxy = new ImageView(c) {
            @Override public void setImageBitmap(Bitmap b) { if (b != null) cb.accept(b); }
        };
        fetch(c, proxy, cacheKey.replaceAll("[^A-Za-z0-9_.-]", "_"), path, false);
    }

    /** A rounded picture tile for a folder. Returns [fallback] when the folder has no custom thumbnail. */
    public static android.view.View folderTile(Context c, android.view.View fallback, String kind, int id, String version,
                                               int wDp, int hDp) {
        if (version == null || version.isEmpty()) return fallback;
        FrameLayout f = new FrameLayout(c);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0x33FFFFFF);
        g.setCornerRadius(UI.dp(c, 12));
        f.setBackground(g);
        f.setClipToOutline(true);
        f.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        ImageView img = new ImageView(c);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        f.addView(img, new FrameLayout.LayoutParams(-1, -1));
        loadFolder(c, img, kind, id, version);
        f.setLayoutParams(wDp < 0 ? new android.widget.LinearLayout.LayoutParams(-1, UI.dp(c, hDp))
                : new android.widget.LinearLayout.LayoutParams(UI.dp(c, wDp), UI.dp(c, hDp)));
        return f;
    }

    private static void fetch(Context c, ImageView iv, String key, String path, boolean crop43) {
        final Context app = c.getApplicationContext();
        iv.setTag(R.id.thumb_tag, key);
        Bitmap hit = mem.get(key);
        if (hit != null) { iv.setImageBitmap(hit); return; }
        iv.setImageDrawable(null);
        if (missing.contains(key)) return;
        Api.async(() -> {
            File f = file(app, key);
            byte[] data = null;
            if (f.length() == 0) {
                try {
                    data = Api.fetchImage(Api.baseUrl() + path);
                } catch (Api.ApiException e) {
                    missing.add(key);
                    return null;
                }
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); } catch (Exception ignored) {}
            }
            Bitmap b = decodeSampled(data, f, 480);
            if (b == null) { //noinspection ResultOfMethodCallIgnored
                f.delete(); missing.add(key); return null; }
            if (crop43 && b.getWidth() * 3 == b.getHeight() * 4) {   // 4:3 image with black bars above and below: keep the 16:9 middle
                int h = b.getHeight() * 3 / 4;
                b = Bitmap.createBitmap(b, 0, (b.getHeight() - h) / 2, b.getWidth(), h);
            }
            mem.put(key, b);
            return b;
        }, new Api.Callback<Bitmap>() {
            @Override public void onSuccess(Bitmap b) {
                Object t = iv.getTag(R.id.thumb_tag);
                if (b == null || !key.equals(t)) return;   // the row was reused for another item
                iv.setAlpha(0f);
                iv.setImageBitmap(b);
                iv.animate().alpha(1f).setDuration(260).start();
            }
            @Override public void onError(Api.ApiException e) {}
        });
    }
}
