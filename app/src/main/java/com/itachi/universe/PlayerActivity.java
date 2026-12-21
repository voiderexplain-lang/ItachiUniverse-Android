package com.itachi.universe;

import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.OrientationEventListener;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.ProgressBar;
import android.widget.TextView;

import android.content.res.Configuration;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.ui.PlayerView;

import com.arknox.youtube.YouTubePlayerListener;
import com.arknox.youtube.YouTubePlayerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Asks the server where the video is (and whether this student may watch it), then plays it:
 * YouTube links with the YouTubePlayerView library (Plyr), everything else with ExoPlayer (Media3).
 */
@UnstableApi
public class PlayerActivity extends BaseActivity {
    private LinearLayout rootCol;
    private FrameLayout videoHolder;
    private LinearLayout info;
    private ExoPlayer player;
    private YouTubePlayerView yt;
    private YtControls ytControls;
    private boolean fullscreen = false;
    private boolean hasPdf;
    private PdfPanel pdfPanel;
    private final ActivityResultLauncher<String> pdfSaver =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"),
                    uri -> { if (pdfPanel != null) pdfPanel.saveTo(uri); });

    // the other lectures in this folder, shown under the video
    private int[] ids;
    private String[] titles;
    private boolean[] frees, pdfFlags;
    private int index;
    private TextView titleView;
    private LinearLayout tabBar, listCol, markCol;
    private FrameLayout content;
    private ScrollView listScroll, markScroll;
    private static final int T_LECT = 0, T_MARK = 1, T_PDF = 2;
    private int tab = T_LECT;
    private final List<Integer> tabIds = new ArrayList<>();
    private FrameLayout nextOverlay;
    private int countdown;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (nextOverlay == null) return;
            countdown--;
            if (countdown <= 0) { switchTo(index + 1); return; }
            updateCountdown();
            handler.postDelayed(this, 1000);
        }
    };
    private int lectureId;
    private String title, subtitle;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private TextView watermark;
    private boolean resumed = false;
    private String playerMode = "default";
    private String directPlayUrl = null;
    private String directQualitiesJson = null;
    private String directAudioUrl = null;
    private String directFallbackUrl = null;
    private String[] savedUrls = null;
    private String[] savedFallbacks = null;
    private String[] savedAudios = null;
    private String[] savedQualities = null;
    private String[] savedSubtitles = null;
    private boolean triedFallbackUrl = false;
    private int videoWidth = 0;
    private int videoHeight = 0;
    private Models.StreamBundle currentStreamBundle;
    private int currentStreamIdx = 0;
    private DefaultHttpDataSource.Factory streamHttpFactory;
    private boolean streamRefreshing = false;
    private String currentYoutubeId = null;
    private int streamErrorRetries = 0;
    private final Runnable streamRefreshTask = this::refreshStreamsBeforeExpiry;
    private float lastSavedAt = -100f;

    @Override protected boolean secure() { return true; }
    @Override protected int maxContentDp() { return 0; }

    /** Saves the position every few seconds while an ExoPlayer video plays. */
    private final Runnable saver = new Runnable() {
        @Override public void run() {
            saveExoProgress();
            handler.postDelayed(this, 5000);
        }
    };

    private void saveExoProgress() {
        if (player == null || lectureId < 0) return;
        long dur = player.getDuration();
        if (dur > 0) Progress.save(this, lectureId, player.getCurrentPosition() / 1000f, dur / 1000f);
    }

    /** A faint Device ID that drifts around the video. If a recording leaks, it shows whose key it came from. */
    private void addWatermark() {
        if (watermark != null && watermark.getParent() != null) ((ViewGroup) watermark.getParent()).removeView(watermark);
        if (!RemoteConfig.showPlayerWatermark()) {
            watermark = null;
            return;
        }
        watermark = new TextView(this);
        String customWm = RemoteConfig.watermarkText();
        watermark.setText(customWm != null && !customWm.isEmpty() ? customWm : DeviceId.get(this));
        watermark.setTextColor(0x59FFFFFF);
        watermark.setTextSize(11);
        watermark.setShadowLayer(3f, 0f, 0f, 0xAA000000);
        videoHolder.addView(watermark, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        moveWatermark();
    }

    private final Runnable mover = this::moveWatermark;

    private void moveWatermark() {
        handler.removeCallbacks(mover);
        if (watermark == null || watermark.getParent() == null) return;
        int w = videoHolder.getWidth(), h = videoHolder.getHeight();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) watermark.getLayoutParams();
        lp.leftMargin = w > 200 ? (int) (Math.random() * (w - UI.dp(this, 130))) : UI.dp(this, 16);
        lp.topMargin = h > 100 ? (int) (Math.random() * (h - UI.dp(this, 40))) : UI.dp(this, 16);
        watermark.setLayoutParams(lp);
        handler.postDelayed(mover, 15000);
    }


    // ---------- Material 3 solid red palette helpers ----------
    private int m3Primary() { return UI.dark(this) ? 0xFFE53950 : 0xFFC8102E; }
    private int m3PrimaryContainer() { return UI.dark(this) ? 0xFF4A0D16 : 0xFFFFDAD9; }
    private int m3OnPrimaryContainer() { return UI.dark(this) ? 0xFFFFD9DC : 0xFF410006; }
    private int m3Card() { return UI.dark(this) ? 0xFF1D1B1C : 0xFFFFFFFF; }
    private int m3Border() { return UI.dark(this) ? 0x8C3A3436 : 0xFFCDBDBF; }
    private int m3ChipBg() { return UI.dark(this) ? 0xFF262324 : 0xFFE6D9DA; }

    private android.graphics.Typeface displayFont() {
        try {
            android.graphics.Typeface tf = androidx.core.content.res.ResourcesCompat.getFont(this, R.font.inter_display_bold);
            if (tf != null) return tf;
        } catch (Exception ignored) {}
        return UI.font(this, 2);
    }

    private LinearLayout m3CardBox(float radiusDp, int padDp, boolean highlighted, View.OnClickListener click) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(UI.dp(this, padDp), UI.dp(this, padDp), UI.dp(this, padDp), UI.dp(this, padDp));
        l.setBackground(UI.box(highlighted ? m3PrimaryContainer() : m3Card(), UI.dp(this, radiusDp),
                highlighted ? m3Primary() : m3Border(), Math.max(1, UI.dp(this, 1))));
        if (!UI.dark(this)) l.setElevation(UI.dp(this, 2));
        if (click != null) {
            l.setForeground(UI.rippleOver(this, UI.dp(this, radiusDp)));
            l.setClickable(true);
            l.setOnClickListener(click);
            Motion.press(l);
        }
        return l;
    }

    private TextView m3RedPill(int iconRes, String label, View.OnClickListener click) {
        TextView t = UI.tv(this, label, 14, true, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setPadding(UI.dp(this, 16), UI.dp(this, 12), UI.dp(this, 16), UI.dp(this, 12));
        t.setBackground(UI.box(m3Primary(), UI.dp(this, 24), 0, 0));
        t.setForeground(UI.rippleOver(this, UI.dp(this, 24)));
        if (iconRes != 0) UI.withIcon(t, iconRes, 17);
        t.setOnClickListener(click);
        Motion.press(t);
        return t;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        lectureId = getIntent().getIntExtra("id", -1);
        title = getIntent().getStringExtra("title");
        subtitle = getIntent().getStringExtra("subtitle");
        if (title == null) title = "";
        if (subtitle == null) subtitle = "";
        hasPdf = getIntent().getBooleanExtra("pdf", false);
        String pm = getIntent().getStringExtra("player_mode");
        if (pm != null && !pm.isEmpty()) playerMode = pm;
        directPlayUrl = getIntent().getStringExtra("direct_url");
        directQualitiesJson = getIntent().getStringExtra("stream_qualities_json");
        directAudioUrl = getIntent().getStringExtra("stream_audio_url");
        directFallbackUrl = getIntent().getStringExtra("stream_fallback_url");

        savedUrls = getIntent().getStringArrayExtra("saved_playlist_urls");
        savedFallbacks = getIntent().getStringArrayExtra("saved_playlist_fallbacks");
        savedAudios = getIntent().getStringArrayExtra("saved_playlist_audios");
        savedQualities = getIntent().getStringArrayExtra("saved_playlist_qualities");
        savedSubtitles = getIntent().getStringArrayExtra("saved_playlist_subtitles");
        ids = getIntent().getIntArrayExtra("ids");
        titles = getIntent().getStringArrayExtra("titles");
        frees = getIntent().getBooleanArrayExtra("frees");
        pdfFlags = getIntent().getBooleanArrayExtra("pdfs");
        if (savedUrls != null && savedUrls.length > 1 && titles != null && titles.length == savedUrls.length) {
            int n = savedUrls.length;
            ids = new int[n];
            frees = new boolean[n];
            pdfFlags = new boolean[n];
            for (int k = 0; k < n; k++) {
                ids[k] = -1000 - k;
                frees[k] = true;
                pdfFlags[k] = false;
            }
            index = Math.max(0, Math.min(getIntent().getIntExtra("saved_playlist_index", 0), n - 1));
            lectureId = -1;
        } else if (ids == null || titles == null || frees == null || pdfFlags == null
                || ids.length != titles.length || ids.length != frees.length || ids.length != pdfFlags.length) {
            ids = new int[]{lectureId};
            titles = new String[]{title};
            frees = new boolean[]{true};
            pdfFlags = new boolean[]{hasPdf};
            index = 0;
        } else {
            index = 0;
            for (int k = 0; k < ids.length; k++) if (ids[k] == lectureId) index = k;
        }
        tab = ids.length > 1 ? T_LECT : T_MARK;

        rootCol = new LinearLayout(this);
        rootCol.setOrientation(LinearLayout.VERTICAL);
        rootCol.setBackgroundColor(UI.bg(this));

        videoHolder = new FrameLayout(this);
        videoHolder.setBackgroundColor(Color.BLACK);
        rootCol.addView(videoHolder);

        // Website-style inline Quality pill bar right below Player 2 video (hidden in landscape/fullscreen)
        boolean darkUi = UI.dark(this);
        webQualityBar = new android.widget.HorizontalScrollView(this);
        webQualityBar.setHorizontalScrollBarEnabled(false);
        webQualityBar.setBackgroundColor(darkUi ? 0xFF1F1A1F : 0xFFEFE9EF);
        webQualityBar.setVisibility(View.GONE);
        webQualityRow = new LinearLayout(this);
        webQualityRow.setOrientation(LinearLayout.HORIZONTAL);
        webQualityRow.setGravity(Gravity.CENTER_VERTICAL);
        webQualityRow.setPadding(UI.dp(this, 16), UI.dp(this, 9), UI.dp(this, 16), UI.dp(this, 9));
        webQualityBar.addView(webQualityRow, new FrameLayout.LayoutParams(-2, -2));
        rootCol.addView(webQualityBar, UI.matchWrap());

        info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(UI.dp(this, 18), UI.dp(this, 14), UI.dp(this, 18), 0);
        if (!subtitle.isEmpty()) {
            TextView sub = UI.tv(this, subtitle, 11, true, m3OnPrimaryContainer());
            sub.setBackground(UI.box(m3PrimaryContainer(), UI.dp(this, 50), 0, 0));
            sub.setPadding(UI.dp(this, 10), UI.dp(this, 4), UI.dp(this, 10), UI.dp(this, 4));
            info.addView(sub, new LinearLayout.LayoutParams(-2, -2));
            info.addView(UI.space(this, 6));
        }
        titleView = UI.tv(this, title, 20, true, UI.text(this));
        titleView.setTypeface(displayFont());
        info.addView(titleView);
        encryptedPill = UI.tv(this, "HD Video Player", 11, true, 0xFF18B89A);
        encryptedPill.setBackground(UI.box(0x2818B89A, UI.dp(this, 50), 0x5518B89A, Math.max(1, UI.dp(this, 1))));
        encryptedPill.setPadding(UI.dp(this, 10), UI.dp(this, 4), UI.dp(this, 10), UI.dp(this, 4));
        encryptedPill.setVisibility(View.GONE);
        LinearLayout.LayoutParams epLp = new LinearLayout.LayoutParams(-2, -2);
        epLp.topMargin = UI.dp(this, 6);
        info.addView(encryptedPill, epLp);
        rootCol.addView(info, UI.matchWrap());

        // Under the video nothing is shown until the student opens this handle, so the lecture
        // list does not pull attention away from the video.
        drawerHandle = new LinearLayout(this);
        drawerHandle.setOrientation(LinearLayout.HORIZONTAL);
        drawerHandle.setGravity(Gravity.CENTER_VERTICAL);
        drawerHandle.setPadding(UI.dp(this, 12), UI.dp(this, 10), UI.dp(this, 14), UI.dp(this, 10));
        drawerHandle.setBackground(UI.box(m3Card(), UI.dp(this, 22), m3Border(), Math.max(1, UI.dp(this, 1))));
        drawerHandle.setForeground(UI.rippleOver(this, UI.dp(this, 22)));
        if (!UI.dark(this)) drawerHandle.setElevation(UI.dp(this, 2));
        FrameLayout iconTile = new FrameLayout(this);
        iconTile.setBackground(UI.box(m3Primary(), UI.dp(this, 18), 0, 0));
        iconTile.addView(UI.iconView(this, R.drawable.ic_playlist, 18, Color.WHITE),
                new FrameLayout.LayoutParams(UI.dp(this, 18), UI.dp(this, 18), Gravity.CENTER));
        drawerHandle.addView(iconTile, UI.lp(UI.dp(this, 36), UI.dp(this, 36)));
        drawerLabel = UI.tv(this, "", 14, true, UI.text(this));
        drawerLabel.setPadding(UI.dp(this, 12), 0, 0, 0);
        drawerHandle.addView(drawerLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        drawerChevron = UI.iconView(this, R.drawable.ic_down, 20, UI.dim(this));
        drawerHandle.addView(drawerChevron, UI.lp(UI.dp(this, 20), UI.dp(this, 20)));
        drawerHandle.setOnClickListener(v -> setDrawer(!drawerOpen));
        Motion.press(drawerHandle);
        LinearLayout.LayoutParams hp = UI.matchWrap();
        hp.setMargins(UI.dp(this, 16), UI.dp(this, 14), UI.dp(this, 16), 0);
        rootCol.addView(drawerHandle, hp);

        drawerBody = new LinearLayout(this);
        drawerBody.setOrientation(LinearLayout.VERTICAL);
        drawerBody.setVisibility(View.GONE);
        rootCol.addView(drawerBody, new LinearLayout.LayoutParams(-1, 0, 1f));

        tabBar = new LinearLayout(this);
        tabBar.setPadding(UI.dp(this, 16), UI.dp(this, 12), UI.dp(this, 16), UI.dp(this, 8));
        drawerBody.addView(tabBar, UI.matchWrap());

        content = new SwipeFrame(this, this::swipeTab);
        listScroll = new ScrollView(this);
        listScroll.setVerticalScrollBarEnabled(false);
        listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);
        listCol.setPadding(UI.dp(this, 16), UI.dp(this, 4), UI.dp(this, 16), UI.dp(this, 24));
        listScroll.addView(listCol);
        markScroll = new ScrollView(this);
        markScroll.setVerticalScrollBarEnabled(false);
        markCol = new LinearLayout(this);
        markCol.setOrientation(LinearLayout.VERTICAL);
        markCol.setPadding(UI.dp(this, 16), UI.dp(this, 4), UI.dp(this, 16), UI.dp(this, 24));
        markScroll.addView(markCol);
        content.addView(listScroll, new FrameLayout.LayoutParams(-1, -1));
        content.addView(markScroll, new FrameLayout.LayoutParams(-1, -1));
        drawerBody.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));

        resolveCurrentSeriesMeta();
        renderPlaylist();
        renderBookmarks();
        buildTabs();
        if (ids.length > 0 && ("anime".equalsIgnoreCase(currentCategory) || "movies".equalsIgnoreCase(currentCategory) || "drama".equalsIgnoreCase(currentCategory) || (currentBatchRef != null && currentBatchRef.subjects.size() > 1))) {
            setDrawer(true);
        }

        setScreen(rootCol);
        watchRotation();
        applyLayout();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (panel != null) closePlaylistPanel();
                else if (yt != null && yt.isInFullscreen()) yt.exitFullscreen();
                else if (fullscreen || landscape()) setFullscreen(false);
                else finish();
            }
        });

        if (savedUrls != null && savedUrls.length > 1) {
            setDrawer(true);
        }
        load();
    }

    // ---------- the area under the video: lectures, bookmarks, PDF ----------
    private void buildTabs() {
        tabIds.clear();
        if (ids.length > 1) tabIds.add(T_LECT);
        tabIds.add(T_MARK);
        if (hasPdf) tabIds.add(T_PDF);
        if (!tabIds.contains(tab)) tab = tabIds.get(0);
        tabBar.removeAllViews();
        int n = tabIds.size();
        int[] ic = new int[n];
        String[] names = new String[n];
        for (int k = 0; k < n; k++) {
            int id = tabIds.get(k);
            ic[k] = id == T_LECT ? R.drawable.ic_library : id == T_MARK ? R.drawable.ic_bookmark : R.drawable.ic_pdf;
            names[k] = id == T_LECT ? ((savedUrls != null ? "Saved " : "Lectures ") + ids.length)
                    : id == T_MARK ? "Bookmarks" + (Bookmarks.count(this, lectureId) > 0 ? " " + Bookmarks.count(this, lectureId) : "")
                    : "PDF";
        }
        pt = new PillTabs(this, ic, names, k -> { tab = tabIds.get(k); showTab(); });
        pt.select(tabIds.indexOf(tab), false);
        tabBar.addView(pt, new LinearLayout.LayoutParams(-1, -2));
        showTab();
    }

    private PillTabs pt;

    private void swipeTab(int dir) {
        if (pt == null || tab == T_PDF) return;   // the PDF page uses sideways drags itself
        int to = tabIds.indexOf(tab) + dir;
        if (to < 0 || to >= tabIds.size()) return;
        tab = tabIds.get(to);
        pt.select(to, true);
        showTab();
    }

    private void showTab() {
        if (content instanceof SwipeFrame) ((SwipeFrame) content).enabled = tab != T_PDF;
        View shown = tab == T_LECT ? listScroll : tab == T_MARK ? markScroll : pdfPanel;
        listScroll.setVisibility(tab == T_LECT ? View.VISIBLE : View.GONE);
        markScroll.setVisibility(tab == T_MARK ? View.VISIBLE : View.GONE);
        if (tab == T_PDF && hasPdf && pdfPanel == null && drawerOpen) {
            pdfPanel = new PdfPanel(this, lectureId, title, true);
            pdfPanel.setSubtitle(subtitle);
            pdfPanel.setOnDownload(() -> pdfSaver.launch(pdfPanel.fileName()));
            content.addView(pdfPanel, new FrameLayout.LayoutParams(-1, -1));
        }
        if (pdfPanel != null) pdfPanel.setVisibility(tab == T_PDF ? View.VISIBLE : View.GONE);
        if (tab == T_PDF) shown = pdfPanel;
        if (shown != null) {
            shown.setAlpha(0f);
            shown.setTranslationY(UI.dp(this, 10));
            shown.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(Motion.SMOOTH).withLayer().start();
        }
    }

    private void disposePdf() {
        if (pdfPanel == null) return;
        pdfPanel.release();
        content.removeView(pdfPanel);
        pdfPanel = null;
    }

    // ---------- the lectures drawer under the video ----------
    private LinearLayout webQualityRow;
    private android.widget.HorizontalScrollView webQualityBar;
    private TextView encryptedPill;
    private boolean epDownloadMode = false;
    private int epRangeStart = 0;
    private final java.util.Set<Integer> epSelectedIds = new java.util.LinkedHashSet<>();
    private String epSelectedQuality = "720P";
    private Models.Batch currentBatchRef = null;
    private String currentCategory = "courses";
    private boolean isPlayer2Ui = false;
    private LinearLayout drawerHandle, drawerBody;
    private TextView drawerLabel;
    private ImageView drawerChevron;
    private boolean drawerOpen = false;

    private void updateDrawerLabel() {
        if (drawerLabel == null) return;
        StringBuilder sb = new StringBuilder();
        if (ids.length > 1) sb.append(savedUrls != null ? "Saved " : "Lectures ").append(ids.length).append("  \u00B7  ");
        sb.append("Bookmarks");
        if (hasPdf) sb.append("  \u00B7  PDF");
        drawerLabel.setText(sb.toString());
    }

    private void setDrawer(boolean open) {
        drawerOpen = open;
        drawerChevron.animate().rotation(open ? 180f : 0f).setDuration(260).setInterpolator(Motion.SPRING).withLayer().start();
        if (open) {
            drawerBody.setVisibility(View.VISIBLE);
            drawerBody.setAlpha(0f);
            drawerBody.setTranslationY(UI.dp(this, 18));
            drawerBody.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(Motion.SMOOTH).withLayer().start();
            if (tab == T_PDF) showTab();   // the PDF page loads only once it is actually opened
        } else {
            drawerBody.animate().alpha(0f).translationY(UI.dp(this, 14)).setDuration(180).withLayer()
                    .withEndAction(() -> { if (!drawerOpen) drawerBody.setVisibility(View.GONE); }).start();
        }
    }

    // ---------- landscape playlist panel ----------
    private FrameLayout panel;

    /** Slides a list of every lecture in this folder in from the right, over the video. */
    private void showPlaylistPanel() {
        if (panel != null || (!fullscreen && !landscape())) return;
        final FrameLayout overlay = new FrameLayout(this);
        panel = overlay;
        View scrim = new View(this);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> closePlaylistPanel());
        overlay.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UI.box(0xF5141214, UI.dp(this, 24), 0x55FFFFFF, Math.max(1, UI.dp(this, 1))));
        card.setPadding(UI.dp(this, 14), UI.dp(this, 14), UI.dp(this, 14), UI.dp(this, 10));
        card.setClickable(true);
        TextView head = UI.tv(this, "Playlist", 17, true, 0xFFECE7E8);
        head.setTypeface(displayFont());
        card.addView(head);
        if (!subtitle.isEmpty()) card.addView(UI.tv(this, subtitle, 11, true, 0xFFE53950));
        card.addView(UI.space(this, 8));

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        View current = null;
        for (int k = 0; k < ids.length; k++) {
            final int at = k;
            boolean now = k == index;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UI.dp(this, 10), UI.dp(this, 9), UI.dp(this, 10), UI.dp(this, 9));
            row.setBackground(UI.box(now ? 0xFF4A0D16 : 0xFF232022, UI.dp(this, 14), now ? 0xFFE53950 : 0x22FFFFFF, Math.max(1, UI.dp(this, 1))));
            if (now) row.addView(UI.iconView(this, R.drawable.ic_play, 16, UI.TEAL), UI.lp(UI.dp(this, 26), UI.dp(this, 16)));
            else {
                TextView num = UI.tv(this, String.valueOf(k + 1), 13, true, 0xFFB8AEB0);
                num.setGravity(Gravity.CENTER);
                row.addView(num, UI.lp(UI.dp(this, 26), -2));
            }
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t = UI.tv(this, titles[k], 14, true, now ? 0xFFFFD9DC : 0xFFF4EFF0);
            t.setMaxLines(2);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(t);
            if (!subtitle.isEmpty()) {
                TextView sub = UI.tv(this, subtitle, 10.5f, false, now ? 0xFFE5B5BC : 0xFFA89EA0);
                sub.setSingleLine(true);
                sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(sub);
            }
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
            if (lockedAt(k)) row.addView(UI.iconView(this, R.drawable.ic_lock, 14, 0xFFB8AEB0));
            else if (Progress.watched(this, ids[k])) row.addView(UI.iconView(this, R.drawable.ic_check, 14, UI.TEAL));
            row.setOnClickListener(v -> { closePlaylistPanel(); if (at != index) switchTo(at); });
            Motion.press(row);
            LinearLayout.LayoutParams lp = UI.matchWrap();
            lp.bottomMargin = UI.dp(this, 6);
            list.addView(row, lp);
            if (now) current = row;
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(list);
        card.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        int w = Math.min(UI.dp(this, 340), (int) (getResources().getDisplayMetrics().widthPixels * 0.5f));
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(w, -1, Gravity.END);
        cp.setMargins(0, UI.dp(this, 8), UI.dp(this, 8), UI.dp(this, 8));
        overlay.addView(card, cp);
        videoHolder.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(200).withLayer().start();
        card.setTranslationX(w);
        card.animate().translationX(0f).setDuration(260).setInterpolator(Motion.SMOOTH).withLayer().start();
        final View cur = current;
        if (cur != null) sv.post(() -> sv.scrollTo(0, Math.max(0, cur.getTop() - UI.dp(this, 40))));
    }

    private void closePlaylistPanel() {
        final FrameLayout p = panel;
        if (p == null) return;
        panel = null;
        p.animate().alpha(0f).setDuration(200).withEndAction(() -> videoHolder.removeView(p)).start();
    }

    private boolean autoNext() { return getSharedPreferences("player", MODE_PRIVATE).getBoolean("autonext", true); }

    private boolean lockedAt(int k) { return Access.isDemo() && !frees[k]; }

    private void resolveCurrentSeriesMeta() {
        currentBatchRef = null;
        currentCategory = "courses";
        if (lectureId < 0) return;
        for (Models.Batch b : Catalog.batches) {
            for (Models.Lecture l : b.direct.lectures) {
                if (l.id == lectureId) { currentBatchRef = b; currentCategory = b.category; return; }
            }
            for (Models.Subject s : b.subjects) {
                for (Models.Lecture l : s.direct.lectures) {
                    if (l.id == lectureId) { currentBatchRef = b; currentCategory = b.category; return; }
                }
                for (Models.UnitItem u : s.units) {
                    for (Models.Lecture l : u.lectures) {
                        if (l.id == lectureId) { currentBatchRef = b; currentCategory = b.category; return; }
                    }
                }
            }
        }
    }

    private void switchSeasonLectures(String seasonTitle, java.util.List<Models.Lecture> list) {
        java.util.List<Models.Lecture> vids = new java.util.ArrayList<>();
        for (Models.Lecture x : list) if (x.hasVideo) vids.add(x);
        if (vids.isEmpty()) { toast("No videos in " + seasonTitle); return; }
        int n = vids.size();
        ids = new int[n];
        titles = new String[n];
        frees = new boolean[n];
        pdfFlags = new boolean[n];
        for (int k = 0; k < n; k++) {
            ids[k] = vids.get(k).id;
            titles[k] = vids.get(k).title;
            frees[k] = vids.get(k).free;
            pdfFlags[k] = vids.get(k).hasPdf;
        }
        subtitle = seasonTitle;
        epRangeStart = 0;
        epSelectedIds.clear();
        switchTo(0);
    }

    private void renderPlaylist() {
        listCol.removeAllViews();
        if (ids.length == 0) return;

        // 1. Season / Folder Switcher Row
        if (currentBatchRef != null && currentBatchRef.subjects.size() > 1) {
            android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout sRow = new LinearLayout(this);
            sRow.setOrientation(LinearLayout.HORIZONTAL);
            sRow.setPadding(0, UI.dp(this, 2), 0, UI.dp(this, 10));
            for (Models.Subject s : currentBatchRef.subjects) {
                java.util.List<Models.Lecture> sList = new java.util.ArrayList<>();
                sList.addAll(s.direct.lectures);
                for (Models.UnitItem u : s.units) sList.addAll(u.lectures);
                boolean activeSeason = false;
                for (Models.Lecture l : sList) if (l.id == lectureId) { activeSeason = true; break; }
                TextView chip = UI.tv(this, s.name, 12, true, activeSeason ? Color.WHITE : UI.text(this));
                chip.setBackground(UI.box(activeSeason ? m3Primary() : m3Card(), UI.dp(this, 50), m3Border(), Math.max(1, UI.dp(this, 1))));
                chip.setPadding(UI.dp(this, 14), UI.dp(this, 7), UI.dp(this, 14), UI.dp(this, 7));
                chip.setOnClickListener(v -> switchSeasonLectures(s.name, sList));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = UI.dp(this, 8);
                sRow.addView(chip, lp);
            }
            hsv.addView(sRow);
            listCol.addView(hsv, UI.matchWrap());
        }

        // 2. Top Header: "All episodes" + Multi-Select Download Button
        LinearLayout topHdr = new LinearLayout(this);
        topHdr.setOrientation(LinearLayout.HORIZONTAL);
        topHdr.setGravity(Gravity.CENTER_VERTICAL);
        topHdr.setPadding(0, UI.dp(this, 2), 0, UI.dp(this, 10));
        TextView hdrTitle = UI.tv(this, epDownloadMode ? "Download Episodes" : ("All episodes (" + ids.length + ")"), 16, true, UI.text(this));
        hdrTitle.setTypeface(displayFont());
        topHdr.addView(hdrTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView dlToggle = UI.tv(this, epDownloadMode ? "✕ Close" : "⬇ Download", 12, true, epDownloadMode ? UI.text(this) : Color.WHITE);
        dlToggle.setBackground(UI.box(epDownloadMode ? m3Card() : m3Primary(), UI.dp(this, 50), m3Border(), Math.max(1, UI.dp(this, 1))));
        dlToggle.setPadding(UI.dp(this, 12), UI.dp(this, 6), UI.dp(this, 12), UI.dp(this, 6));
        dlToggle.setOnClickListener(v -> {
            epDownloadMode = !epDownloadMode;
            epSelectedIds.clear();
            renderPlaylist();
        });
        topHdr.addView(dlToggle, new LinearLayout.LayoutParams(-2, -2));
        listCol.addView(topHdr, UI.matchWrap());

        // 3. Episode Range Tabs (1-50, 51-100, ...) when > 50 episodes
        int pageSize = 50;
        if (ids.length > pageSize) {
            android.widget.HorizontalScrollView rhsv = new android.widget.HorizontalScrollView(this);
            rhsv.setHorizontalScrollBarEnabled(false);
            LinearLayout rRow = new LinearLayout(this);
            rRow.setOrientation(LinearLayout.HORIZONTAL);
            rRow.setPadding(0, 0, 0, UI.dp(this, 10));
            for (int start = 0; start < ids.length; start += pageSize) {
                final int stIdx = start;
                int end = Math.min(ids.length, start + pageSize);
                boolean sel = epRangeStart == start;
                TextView rTab = UI.tv(this, (start + 1) + "-" + end, 12, true, sel ? 0xFF18B89A : UI.dim(this));
                rTab.setBackground(UI.box(sel ? 0x2218B89A : m3Card(), UI.dp(this, 14), sel ? 0x5518B89A : m3Border(), Math.max(1, UI.dp(this, 1))));
                rTab.setPadding(UI.dp(this, 12), UI.dp(this, 6), UI.dp(this, 12), UI.dp(this, 6));
                rTab.setOnClickListener(v -> { epRangeStart = stIdx; renderPlaylist(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = UI.dp(this, 8);
                rRow.addView(rTab, lp);
            }
            rhsv.addView(rRow);
            listCol.addView(rhsv, UI.matchWrap());
        } else {
            epRangeStart = 0;
        }
        int rangeEnd = Math.min(ids.length, epRangeStart + pageSize);

        // 4A. MULTI-SELECT DOWNLOAD MODE
        if (epDownloadMode) {
            LinearLayout qRow = new LinearLayout(this);
            qRow.setOrientation(LinearLayout.HORIZONTAL);
            qRow.setPadding(0, 0, 0, UI.dp(this, 10));
            String[] qs = {"360P", "480P", "720P", "1080P", "2K"};
            for (String q : qs) {
                boolean sel = q.equals(epSelectedQuality);
                TextView qb = UI.tv(this, q, 11, true, sel ? Color.WHITE : UI.text(this));
                qb.setGravity(Gravity.CENTER);
                qb.setBackground(UI.box(sel ? m3Primary() : m3Card(), UI.dp(this, 12), m3Border(), Math.max(1, UI.dp(this, 1))));
                qb.setPadding(UI.dp(this, 10), UI.dp(this, 7), UI.dp(this, 10), UI.dp(this, 7));
                qb.setOnClickListener(v -> { epSelectedQuality = q; renderPlaylist(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                lp.rightMargin = UI.dp(this, 6);
                qRow.addView(qb, lp);
            }
            listCol.addView(qRow, UI.matchWrap());

            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(0, 0, 0, UI.dp(this, 10));
            boolean allSel = true;
            for (int k = epRangeStart; k < rangeEnd; k++) if (!epSelectedIds.contains(ids[k])) { allSel = false; break; }
            final boolean nextAll = !allSel;
            TextView selAllBtn = UI.tv(this, allSel ? "☑ Deselect All" : "☐ Select All", 13, true, UI.text(this));
            selAllBtn.setPadding(UI.dp(this, 10), UI.dp(this, 8), UI.dp(this, 10), UI.dp(this, 8));
            selAllBtn.setOnClickListener(v -> {
                for (int k = epRangeStart; k < rangeEnd; k++) {
                    if (nextAll) epSelectedIds.add(ids[k]); else epSelectedIds.remove(ids[k]);
                }
                renderPlaylist();
            });
            bar.addView(selAllBtn, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView goDl = UI.tv(this, "Download (" + epSelectedIds.size() + ")", 13, true, Color.WHITE);
            goDl.setGravity(Gravity.CENTER);
            goDl.setBackground(UI.box(epSelectedIds.isEmpty() ? 0x66888888 : 0xFF18B89A, UI.dp(this, 18), 0, 0));
            goDl.setPadding(UI.dp(this, 18), UI.dp(this, 10), UI.dp(this, 18), UI.dp(this, 10));
            goDl.setOnClickListener(v -> triggerMultiEpisodeDownload());
            bar.addView(goDl, new LinearLayout.LayoutParams(-2, -2));
            listCol.addView(bar, UI.matchWrap());

            for (int k = epRangeStart; k < rangeEnd; k++) {
                final int eid = ids[k];
                final String etitle = titles[k];
                final boolean sel = epSelectedIds.contains(eid);
                boolean saved = Downloads.has(this, eid);
                int prog = Downloads.progress(eid);
                LinearLayout row = m3CardBox(16, 10, sel, v -> {
                    if (sel) epSelectedIds.remove(eid); else epSelectedIds.add(eid);
                    renderPlaylist();
                });
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView chk = UI.tv(this, sel ? "✓" : "", 13, true, Color.WHITE);
                chk.setGravity(Gravity.CENTER);
                chk.setBackground(UI.box(sel ? 0xFF18B89A : Color.TRANSPARENT, UI.dp(this, 50), sel ? 0xFF18B89A : UI.dim(this), UI.dp(this, 2)));
                row.addView(chk, UI.lp(UI.dp(this, 24), UI.dp(this, 24)));
                LinearLayout infoCol = new LinearLayout(this);
                infoCol.setOrientation(LinearLayout.VERTICAL);
                infoCol.setPadding(UI.dp(this, 12), 0, 0, 0);
                infoCol.addView(UI.tv(this, String.format(java.util.Locale.US, "E%02d • %s", k + 1, etitle), 14, true, UI.text(this)));
                String stTxt = saved ? "Downloaded ✓" : (prog >= 0 ? ("Downloading " + prog + "%") : epSelectedQuality);
                infoCol.addView(UI.tv(this, stTxt, 11, false, saved || prog >= 0 ? 0xFF18B89A : UI.dim(this)));
                row.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1f));
                LinearLayout.LayoutParams rlp = UI.matchWrap();
                rlp.bottomMargin = UI.dp(this, 8);
                listCol.addView(row, rlp);
            }
            return;
        }

        // 4B. ALL EPISODES 6-COLUMN NUMBER GRID
        boolean useGrid = "anime".equalsIgnoreCase(currentCategory)
                || "movies".equalsIgnoreCase(currentCategory)
                || "drama".equalsIgnoreCase(currentCategory)
                || ids.length > 8;
        if (useGrid) {
            int cols = 6;
            LinearLayout row = null;
            for (int k = epRangeStart; k < rangeEnd; k++) {
                if ((k - epRangeStart) % cols == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rlp = UI.matchWrap();
                    rlp.bottomMargin = UI.dp(this, 8);
                    listCol.addView(row, rlp);
                }
                final int at = k;
                boolean now = k == index;
                TextView tile = UI.tv(this, String.format(java.util.Locale.US, "%02d", k + 1), 14, true, now ? Color.WHITE : UI.text(this));
                tile.setGravity(Gravity.CENTER);
                tile.setBackground(UI.box(now ? m3Primary() : m3Card(), UI.dp(this, 12), now ? m3Primary() : m3Border(), Math.max(1, UI.dp(this, 1))));
                tile.setOnClickListener(v -> { if (at != index) switchTo(at); });
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, UI.dp(this, 46), 1f);
                tlp.rightMargin = ((k - epRangeStart) % cols == cols - 1) ? 0 : UI.dp(this, 8);
                row.addView(tile, tlp);
            }
            int rem = (rangeEnd - epRangeStart) % cols;
            if (rem != 0 && row != null) {
                for (int p = rem; p < cols; p++) {
                    View sp = new View(this);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, UI.dp(this, 46), 1f);
                    slp.rightMargin = (p == cols - 1) ? 0 : UI.dp(this, 8);
                    row.addView(sp, slp);
                }
            }
            return;
        }

        TextView auto = UI.tv(this, "", 13, true, UI.TEAL);
        auto.setPadding(UI.dp(this, 4), UI.dp(this, 4), UI.dp(this, 4), UI.dp(this, 10));
        Runnable paint = () -> auto.setText(autoNext() ? "Auto-play next: ON  (tap to turn off)" : "Auto-play next: OFF  (tap to turn on)");
        paint.run();
        auto.setOnClickListener(v -> {
            getSharedPreferences("player", MODE_PRIVATE).edit().putBoolean("autonext", !autoNext()).apply();
            paint.run();
        });
        listCol.addView(auto);
        for (int k = epRangeStart; k < rangeEnd; k++) {
            final int at = k;
            boolean now = k == index;
            LinearLayout row = m3CardBox(20, 12, now, v -> { if (at != index) switchTo(at); });
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            if (now) row.addView(UI.iconView(this, R.drawable.ic_play, 18, UI.TEAL), UI.lp(UI.dp(this, 30), UI.dp(this, 18)));
            else {
                TextView num = UI.tv(this, String.valueOf(k + 1), 14, true, UI.dim(this));
                num.setGravity(Gravity.CENTER);
                row.addView(num, UI.lp(UI.dp(this, 30), -2));
            }
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(UI.dp(this, 10), 0, 0, 0);
            col.addView(UI.tv(this, titles[k], 14, now, now ? UI.TEAL : UI.text(this)));
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams rlp = UI.matchWrap();
            rlp.bottomMargin = UI.dp(this, 8);
            listCol.addView(row, rlp);
        }
    }

    private void triggerMultiEpisodeDownload() {
        if (epSelectedIds.isEmpty()) { toast("Select at least 1 episode."); return; }
        boolean allowApp = RemoteConfig.categoryDownloadInApp(currentCategory);
        boolean allowTg = RemoteConfig.categoryDownloadByTelegram(currentCategory);
        java.util.List<Integer> chosen = new java.util.ArrayList<>(epSelectedIds);
        if (allowTg && !allowApp) {
            openTgMultiDl(chosen);
            return;
        }
        if (allowTg && allowApp) {
            new GlassDialog.Builder(this)
                .setTitle("Download " + chosen.size() + " Episode(s)")
                .setMessage("Choose how you want to download:")
                .setPositiveButton("In App", (d, w) -> startInAppMultiDl(chosen))
                .setNegativeButton("Via Telegram", (d, w) -> openTgMultiDl(chosen))
                .setNeutralButton("Cancel", null)
                .show();
            return;
        }
        if (!allowApp) { toast("Downloads are disabled for this category."); return; }
        startInAppMultiDl(chosen);
    }

    private void openTgMultiDl(java.util.List<Integer> chosen) {
        String bot = RemoteConfig.otpBotUsername();
        if (bot.isEmpty()) { toast("Telegram download bot not configured."); return; }
        StringBuilder sb = new StringBuilder();
        int lim = Math.min(10, chosen.size());
        for (int i = 0; i < lim; i++) {
            if (i > 0) sb.append("_");
            sb.append(chosen.get(i));
        }
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/" + bot + "?start=dl_" + sb)));
            epDownloadMode = false;
            epSelectedIds.clear();
            renderPlaylist();
        } catch (Exception e) {
            toast("Could not open Telegram.");
        }
    }

    private void startInAppMultiDl(java.util.List<Integer> chosen) {
        if (Access.isDemo()) { toast("Premium required for downloads."); return; }
        int started = 0;
        for (int eid : chosen) {
            String t = "Episode";
            boolean hp = false;
            for (int k = 0; k < ids.length; k++) if (ids[k] == eid) { t = titles[k]; hp = pdfFlags[k]; break; }
            if (!Downloads.has(this, eid)) {
                Downloads.start(this, eid, t, subtitle, hp, msg -> { if (alive()) toast(msg); });
                started++;
            }
        }
        toast(started > 0 ? ("Downloading " + started + " episode(s)... Check Downloads for live status.") : "Already downloaded.");
        epDownloadMode = false;
        epSelectedIds.clear();
        renderPlaylist();
    }

    private void renderBookmarks() {
        markCol.removeAllViews();
        markCol.addView(m3RedPill(R.drawable.ic_bookmark, "Bookmark this moment", v -> addBookmark()), UI.matchWrap());
        markCol.addView(UI.space(this, 12));
        List<Bookmarks.Mark> marks = Bookmarks.list(this, lectureId);
        if (marks.isEmpty()) {
            TextView t = UI.tv(this, "No bookmarks yet.\nTap the button while the video plays to mark a moment.", 13, false, UI.dim(this));
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, UI.dp(this, 24), 0, 0);
            markCol.addView(t, UI.matchWrap());
            return;
        }
        for (int k = 0; k < marks.size(); k++) {
            final int at = k;
            final Bookmarks.Mark m = marks.get(k);
            LinearLayout row = m3CardBox(20, 12, false, v -> {
                if (ytControls == null) { toast("The video is still loading."); return; }
                ytControls.seekToSeconds(m.t);
            });
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView time = UI.tv(this, Progress.clock(m.t), 13, true, UI.TEAL);
            time.setBackground(UI.box(0x22E63950, UI.dp(this, 999), 0, 0));
            time.setPadding(UI.dp(this, 10), UI.dp(this, 5), UI.dp(this, 10), UI.dp(this, 5));
            row.addView(time);
            TextView label = UI.tv(this, m.label.isEmpty() ? "Bookmark" : m.label, 14, false, UI.text(this));
            LinearLayout.LayoutParams lp0 = new LinearLayout.LayoutParams(0, -2, 1f);
            lp0.leftMargin = UI.dp(this, 12);
            row.addView(label, lp0);
            android.widget.ImageView del = UI.iconView(this, R.drawable.ic_trash, 18, UI.dim(this));
            del.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            del.setLayoutParams(UI.lp(UI.dp(this, 40), UI.dp(this, 36)));
            del.setOnClickListener(v -> { Bookmarks.remove(this, lectureId, at); renderBookmarks(); buildTabs(); });
            row.addView(del);
            LinearLayout.LayoutParams lp = UI.matchWrap();
            lp.bottomMargin = UI.dp(this, 8);
            markCol.addView(row, lp);
        }
    }

    private void addBookmark() {
        if (ytControls == null) { toast("Start the video first."); return; }
        final float t = ytControls.currentSeconds();
        final EditText e = UI.input(this, "Note (optional)");
        LinearLayout wrap = new LinearLayout(this);
        wrap.addView(e, UI.matchWrap());
        new GlassDialog.Builder(this)
                .setTitle("Bookmark at " + Progress.clock(t))
                .setView(wrap)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    Bookmarks.add(this, lectureId, t, e.getText().toString().trim());
                    renderBookmarks();
                    buildTabs();
                    toast("Bookmark saved.");
                }).show();
    }

    // ---------- switching lecture, auto-play next ----------
    private void switchTo(int k) {
        if (k < 0 || k >= ids.length) return;
        if (lockedAt(k)) { Access.showPremiumRequired(this); return; }
        saveExoProgress();
        cancelAutoNext();
        index = k;
        if (savedUrls != null && k < savedUrls.length) {
            lectureId = -1;
            directPlayUrl = savedUrls[k];
            directFallbackUrl = (savedFallbacks != null && k < savedFallbacks.length) ? savedFallbacks[k] : null;
            directAudioUrl = (savedAudios != null && k < savedAudios.length) ? savedAudios[k] : null;
            directQualitiesJson = (savedQualities != null && k < savedQualities.length) ? savedQualities[k] : null;
            subtitle = (savedSubtitles != null && k < savedSubtitles.length && savedSubtitles[k] != null) ? savedSubtitles[k] : subtitle;
            triedFallbackUrl = false;
        } else {
            lectureId = ids[k];
        }
        title = titles[k];
        hasPdf = pdfFlags[k];
        lastSavedAt = -100f;
        titleView.setText(title);
        disposePdf();
        if (tab == T_PDF) tab = ids.length > 1 ? T_LECT : T_MARK;
        renderPlaylist();
        renderBookmarks();
        buildTabs();
        updateDrawerLabel();
        load();
    }

    private void cancelAutoNext() {
        handler.removeCallbacks(ticker);
        if (nextOverlay != null && nextOverlay.getParent() != null) ((ViewGroup) nextOverlay.getParent()).removeView(nextOverlay);
        nextOverlay = null;
    }

    private TextView countdownText;

    private void updateCountdown() {
        if (countdownText != null) countdownText.setText("Playing in " + countdown + "...");
    }

    /** The video finished: count down 5 seconds, then play the next lecture of the folder. */
    private void onVideoEnded() {
        if (ytControls != null) {
            float d = ytControls.durationSeconds();
            if (d > 0) Progress.save(this, lectureId, d, d);
        }
        renderPlaylist();
        int next = index + 1;
        if (!autoNext() || next >= ids.length || lockedAt(next) || nextOverlay != null) return;

        nextOverlay = new FrameLayout(this);
        nextOverlay.setBackgroundColor(0xB3000000);
        nextOverlay.setClickable(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(UI.dp(this, 20), UI.dp(this, 16), UI.dp(this, 20), UI.dp(this, 16));
        col.setBackground(UI.box(0xEB161516, UI.dp(this, 24), 0x45FFFFFF, Math.max(1, UI.dp(this, 1))));
        TextView up = UI.tv(this, "UP NEXT", 11, true, 0xFFE53950);
        up.setGravity(Gravity.CENTER);
        col.addView(up);
        TextView nt = UI.tv(this, titles[next], 17, true, 0xFFECE7E8);
        nt.setTypeface(displayFont());
        nt.setGravity(Gravity.CENTER);
        nt.setMaxLines(2);
        col.addView(nt);
        countdown = 5;
        countdownText = UI.tv(this, "", 13, false, 0xFFB7ADAF);
        countdownText.setGravity(Gravity.CENTER);
        col.addView(countdownText);
        updateCountdown();
        LinearLayout btns = new LinearLayout(this);
        btns.setGravity(Gravity.CENTER);
        TextView cancel = UI.tv(this, "Cancel", 14, true, 0xFFECE7E8);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(UI.dp(this, 14), UI.dp(this, 11), UI.dp(this, 14), UI.dp(this, 11));
        cancel.setBackground(UI.box(0xFF262324, UI.dp(this, 24), 0, 0));
        cancel.setOnClickListener(v -> cancelAutoNext());
        Motion.press(cancel);
        TextView now = m3RedPill(R.drawable.ic_play, "Play now", v -> switchTo(index + 1));
        btns.addView(cancel, new LinearLayout.LayoutParams(0, -2, 1f));
        btns.addView(UI.space(this, 1), UI.lp(UI.dp(this, 10), 1));
        btns.addView(now, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = UI.dp(this, 12);
        col.addView(btns, bp);
        FrameLayout.LayoutParams op = new FrameLayout.LayoutParams(
                Math.min(UI.dp(this, 320), getResources().getDisplayMetrics().widthPixels - UI.dp(this, 36)), -2, Gravity.CENTER);
        nextOverlay.addView(col, op);
        nextOverlay.setAlpha(0f);
        videoHolder.addView(nextOverlay, new FrameLayout.LayoutParams(-1, -1));
        nextOverlay.animate().alpha(1f).setDuration(220).withLayer().start();
        handler.postDelayed(ticker, 1000);
    }

    // ---------- loading ----------
    private void load() {
        resumed = false;
        streamRefreshing = false;
        streamErrorRetries = 0;
        triedFallbackUrl = false;
        videoWidth = 0;
        videoHeight = 0;
        currentYoutubeId = null;
        currentStreamBundle = null;
        handler.removeCallbacks(saver);
        handler.removeCallbacks(streamRefreshTask);
        if (player != null) { player.release(); player = null; }
        if (yt != null) { yt.release(); yt = null; }
        ytControls = null;
        panel = null;
        videoHolder.removeAllViews();
        LinearLayout loadBox = new LinearLayout(this);
        loadBox.setOrientation(LinearLayout.VERTICAL);
        loadBox.setGravity(Gravity.CENTER);
        ProgressBar spin = new ProgressBar(this);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(m3Primary()));
        loadBox.addView(spin, UI.lp(-2, -2));
        TextView loadTv = UI.tv(this, "Decrypting video...", 13, true, Color.WHITE);
        loadTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ltp = new LinearLayout.LayoutParams(-2, -2);
        ltp.topMargin = UI.dp(this, 10);
        loadBox.addView(loadTv, ltp);
        videoHolder.addView(loadBox, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        if (directQualitiesJson != null && !directQualitiesJson.isEmpty()) {
            Models.StreamBundle multi = parseDirectQualitiesBundle(directQualitiesJson);
            if (multi != null && multi.streams != null && !multi.streams.isEmpty()) {
                videoHolder.removeAllViews();
                startStreamExo(multi);
                return;
            }
        }
        if (directPlayUrl != null && !directPlayUrl.isEmpty()) {
            videoHolder.removeAllViews();
            java.util.Map<String, String> hdrs = directPlayUrl.contains("googlevideo.com")
                    ? java.util.Collections.singletonMap("User-Agent", YouTubeExtractor.activeUa())
                    : java.util.Collections.emptyMap();
            startExo(new Models.PlaySource(directPlayUrl, hdrs));
            return;
        }
        if (lectureId >= 0 && Downloads.has(this, lectureId)) {  // saved on this phone: plays with no internet
            videoHolder.removeAllViews();
            startExo(new Models.PlaySource(android.net.Uri.fromFile(Downloads.file(this, lectureId)).toString(), java.util.Collections.emptyMap()));
            return;
        }
        if ("stream".equals(playerMode)) {
            loadStreamPlayer();
            return;
        }
        loadDefaultPlayer();
    }

    private boolean currentLectureHasMultiQuality() {
        if (lectureId < 0) return false;
        for (Models.Batch b : Catalog.batches) {
            for (Models.Lecture l : b.direct.lectures) if (l.id == lectureId) return l.qualities != null && l.qualities.size() > 1;
            for (Models.Subject s : b.subjects) {
                for (Models.Lecture l : s.direct.lectures) if (l.id == lectureId) return l.qualities != null && l.qualities.size() > 1;
                for (Models.UnitItem u : s.units) {
                    for (Models.Lecture l : u.lectures) if (l.id == lectureId) return l.qualities != null && l.qualities.size() > 1;
                }
            }
        }
        return false;
    }

    private void loadDefaultPlayer() {
        // Only call /play/{id}/streams when this lecture actually has 2+ qualities;
        // otherwise send a single cached Api.playSource() call (zero double requests!).
        if (currentLectureHasMultiQuality()) {
            run(() -> Api.playStreams(lectureId, false), new Api.Callback<Models.StreamBundle>() {
                @Override public void onSuccess(Models.StreamBundle mq) {
                    if (mq != null && mq.streams != null && !mq.streams.isEmpty()) {
                        videoHolder.removeAllViews();
                        startStreamExo(mq);
                    } else {
                        loadSingleCachedSource();
                    }
                }
                @Override public void onError(Api.ApiException e) {
                    loadSingleCachedSource();
                }
            });
            return;
        }
        loadSingleCachedSource();
    }

    private void loadSingleCachedSource() {
        run(() -> Api.playSource(lectureId, "video"), new Api.Callback<Models.PlaySource>() {
            @Override public void onSuccess(Models.PlaySource src) {
                videoHolder.removeAllViews();
                String ytId = MediaLinks.youtubeId(src.url);
                if (ytId != null) startYoutube(ytId);
                else startExo(src);
            }
            @Override public void onError(Api.ApiException e) {
                showPlayerError(e.getMessage(), false);
            }
        });
    }

    private Models.StreamBundle fetchStreamBundleSmart(int targetId, boolean forceBackendRefresh) throws Api.ApiException {
        // Always prefer backend /play/{id}/streams first so Cloudflare AES-256-GCM encryption
        // and server-side yt_streams (deno/ejs/cookies) are used cleanly without on-device 403s.
        try {
            Models.StreamBundle backend = Api.playStreams(targetId, forceBackendRefresh);
            if (backend != null && ((backend.streams != null && !backend.streams.isEmpty())
                    || ("direct".equals(backend.kind) && backend.url != null && !backend.url.isEmpty())
                    || "stream".equals(backend.kind))) {
                return backend;
            }
        } catch (Api.ApiException backendErr) {
            if (forceBackendRefresh) throw backendErr;
        }
        // Fallback to direct PlaySource / on-device extractor only if backend streams unavailable
        Models.PlaySource src = Api.playSource(targetId, "video");
        String ytId = MediaLinks.youtubeId(src.url);
        if (ytId != null) {
            currentYoutubeId = ytId;
            Models.StreamBundle local = YouTubeExtractor.extract(ytId);
            if (local != null && local.streams != null && !local.streams.isEmpty()) {
                return local;
            }
            return Api.playStreams(targetId, true);
        }
        Models.StreamBundle direct = new Models.StreamBundle();
        direct.kind = "direct";
        direct.url = src.url;
        return direct;
    }

    private void loadStreamPlayer() {
        final int targetId = lectureId;
        run(() -> fetchStreamBundleSmart(targetId, false), new Api.Callback<Models.StreamBundle>() {
            @Override public void onSuccess(Models.StreamBundle bundle) {
                if (targetId != lectureId) return;
                videoHolder.removeAllViews();
                if (bundle != null && bundle.streams != null && !bundle.streams.isEmpty()) {
                    if (bundle.duration > 0) {
                        final int durSec = bundle.duration;
                        run(() -> { Api.reportDuration(targetId, durSec); return null; }, new Api.Callback<Void>() {
                            @Override public void onSuccess(Void v) {}
                            @Override public void onError(Api.ApiException e) {}
                        });
                    }
                    startStreamExo(bundle);
                } else if (bundle != null && "direct".equals(bundle.kind) && !bundle.url.isEmpty()) {
                    startExo(new Models.PlaySource(bundle.url, java.util.Collections.emptyMap()));
                } else if (bundle != null && "stream".equals(bundle.kind)) {
                    startExo(new Models.PlaySource(Api.baseUrl() + "/media/" + lectureId + "/video", Api.authHeaders()));
                } else {
                    showPlayerError("Could not load video right now. Tap Try again or switch player.", true);
                }
            }
            @Override public void onError(Api.ApiException e) {
                if (targetId != lectureId) return;
                showPlayerError(e.getMessage(), true);
            }
        });
    }

    private void showPlayerError(String message, boolean offerPlayer1Fallback) {
        videoHolder.removeAllViews();
        LinearLayout box = new LinearLayout(PlayerActivity.this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        TextView msg = UI.tv(PlayerActivity.this, message == null ? "Could not load video." : message, 14, false, Color.WHITE);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(UI.dp(PlayerActivity.this, 24), 0, UI.dp(PlayerActivity.this, 24), UI.dp(PlayerActivity.this, 12));
        box.addView(msg);
        LinearLayout actions = new LinearLayout(PlayerActivity.this);
        actions.setGravity(Gravity.CENTER);
        actions.addView(m3RedPill(0, "Try again", v -> load()));
        if (offerPlayer1Fallback) {
            actions.addView(UI.space(PlayerActivity.this, 1), UI.lp(UI.dp(PlayerActivity.this, 10), 1));
            TextView sw = UI.tv(PlayerActivity.this, "Use Player 1", 14, true, Color.WHITE);
            sw.setGravity(Gravity.CENTER);
            sw.setPadding(UI.dp(PlayerActivity.this, 16), UI.dp(PlayerActivity.this, 12), UI.dp(PlayerActivity.this, 16), UI.dp(PlayerActivity.this, 12));
            sw.setBackground(UI.box(0xFF262324, UI.dp(PlayerActivity.this, 24), 0x40FFFFFF, UI.dp(PlayerActivity.this, 1)));
            sw.setOnClickListener(v -> { playerMode = "default"; load(); });
            Motion.press(sw);
            actions.addView(sw);
        }
        box.addView(actions);
        videoHolder.addView(box, new FrameLayout.LayoutParams(-1, -1));
    }

    private Models.StreamBundle parseDirectQualitiesBundle(String json) {
        try {
            com.google.gson.JsonElement el = com.google.gson.JsonParser.parseString(json);
            if (!el.isJsonArray()) return null;
            Models.StreamBundle b = new Models.StreamBundle();
            b.kind = "direct_multi";
            b.title = title;
            b.audioUrl = directAudioUrl != null ? directAudioUrl : "";
            for (com.google.gson.JsonElement item : el.getAsJsonArray()) {
                if (!item.isJsonObject()) continue;
                com.google.gson.JsonObject o = item.getAsJsonObject();
                Models.StreamOption opt = new Models.StreamOption();
                opt.key = Models.str(o, "key");
                opt.kind = Models.str(o, "kind").isEmpty() ? "combined" : Models.str(o, "kind");
                opt.label = Models.str(o, "label").isEmpty() ? "Auto" : Models.str(o, "label");
                opt.height = Models.num(o, "height");
                opt.ext = Models.str(o, "ext").isEmpty() ? "mp4" : Models.str(o, "ext");
                opt.size = Models.str(o, "size");
                opt.url = Models.str(o, "url");
                if (!opt.url.isEmpty()) b.streams.add(opt);
            }
            return b.streams.isEmpty() ? null : b;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void copyActiveStreamUrl() {
        String activeUrl = directPlayUrl;
        if (currentStreamBundle != null && currentStreamBundle.streams != null && !currentStreamBundle.streams.isEmpty()) {
            int safeIdx = Math.max(0, Math.min(currentStreamIdx, currentStreamBundle.streams.size() - 1));
            String u = currentStreamBundle.streams.get(safeIdx).url;
            if (u != null && !u.isEmpty()) activeUrl = u;
        }
        if (activeUrl == null || activeUrl.isEmpty()) {
            toast("Video link not available.");
            return;
        }
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Video Link", activeUrl));
            toast("Link copied!");
        }
    }

    /** Caps ExoPlayer RAM buffer to ~12 MB (4s-12s window) instead of default 50s / 150+ MB. */
    private static androidx.media3.exoplayer.DefaultLoadControl buildLowRamLoadControl() {
        return new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setAllocator(new androidx.media3.exoplayer.upstream.DefaultAllocator(true, 64 * 1024))
                .setBufferDurationsMs(15_000, 45_000, 1_500, 3_500)
                .setTargetBufferBytes(32 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();
    }

    private static boolean isHlsStream(String url, String kind) {
        if ("hls".equalsIgnoreCase(kind)) return true;
        if (url == null) return false;
        String low = url.toLowerCase(java.util.Locale.US);
        return low.contains(".m3u8") || low.contains("/dl/hls/");
    }

    // ---------- Player 2: Multi-quality HD Stream ExoPlayer + Auto-Refresh ----------
    private MediaSource buildStreamMediaSource(Models.StreamOption opt, String audioUrl) {
        DefaultDataSource.Factory dsf = new DefaultDataSource.Factory(this, streamHttpFactory);
        boolean hls = isHlsStream(opt.url, opt.kind);
        MediaSource videoSrc;
        if (hls) {
            MediaItem mi = new MediaItem.Builder()
                    .setUri(opt.url)
                    .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                    .build();
            videoSrc = new androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dsf)
                    .setAllowChunklessPreparation(false)
                    .createMediaSource(mi);
        } else {
            DefaultMediaSourceFactory dmf = new DefaultMediaSourceFactory(dsf);
            videoSrc = dmf.createMediaSource(new MediaItem.Builder().setUri(opt.url).build());
        }
        if (!hls && "video".equals(opt.kind) && audioUrl != null && !audioUrl.isEmpty()) {
            DefaultMediaSourceFactory dmf = new DefaultMediaSourceFactory(dsf);
            MediaSource audioSrc = dmf.createMediaSource(MediaItem.fromUri(audioUrl));
            return new MergingMediaSource(true, videoSrc, audioSrc);
        }
        return videoSrc;
    }

    private int pickDefaultStreamIndex(List<Models.StreamOption> list) {
        // Prefer 720p for crisp instant start; otherwise highest <= 720p, else first item.
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).height == 720) return i;
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).height > 0 && list.get(i).height <= 720) return i;
        }
        return 0;
    }

    private int findMatchingHeightIndex(List<Models.StreamOption> list, int targetHeight) {
        if (targetHeight <= 0) return pickDefaultStreamIndex(list);
        int bestIdx = 0;
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < list.size(); i++) {
            int diff = Math.abs(list.get(i).height - targetHeight);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private void setPlayer2EncryptedBadge(boolean active, boolean encrypted) {
        isPlayer2Ui = active;
        if (encryptedPill != null) {
            encryptedPill.setVisibility(active && encrypted ? View.VISIBLE : View.GONE);
        }
        applyLayout();
    }

    private void renderWebQualityBar(Models.StreamBundle bundle, int selectedIdx) {
        if (webQualityBar == null || webQualityRow == null) return;
        webQualityRow.removeAllViews();
        if (bundle == null || bundle.streams == null || bundle.streams.size() <= 1) {
            webQualityBar.setVisibility(View.GONE);
            return;
        }
        boolean darkUi = UI.dark(this);
        int softBg = darkUi ? 0xFF2A232A : 0xFFE6DDE6;
        int textCol = darkUi ? 0xFFF5EFF4 : 0xFF1B161B;
        int mutedCol = darkUi ? 0xFFA69BA4 : 0xFF665B65;
        int primaryCol = 0xFFE53950;

        TextView lbl = UI.tv(this, "Quality:", 12, true, mutedCol);
        LinearLayout.LayoutParams lpLbl = new LinearLayout.LayoutParams(-2, -2);
        lpLbl.setMargins(0, 0, UI.dp(this, 8), 0);
        webQualityRow.addView(lbl, lpLbl);

        for (int i = 0; i < bundle.streams.size(); i++) {
            final int idx = i;
            Models.StreamOption o = bundle.streams.get(i);
            String shortLbl = (o.label == null || o.label.isEmpty()) ? "HD" : o.label;
            boolean active = (i == selectedIdx);
            TextView pill = UI.tv(this, shortLbl, 12, true, active ? Color.WHITE : textCol);
            pill.setPadding(UI.dp(this, 12), UI.dp(this, 6), UI.dp(this, 12), UI.dp(this, 6));
            pill.setBackground(UI.box(active ? primaryCol : softBg, UI.dp(this, 10), 0, 0));
            pill.setForeground(UI.rippleOver(this, UI.dp(this, 10)));
            pill.setOnClickListener(v -> {
                if (player == null || currentStreamBundle == null || idx < 0 || idx >= currentStreamBundle.streams.size()) return;
                if (idx == currentStreamIdx) return;
                currentStreamIdx = idx;
                Models.StreamOption picked = currentStreamBundle.streams.get(idx);
                long posMs = Math.max(0L, player.getCurrentPosition());
                boolean playNow = player.getPlayWhenReady();
                player.setMediaSource(buildStreamMediaSource(picked, currentStreamBundle.audioUrl), posMs);
                player.prepare();
                player.setPlayWhenReady(playNow);
                bindStreamQualitiesToControls(currentStreamBundle, idx);
            });
            Motion.press(pill);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
            plp.setMargins(0, 0, UI.dp(this, 8), 0);
            webQualityRow.addView(pill, plp);
        }
        boolean full = fullscreen || landscape();
        webQualityBar.setVisibility(!full && isPlayer2Ui ? View.VISIBLE : View.GONE);
    }

    private void bindStreamQualitiesToControls(Models.StreamBundle bundle, int selectedIdx) {
        if (ytControls == null || bundle == null || bundle.streams == null) return;
        int n = bundle.streams.size();
        String[] labels = new String[n];
        String[] subs = new String[n];
        String[] shorts = new String[n];
        for (int i = 0; i < n; i++) {
            Models.StreamOption o = bundle.streams.get(i);
            labels[i] = o.displayTitle();
            subs[i] = o.displaySubtitle();
            shorts[i] = o.label.isEmpty() ? "HD" : o.label;
        }
        ytControls.setStreamQualities(labels, subs, shorts, selectedIdx, idx -> {
            if (player == null || currentStreamBundle == null || idx < 0 || idx >= currentStreamBundle.streams.size()) return;
            currentStreamIdx = idx;
            Models.StreamOption picked = currentStreamBundle.streams.get(idx);
            long posMs = Math.max(0L, player.getCurrentPosition());
            boolean playNow = player.getPlayWhenReady();
            player.setMediaSource(buildStreamMediaSource(picked, currentStreamBundle.audioUrl), posMs);
            player.prepare();
            player.setPlayWhenReady(playNow);
            renderWebQualityBar(currentStreamBundle, idx);
        });
        renderWebQualityBar(bundle, selectedIdx);
    }

    private void scheduleStreamRefresh(long expiresAtMs) {
        handler.removeCallbacks(streamRefreshTask);
        if (expiresAtMs <= 0L) return;
        // Auto-refresh 1 minute (60s) before expiry so URLs never expire mid-playback
        long delayMs = (expiresAtMs - 60_000L) - System.currentTimeMillis();
        if (delayMs < 15_000L) delayMs = 15_000L;
        handler.postDelayed(streamRefreshTask, delayMs);
    }

    private void refreshStreamsBeforeExpiry() {
        if (!alive() || player == null || currentStreamBundle == null || streamRefreshing) return;
        streamRefreshing = true;
        final int targetId = lectureId;
        final int targetHeight = (currentStreamIdx >= 0 && currentStreamIdx < currentStreamBundle.streams.size())
                ? currentStreamBundle.streams.get(currentStreamIdx).height : 720;

        run(() -> fetchStreamBundleSmart(targetId, true), new Api.Callback<Models.StreamBundle>() {
            @Override public void onSuccess(Models.StreamBundle fresh) {
                streamRefreshing = false;
                if (!alive() || targetId != lectureId || player == null || fresh == null || fresh.streams.isEmpty()) return;
                currentStreamBundle = fresh;
                currentStreamIdx = findMatchingHeightIndex(fresh.streams, targetHeight);
                Models.StreamOption opt = fresh.streams.get(currentStreamIdx);
                long posMs = Math.max(0L, player.getCurrentPosition());
                boolean playNow = player.getPlayWhenReady();
                player.setMediaSource(buildStreamMediaSource(opt, fresh.audioUrl), posMs);
                player.prepare();
                player.setPlayWhenReady(playNow);
                bindStreamQualitiesToControls(fresh, currentStreamIdx);
                scheduleStreamRefresh(fresh.expiresAtMs);
            }
            @Override public void onError(Api.ApiException e) {
                streamRefreshing = false;
                if (alive() && targetId == lectureId && player != null) {
                    handler.postDelayed(streamRefreshTask, 20_000L);
                }
            }
        });
    }

    private void startStreamExo(Models.StreamBundle bundle) {
        currentStreamBundle = bundle;
        currentStreamIdx = "direct_multi".equals(bundle.kind) ? 0 : pickDefaultStreamIndex(bundle.streams);
        String firstUrl = bundle.streams.get(currentStreamIdx).url;
        String ua = (firstUrl != null && firstUrl.contains("googlevideo.com"))
                ? YouTubeExtractor.activeUa()
                : "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
        streamHttpFactory = new DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(20_000)
                .setUserAgent(ua);
        Map<String, String> cfHdrs = cfWorkerHeaders(firstUrl);
        if (cfHdrs.isEmpty() && bundle.audioUrl != null) cfHdrs = cfWorkerHeaders(bundle.audioUrl);
        if (!cfHdrs.isEmpty()) {
            streamHttpFactory.setDefaultRequestProperties(cfHdrs);
        }
        player = new ExoPlayer.Builder(this)
                .setLoadControl(buildLowRamLoadControl())
                .build();
        player.addListener(new Player.Listener() {
            @Override public void onTracksChanged(androidx.media3.common.Tracks tracks) {
                if (ytControls != null) ytControls.refreshTrackButtons();
            }
            @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize vs) {
                if (vs.width > 0 && vs.height > 0 && (vs.width != videoWidth || vs.height != videoHeight)) {
                    videoWidth = vs.width;
                    videoHeight = vs.height;
                    applyLayout();
                }
            }
            @Override public void onPlayerError(PlaybackException error) {
                // If direct original CDN URL rejected phone (403/Referer), seamlessly fall back once to signed stream URL
                if (lectureId < 0 && !triedFallbackUrl && directFallbackUrl != null && !directFallbackUrl.isEmpty()
                        && player != null && currentStreamBundle != null && !currentStreamBundle.streams.isEmpty()) {
                    triedFallbackUrl = true;
                    Models.StreamOption fb = new Models.StreamOption();
                    Models.StreamOption cur = currentStreamBundle.streams.get(Math.max(0, Math.min(currentStreamIdx, currentStreamBundle.streams.size() - 1)));
                    fb.key = cur.key;
                    fb.kind = cur.kind;
                    fb.label = cur.label;
                    fb.height = cur.height;
                    fb.ext = cur.ext;
                    fb.url = directFallbackUrl;
                    player.setMediaSource(buildStreamMediaSource(fb, currentStreamBundle.audioUrl));
                    player.prepare();
                    player.setPlayWhenReady(true);
                    return;
                }
                // Safety net: if a stream URL expired early or returned 403, refresh up to 2 times
                if (lectureId >= 0 && currentStreamBundle != null && !streamRefreshing && streamErrorRetries < 2) {
                    streamErrorRetries++;
                    refreshStreamsBeforeExpiry();
                } else {
                    showPlayerError("Video playback failed (" + error.getErrorCodeName() + "). Tap Try again.", lectureId >= 0);
                }
            }
        });

        PlayerView pv = new PlayerView(this);
        pv.setPlayer(player);
        pv.setUseController(false);
        pv.setControllerAutoShow(false);
        pv.hideController();
        pv.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
        pv.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        videoHolder.addView(pv, new FrameLayout.LayoutParams(-1, -1));

        ytControls = new YtControls(this, player, pv, title, "stream".equals(playerMode), new YtControls.Host() {
            @Override public boolean isFullscreen() { return fullscreen || landscape(); }
            @Override public void toggleFullscreen() { setFullscreen(!(fullscreen || landscape())); }
            @Override public void onBack() { getOnBackPressedDispatcher().onBackPressed(); }
        });
        videoHolder.addView(ytControls, new FrameLayout.LayoutParams(-1, -1));
        ytControls.setOnEnded(this::onVideoEnded);
        ytControls.setNeighbours(index > 0, index < ids.length - 1, () -> switchTo(index - 1), () -> switchTo(index + 1));
        ytControls.setOnPlaylist(ids.length > 1 ? this::showPlaylistPanel : null);
        boolean cfEnc = (firstUrl != null && firstUrl.contains("/s?t=v1."))
                || (bundle.audioUrl != null && bundle.audioUrl.contains("/s?t=v1."));
        setPlayer2EncryptedBadge(lectureId >= 0, cfEnc);
        bindStreamQualitiesToControls(bundle, currentStreamIdx);
        if (lectureId < 0) {
            ytControls.setOnCopyStreamUrl(this::copyActiveStreamUrl);
        }

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Models.StreamOption initial = bundle.streams.get(currentStreamIdx);
        float from = lectureId >= 0 ? Progress.resume(this, lectureId) : 0f;
        if (from > 0) {
            player.setMediaSource(buildStreamMediaSource(initial, bundle.audioUrl), (long) (from * 1000));
            toast("Resuming from " + Progress.clock(from));
        } else {
            player.setMediaSource(buildStreamMediaSource(initial, bundle.audioUrl));
        }
        player.prepare();
        player.setPlayWhenReady(true);
        if (lectureId >= 0) {
            handler.postDelayed(saver, 5000);
            scheduleStreamRefresh(bundle.expiresAtMs);
        }
        addWatermark();
    }

    // ---------- ExoPlayer ----------
    private static Map<String, String> cfWorkerHeaders(String url) {
        if (url == null || (!url.contains("/s?t=v1.") && !url.contains(".workers.dev/"))) {
            return java.util.Collections.emptyMap();
        }
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String scheme = u.getScheme();
            String host = u.getHost();
            if (scheme != null && host != null && !host.isEmpty()) {
                String origin = scheme + "://" + host;
                Map<String, String> m = new java.util.HashMap<>();
                m.put("Origin", origin);
                m.put("Referer", origin + "/");
                return m;
            }
        } catch (Exception ignored) { }
        return java.util.Collections.emptyMap();
    }

    private void startExo(Models.PlaySource src) {
        Map<String, String> headers = new java.util.HashMap<>();
        if (src.headers != null) headers.putAll(src.headers);
        Map<String, String> cfHdrs = cfWorkerHeaders(src.url);
        for (Map.Entry<String, String> e : cfHdrs.entrySet()) {
            if (!headers.containsKey(e.getKey())) headers.put(e.getKey(), e.getValue());
        }
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(20_000)
                .setDefaultRequestProperties(headers);
        player = new ExoPlayer.Builder(this)
                .setLoadControl(buildLowRamLoadControl())
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http)))
                .build();
        player.addListener(new Player.Listener() {
            @Override public void onTracksChanged(androidx.media3.common.Tracks tracks) {
                if (ytControls != null) ytControls.refreshTrackButtons();
            }
            @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize vs) {
                if (vs.width > 0 && vs.height > 0 && (vs.width != videoWidth || vs.height != videoHeight)) {
                    videoWidth = vs.width;
                    videoHeight = vs.height;
                    applyLayout();
                }
            }
            private boolean triedProgressiveFallback = false;
            @Override public void onPlayerError(PlaybackException error) {
                if (!triedProgressiveFallback && isHlsStream(src.url, "") && player != null) {
                    // Some hosts (e.g. Telegram file streamers) serve real MP4 files with a .m3u8 filename.
                    triedProgressiveFallback = true;
                    DefaultDataSource.Factory dsf = new DefaultDataSource.Factory(PlayerActivity.this, http);
                    MediaItem pItem = new MediaItem.Builder().setUri(src.url).build();
                    player.setMediaSource(new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dsf)
                            .createMediaSource(pItem));
                    player.prepare();
                    player.setPlayWhenReady(true);
                    return;
                }
                if (lectureId < 0 && !triedFallbackUrl && directFallbackUrl != null && !directFallbackUrl.isEmpty() && player != null) {
                    triedFallbackUrl = true;
                    MediaItem.Builder fbm = new MediaItem.Builder().setUri(directFallbackUrl);
                    if (isHlsStream(directFallbackUrl, "")) {
                        fbm.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8);
                    }
                    player.setMediaItem(fbm.build());
                    player.prepare();
                    player.setPlayWhenReady(true);
                }
            }
        });
        setPlayer2EncryptedBadge(lectureId >= 0, src.url != null && src.url.contains("/s?t=v1."));
        PlayerView pv = new PlayerView(this);
        pv.setPlayer(player);
        pv.setUseController(false);
        pv.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
        pv.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        videoHolder.addView(pv, new FrameLayout.LayoutParams(-1, -1));
        ytControls = new YtControls(this, player, pv, title, "stream".equals(playerMode), new YtControls.Host() {
            @Override public boolean isFullscreen() { return fullscreen || landscape(); }
            @Override public void toggleFullscreen() { setFullscreen(!(fullscreen || landscape())); }
            @Override public void onBack() { getOnBackPressedDispatcher().onBackPressed(); }
        });
        videoHolder.addView(ytControls, new FrameLayout.LayoutParams(-1, -1));
        ytControls.setOnEnded(this::onVideoEnded);
        ytControls.setNeighbours(index > 0, index < ids.length - 1, () -> switchTo(index - 1), () -> switchTo(index + 1));
        ytControls.setOnPlaylist(ids.length > 1 ? this::showPlaylistPanel : null);
        if (directPlayUrl != null && !directPlayUrl.isEmpty() && !directPlayUrl.startsWith("file://")) {
            ytControls.setOnCopyStreamUrl(this::copyActiveStreamUrl);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (isHlsStream(src.url, "")) {
            MediaItem mi = new MediaItem.Builder()
                    .setUri(src.url)
                    .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                    .build();
            DefaultDataSource.Factory dsf = new DefaultDataSource.Factory(this, http);
            player.setMediaSource(new androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dsf)
                    .setAllowChunklessPreparation(false)
                    .createMediaSource(mi));
        } else {
            player.setMediaItem(new MediaItem.Builder().setUri(src.url).build());
        }
        float from = Progress.resume(this, lectureId);
        if (from > 0) {
            player.seekTo((long) (from * 1000));
            toast("Resuming from " + Progress.clock(from));
        }
        player.prepare();
        player.setPlayWhenReady(true);
        handler.postDelayed(saver, 5000);
        addWatermark();
    }

    // ---------- YouTube ----------
    private void startYoutube(String videoId) {
        yt = new YouTubePlayerView(this);
        yt.setBackgroundColor(Color.BLACK);
        videoHolder.addView(yt, new FrameLayout.LayoutParams(-1, -1));
        // Plain black cover while the video loads, so YouTube's own logo / play button is never seen.
        final FrameLayout cover = new FrameLayout(this);
        cover.setBackgroundColor(Color.BLACK);
        android.widget.ProgressBar spin = new android.widget.ProgressBar(this);
        spin.setIndeterminate(true);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(UI.TEAL));
        cover.addView(spin, new FrameLayout.LayoutParams(UI.dp(this, 36), UI.dp(this, 36), Gravity.CENTER));
        videoHolder.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        final Runnable dropCover = () -> {
            if (cover.getParent() == null) return;
            cover.animate().alpha(0f).setDuration(250).withEndAction(() -> videoHolder.removeView(cover)).start();
        };
        cover.postDelayed(dropCover, 15000);   // never leave it up if the player is slow to report
        yt.addListener(new YouTubePlayerListener() {
            @Override public void onPlaying(String videoId) {
                cover.postDelayed(dropCover, 700);
                if (resumed || yt == null) return;
                resumed = true;
                float from = Progress.resume(PlayerActivity.this, lectureId);
                if (from > 0) {
                    yt.seekTo(from);
                    toast("Resuming from " + Progress.clock(from));
                }
            }
            @Override public void onTimeUpdate(float currentTime, float duration) {
                if (Math.abs(currentTime - lastSavedAt) >= 5f) {
                    lastSavedAt = currentTime;
                    Progress.save(PlayerActivity.this, lectureId, currentTime, duration);
                }
            }
            @Override public void onError(String message) {
                toast(message);
            }
        });

        // PLAYit-style controls (gestures, lock, speed, fit, fullscreen) on top of the video.
        ytControls = new YtControls(this, yt, title, new YtControls.Host() {
            @Override public boolean isFullscreen() { return fullscreen || landscape(); }
            @Override public void toggleFullscreen() { setFullscreen(!(fullscreen || landscape())); }
            @Override public void onBack() { getOnBackPressedDispatcher().onBackPressed(); }
        });
        videoHolder.addView(ytControls, new FrameLayout.LayoutParams(-1, -1));
        ytControls.setOnEnded(this::onVideoEnded);
        ytControls.setNeighbours(index > 0, index < ids.length - 1, () -> switchTo(index - 1), () -> switchTo(index + 1));
        ytControls.setOnPlaylist(ids.length > 1 ? this::showPlaylistPanel : null);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        yt.loadVideo(videoId);
        addWatermark();
    }

    // ---------- fullscreen ----------
    private OrientationEventListener oel;
    private int forcedLandscape = -1;   // -1 = nothing forced, 1 = forced landscape, 0 = forced portrait

    /** The fullscreen button: turn the screen the way asked, then hand control back to the phone's
     *  auto-rotate as soon as the phone is actually held that way. */
    private void setFullscreen(boolean full) {
        fullscreen = full;
        forcedLandscape = full ? 1 : 0;
        setRequestedOrientation(full ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        applyLayout();
    }

    private boolean autoRotateOn() {
        try {
            return android.provider.Settings.System.getInt(getContentResolver(), android.provider.Settings.System.ACCELEROMETER_ROTATION, 1) == 1;
        } catch (Exception e) {
            return true;
        }
    }

    private void watchRotation() {
        // follow the phone's auto-rotate setting: held sideways -> landscape, upright -> portrait
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER);
        oel = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int deg) {
                if (forcedLandscape < 0 || deg == ORIENTATION_UNKNOWN) return;
                boolean sideways = (deg > 60 && deg < 120) || (deg > 240 && deg < 300);
                boolean upright = deg < 30 || deg > 330 || (deg > 150 && deg < 210);
                if ((forcedLandscape == 1 && sideways) || (forcedLandscape == 0 && upright)) {
                    forcedLandscape = -1;
                    // Only hand control back when the phone's auto-rotate is ON. With auto-rotate off,
                    // "user" orientation means portrait, which threw the video back out of landscape.
                    if (autoRotateOn()) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER);
                }
            }
        };
        if (oel.canDetectOrientation()) oel.enable();
    }

    private boolean landscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        fullscreen = landscape();   // whichever way the phone ended up decides the layout
        applyLayout();  // phone rotated or window resized: refit everything
    }

    /** Sizes the video to whatever screen this is: 16:9 across the width in portrait (never taller
     *  than 45% of the screen, so the PDF keeps room), full screen in landscape. */
    private void applyLayout() {
        boolean full = fullscreen || landscape();
        if (!full && panel != null) closePlaylistPanel();
        if (ytControls != null) ytControls.refreshOrientation();
        if (webQualityBar != null) {
            boolean hasMultiQ = currentStreamBundle != null && currentStreamBundle.streams != null && currentStreamBundle.streams.size() > 1;
            webQualityBar.setVisibility(!full && isPlayer2Ui && hasMultiQ ? View.VISIBLE : View.GONE);
        }
        info.setVisibility(full ? View.GONE : View.VISIBLE);
        drawerHandle.setVisibility(full ? View.GONE : View.VISIBLE);
        drawerBody.setVisibility(!full && drawerOpen ? View.VISIBLE : View.GONE);
        updateDrawerLabel();
        int w = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
        int h;
        if (full) {
            h = ViewGroup.LayoutParams.MATCH_PARENT;
        } else if (videoWidth > 0 && videoHeight > 0) {
            int naturalH = (int) ((long) w * videoHeight / videoWidth);
            if (videoHeight > videoWidth) {
                // Vertical / Short video (9:16, 3:4): expand player height naturally for Shorts/Reels/TikTok
                int maxShortH = (int) (sh * (lectureId < 0 ? 0.75f : 0.62f));
                h = Math.max(w * 9 / 16, Math.min(naturalH, maxShortH));
            } else if (videoHeight == videoWidth) {
                h = Math.min(naturalH, (int) (sh * 0.60f));
            } else {
                h = Math.max((int) (sh * 0.24f), Math.min(naturalH, (int) (sh * 0.48f)));
            }
        } else {
            h = Math.min(w * 9 / 16, (int) (sh * 0.45f));
        }
        rootCol.removeView(videoHolder);
        rootCol.addView(videoHolder, 0, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h));
        holderBackground(full);

        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), rootCol);
        if (full) {
            c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            c.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void holderBackground(boolean full) {
        if (bg != null) bg.setBackgroundColor(full ? Color.BLACK : 0);
    }

    // ---------- lifecycle ----------
    @Override protected void onPause() {
        super.onPause();
        saveExoProgress();
        if (player != null) player.pause();
        if (yt != null) { yt.pause(); yt.onPause(); }
    }

    @Override protected void onResume() {
        super.onResume();
        if (yt != null) yt.onResume();
    }

    @Override protected void onDestroy() {
        if (oel != null) oel.disable();
        if (pdfPanel != null) pdfPanel.release();
        handler.removeCallbacksAndMessages(null);
        saveExoProgress();
        if (player != null) { player.release(); player = null; }
        if (yt != null) {
            YouTubePlayerView v = yt;
            yt = null;
            ytControls = null;
            ViewGroup parent = (ViewGroup) v.getParent();
            if (parent != null) parent.removeView(v);
            v.release();
        }
        super.onDestroy();
    }
}
