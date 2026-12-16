package com.itachi.universe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * In-app update. Each build is published as a GitHub Release (see the workflow). The app reads
 * the latest release, downloads its APK and opens Android's installer. Android always asks the
 * user to confirm the install, so an update can never be fully silent.
 */
public final class Updater {
    private Updater() {}

    private static final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static boolean checkedThisLaunch = false;

    static final class Info {
        int code;
        String name;
        String url;
        String notes;
    }

    private static boolean alive(Activity a) { return !a.isFinishing() && !a.isDestroyed(); }

    private static boolean isGitLab() {
        return BuildConfig.GITLAB_BASE_URL != null && !BuildConfig.GITLAB_BASE_URL.isEmpty();
    }

    private static String releasePageUrl() {
        if (isGitLab()) {
            return BuildConfig.GITLAB_BASE_URL + "/" + BuildConfig.UPDATE_REPO + "/-/releases";
        }
        return "https://github.com/" + BuildConfig.UPDATE_REPO + "/releases/latest";
    }

    static Info fetchLatest() throws Api.ApiException {
        String repo = BuildConfig.UPDATE_REPO;
        if (repo == null || repo.isEmpty()) throw new Api.ApiException("Updates are not set up in this build.");
        if (isGitLab()) {
            String encodedRepo = repo.replace("/", "%2F");
            Request req = new Request.Builder()
                    .url(BuildConfig.GITLAB_BASE_URL + "/api/v4/projects/" + encodedRepo + "/releases?per_page=1")
                    .header("Accept", "application/json")
                    .build();
            try (Response resp = http.newCall(req).execute()) {
                if (resp.code() == 404) throw new Api.ApiException("No update has been published yet.");
                if (!resp.isSuccessful() || resp.body() == null) throw new Api.ApiException("Could not check for updates.");
                JsonArray arr = JsonParser.parseString(resp.body().string()).getAsJsonArray();
                if (arr == null || arr.size() == 0) throw new Api.ApiException("No update has been published yet.");
                JsonObject o = arr.get(0).getAsJsonObject();
                Info info = new Info();
                info.code = Integer.parseInt(o.get("tag_name").getAsString().replaceAll("[^0-9]", ""));
                info.name = "1.0." + (info.code - 1000);
                info.notes = o.has("description") && !o.get("description").isJsonNull() ? o.get("description").getAsString().trim() : "";
                if (o.has("assets") && o.get("assets").isJsonObject()) {
                    JsonObject assetsObj = o.getAsJsonObject("assets");
                    JsonArray links = assetsObj.getAsJsonArray("links");
                    if (links != null) {
                        for (JsonElement e : links) {
                            JsonObject link = e.getAsJsonObject();
                            String u = link.has("direct_asset_url") && !link.get("direct_asset_url").isJsonNull()
                                    ? link.get("direct_asset_url").getAsString()
                                    : (link.has("url") ? link.get("url").getAsString() : "");
                            if (u.endsWith(".apk") || (link.has("name") && link.get("name").getAsString().endsWith(".apk"))) {
                                info.url = u;
                                break;
                            }
                        }
                    }
                }
                if (info.url == null) throw new Api.ApiException("The latest release has no APK file.");
                return info;
            } catch (IOException e) {
                throw new Api.ApiException("No internet connection.");
            } catch (RuntimeException e) {
                throw new Api.ApiException("Could not read the update information.");
            }
        }
        Request req = new Request.Builder()
                .url("https://api.github.com/repos/" + repo + "/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .build();
        try (Response resp = http.newCall(req).execute()) {
            if (resp.code() == 404) throw new Api.ApiException("No update has been published yet.");
            if (!resp.isSuccessful() || resp.body() == null) throw new Api.ApiException("Could not check for updates.");
            JsonObject o = JsonParser.parseString(resp.body().string()).getAsJsonObject();
            Info info = new Info();
            info.code = Integer.parseInt(o.get("tag_name").getAsString().replaceAll("[^0-9]", ""));
            info.name = "1.0." + (info.code - 1000);
            info.notes = o.has("body") && !o.get("body").isJsonNull() ? o.get("body").getAsString().trim() : "";
            JsonArray assets = o.getAsJsonArray("assets");
            if (assets != null) {
                for (JsonElement e : assets) {
                    JsonObject asset = e.getAsJsonObject();
                    if (asset.get("name").getAsString().endsWith(".apk")) {
                        info.url = asset.get("browser_download_url").getAsString();
                        break;
                    }
                }
            }
            if (info.url == null) throw new Api.ApiException("The latest release has no APK file.");
            return info;
        } catch (IOException e) {
            throw new Api.ApiException("No internet connection.");
        } catch (RuntimeException e) {
            throw new Api.ApiException("Could not read the update information.");
        }
    }

    /** manual = the user tapped "Check for updates". Automatic checks only speak up if there is news. */
    public static void check(Activity a, boolean manual) {
        if (!manual && checkedThisLaunch) return;
        checkedThisLaunch = true;
        if (manual) GlassToast.show(a, "Checking for updates...");
        Api.async(Updater::fetchLatest, new Api.Callback<Info>() {
            @Override public void onSuccess(Info i) {
                if (!alive(a)) return;
                if (i.code > BuildConfig.VERSION_CODE) showUpdate(a, i);
                else if (manual) GlassToast.show(a, "You are on the latest version.");
            }
            @Override public void onError(Api.ApiException e) {
                if (manual && alive(a)) GlassToast.show(a, e.getMessage());
            }
        });
    }

    private static void showUpdate(Activity a, Info i) {
        String msg = "Version " + i.name + " is ready to install.";
        if (!i.notes.isEmpty()) msg += "\n\n" + i.notes;
        msg += "\n\nIf Android says \"Blocked by Play Protect\", tap More details, then Install anyway.";
        new GlassDialog.Builder(a)
                .setTitle("Update available")
                .setMessage(msg)
                .setPositiveButton("Update now", (d, w) -> download(a, i))
                .setNegativeButton("Open link", (d, w) -> openReleasePage(a))
                .setNeutralButton("Later", null)
                .show();
    }

    private static boolean hasInstallPermissionInManifest(Activity a) {
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), PackageManager.GET_PERMISSIONS);
            if (pi.requestedPermissions != null) {
                for (String p : pi.requestedPermissions) {
                    if (Manifest.permission.REQUEST_INSTALL_PACKAGES.equals(p)) return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    private static void openDirectDownload(Activity a, Info info) {
        try {
            String target = (info != null && info.url != null && !info.url.isEmpty())
                    ? info.url
                    : releasePageUrl();
            GlassToast.show(a, "Downloading update in browser...");
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)));
        } catch (Exception e) {
            openReleasePage(a);
        }
    }

    private static void download(Activity a, Info info) {
        // Without REQUEST_INSTALL_PACKAGES (kept off to avoid Play Protect flags),
        // open the direct APK download in the browser cleanly instead of crashing.
        if (!hasInstallPermissionInManifest(a)) {
            openDirectDownload(a, info);
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            try {
                new GlassDialog.Builder(a)
                        .setTitle("Allow installing updates")
                        .setMessage("Android needs your permission once. Tap Open settings, turn on \"Allow from this source\", "
                                + "then come back and tap Update again.")
                        .setPositiveButton("Open settings", (d, w) -> {
                            try {
                                a.startActivity(new Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
                            } catch (Exception ex) {
                                openDirectDownload(a, info);
                            }
                        })
                        .setNegativeButton("Download in browser", (d, w) -> openDirectDownload(a, info))
                        .show();
            } catch (Exception e) {
                openDirectDownload(a, info);
            }
            return;
        }

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = UI.dp(a, 24);
        box.setPadding(pad, pad, pad, UI.dp(a, 8));
        TextView label = new TextView(a);
        label.setText("Downloading 0%");
        label.setTextColor(UI.text(a));
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(label);
        box.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        label.setGravity(Gravity.START);

        AtomicBoolean cancel = new AtomicBoolean(false);
        GlassDialog dialog = new GlassDialog.Builder(a)
                .setTitle("Updating")
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("Cancel", (d, w) -> cancel.set(true))
                .create();
        dialog.show();

        new Thread(() -> {
            File dir = new File(a.getCacheDir(), "updates");
            dir.mkdirs();
            File apk = new File(dir, "itachi.apk");
            try (Response resp = http.newCall(new Request.Builder().url(info.url).build()).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) throw new IOException("bad response");
                long total = resp.body().contentLength();
                try (InputStream in = resp.body().byteStream(); FileOutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[32768];
                    long done = 0;
                    int n, last = -1;
                    while ((n = in.read(buf)) > 0) {
                        if (cancel.get()) throw new IOException("cancelled");
                        out.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int pct = (int) (done * 100 / total);
                            if (pct != last) {
                                last = pct;
                                final int p = pct;
                                main.post(() -> { bar.setProgress(p); label.setText("Downloading " + p + "%"); });
                            }
                        }
                    }
                }
                if (!looksLikeApk(apk)) throw new IOException("not an apk");
                main.post(() -> { dialog.dismiss(); if (alive(a)) install(a, apk); });
            } catch (IOException e) {
                boolean cancelled = cancel.get();
                main.post(() -> {
                    dialog.dismiss();
                    if (alive(a) && !cancelled) {
                        GlassToast.show(a, "Download failed. Check your internet and try again.");
                    }
                });
            }
        }).start();
    }

    private static boolean looksLikeApk(File f) {
        if (f.length() < 100_000) return false;
        try (FileInputStream in = new FileInputStream(f)) {
            return in.read() == 'P' && in.read() == 'K';  // an APK is a zip file
        } catch (IOException e) {
            return false;
        }
    }

    /** Opens the release page in the browser, where the APK can be downloaded by hand. */
    private static void openReleasePage(Activity a) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse(releasePageUrl())));
        } catch (Exception e) {
            GlassToast.show(a, "Could not open the link.");
        }
    }

    private static void install(Activity a, File apk) {
        try {
            Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", apk);
            Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Exception e) {
            GlassToast.show(a, "Could not open the installer.");
        }
    }
}
