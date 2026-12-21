package com.itachi.universe;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.content.res.ResourcesCompat;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import com.arknox.youtube.YouTubePlayerListener;
import com.arknox.youtube.YouTubePlayerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Official YouTube-inspired playback controls with Material 3 Solid Red + Frosted Glass styling
 * and GPU-layered lag-free animations for both Player 1 and Player 2.
 *
 * Gestures: double tap left/right = -10s/+10s with ripple flash, double tap centre = play/pause,
 * swipe left/right = seek, swipe up/down left = brightness, right = volume,
 * long press = 2x speed, single tap = show/hide controls.
 */
public class YtControls extends FrameLayout {

    public interface Host {
        boolean isFullscreen();
        void toggleFullscreen();
        void onBack();
    }

    private static final float[] SPEEDS = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 3.5f, 4f};
    private static final float YT_MAX_SPEED = 2f;
    private static final String[] YT_QUALITY = {"Auto", "1080p", "720p", "480p", "360p", "240p"};
    private static final String[] YT_QUALITY_KEY = {"default", "hd1080", "hd720", "large", "medium", "small"};
    private static final String[] FIT_NAMES = {"Fit", "Zoom", "Stretch"};
    private static final int NONE = 0, SEEK = 1, BRIGHT = 2, VOL = 3;
    private static final long HIDE_MS = 3500;
    private static final int RED = 0xFFE53950;
    private static final int RED_GLASS = 0xD94A0D16;
    private static final int DARK_GLASS = 0xB8141214;

    private final Activity act;
    private final YouTubePlayerView yt;
    private final ExoPlayer exo;
    private final PlayerView exoView;
    private final Host host;
    private final boolean simpleStyle;
    private final AudioManager audio;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final GestureDetector gd;
    private final int slop;
    private final int maxVol;

    private FrameLayout controls;
    private LinearLayout topBar, bottomBar;
    private ImageView playBtn, volBtn, fsBtn, settingsBtn;
    private boolean muted = false;
    private TextView timeView, speedBtn, qualBtn, audioBtn, subBtn, zoomBtn, hdBadge, copyUrlBtn, hud, unlockPill;
    private android.view.ScaleGestureDetector scaleDetector;
    private float zoomScale = 1.0f;
    private int resizeModeIdx = 0;
    private Runnable onCopyStreamUrl;
    private TextView leftFlash, rightFlash;
    private SeekBar seek;

    private boolean playing, ended, locked, shown = true, userSeeking, longPress;
    private float pos, dur;
    private int speedIdx = 3, fitMode = 0, ytQualityIdx = 0;
    private int exoQualityHeight = 0;  // 0 = automatic
    private String[] streamQualLabels;
    private String[] streamQualSubtitles;
    private String[] streamQualShort;
    private int streamQualIdx = 0;
    private java.util.function.IntConsumer onStreamQualityPick;

    // drag state
    private int mode = NONE;
    private float downX, downY, seekBase, seekTarget, levelBase;

    private final Runnable autoHide;
    private final Runnable hideHud;
    private final Runnable hideUnlock;

    public YtControls(Activity a, YouTubePlayerView player, String title, Host host) {
        this(a, player, null, null, title, false, host);
    }

    public YtControls(Activity a, ExoPlayer player, PlayerView view, String title, Host host) {
        this(a, null, player, view, title, false, host);
    }

    public YtControls(Activity a, ExoPlayer player, PlayerView view, String title, boolean simpleStyle, Host host) {
        this(a, null, player, view, title, simpleStyle, host);
    }

    private YtControls(Activity a, YouTubePlayerView youtube, ExoPlayer media, PlayerView view,
                       String title, boolean simpleStyle, Host host) {
        super(a);
        this.act = a;
        this.yt = youtube;
        this.exo = media;
        this.exoView = view;
        this.host = host;
        this.simpleStyle = simpleStyle && (media != null);
        this.audio = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
        this.maxVol = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        this.slop = ViewConfiguration.get(a).getScaledTouchSlop();

        autoHide = () -> { if (playing && !userSeeking) hideControls(); };
        hideHud = () -> hud.animate().alpha(0f).setDuration(140).withLayer()
                .withEndAction(() -> hud.setVisibility(View.GONE)).start();
        hideUnlock = () -> unlockPill.animate().alpha(0f).setDuration(160).withLayer()
                .withEndAction(() -> unlockPill.setVisibility(View.GONE)).start();

        buildUi(title == null ? "" : title);
        scaleDetector = new android.view.ScaleGestureDetector(a, new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(android.view.ScaleGestureDetector d) {
                if (locked || exoView == null) return false;
                zoomScale = Math.max(1.0f, Math.min(2.5f, zoomScale * d.getScaleFactor()));
                if (zoomScale <= 1.03f) {
                    zoomScale = 1.0f;
                    exoView.setScaleX(1f);
                    exoView.setScaleY(1f);
                    if (zoomBtn != null) { zoomBtn.setText("Fit"); stylePill(zoomBtn, false); }
                    showHud("Zoom: Fit (100%)", 900);
                } else {
                    exoView.setScaleX(zoomScale);
                    exoView.setScaleY(zoomScale);
                    int pct = Math.round(zoomScale * 100f);
                    if (zoomBtn != null) { zoomBtn.setText(pct + "%"); stylePill(zoomBtn, true); }
                    showHud("Zoom " + pct + "%", 900);
                }
                return true;
            }
        });
        gd = new GestureDetector(a, new Gesture());

        if (yt != null) {
            yt.addListener(new YouTubePlayerListener() {
                @Override public void onPlaying(String videoId) { onMediaPlaying(); }
                @Override public void onPaused(String videoId) { onMediaPaused(); }
                @Override public void onEnded(String videoId) { onMediaEnded(); }
                @Override public void onTimeUpdate(float currentTime, float duration) {
                    pos = currentTime; dur = duration;
                    if (!userSeeking && mode != SEEK) updateSeek();
                }
            });
        } else if (exo != null) {
            exo.addListener(new Player.Listener() {
                @Override public void onIsPlayingChanged(boolean isPlaying) {
                    if (isPlaying) onMediaPlaying(); else onMediaPaused();
                    syncExoTime();
                }
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_ENDED) onMediaEnded();
                    else if (state == Player.STATE_READY) updatePlayIcon();
                    syncExoTime();
                }
                @Override public void onTimelineChanged(androidx.media3.common.Timeline timeline, int reason) {
                    syncExoTime();
                }
                @Override public void onPositionDiscontinuity(Player.PositionInfo oldPos, Player.PositionInfo newPos, int reason) {
                    syncExoTime();
                }
                @Override public void onTracksChanged(Tracks tracks) {
                    refreshExoQualityButton();
                }
            });
            h.post(exoTicker);
        }
    }

    /** Connects Player 2's backend-extracted multi-quality streams to the Material 3 quality picker. */
    public void setStreamQualities(String[] labels, String[] subtitles, String[] shortLabels, int selectedIdx, java.util.function.IntConsumer onPick) {
        this.streamQualLabels = labels;
        this.streamQualSubtitles = subtitles;
        this.streamQualShort = shortLabels;
        this.streamQualIdx = selectedIdx;
        this.onStreamQualityPick = onPick;
        if (qualBtn != null && shortLabels != null && selectedIdx >= 0 && selectedIdx < shortLabels.length) {
            qualBtn.setText(shortLabels[selectedIdx]);
            stylePill(qualBtn, true);
        }
        if (hdBadge != null) {
            hdBadge.setVisibility(shortLabels != null && shortLabels.length > 0 ? View.VISIBLE : View.GONE);
        }
    }

    private void onMediaPlaying() {
        playing = true; ended = false; updatePlayIcon(); scheduleHide();
    }
    private void onMediaPaused() {
        playing = false; updatePlayIcon(); if (!locked) showControls();
    }
    private void onMediaEnded() {
        playing = false; ended = true; updatePlayIcon(); if (!locked) showControls();
        if (onEnded != null) onEnded.run();
    }

    private Runnable onEnded;
    public void setOnEnded(Runnable r) { onEnded = r; }

    private ImageView prevBtn, nextBtn, playlistBtn;
    private Runnable onPlaylist;

    public void setOnPlaylist(Runnable r) { onPlaylist = r; updatePlaylistBtn(); }

    public void setOnCopyStreamUrl(Runnable r) {
        onCopyStreamUrl = r;
        if (copyUrlBtn != null) copyUrlBtn.setVisibility(r != null ? View.VISIBLE : View.GONE);
    }

    /** Called by PlayerActivity whenever portrait/landscape changes so playlist button stays strictly landscape-only. */
    public void refreshOrientation() { updatePlaylistBtn(); }

    private void updatePlaylistBtn() {
        if (playlistBtn != null) playlistBtn.setVisibility(onPlaylist != null && host.isFullscreen() ? View.VISIBLE : View.GONE);
    }

    private Runnable onPrev, onNext;

    public void setNeighbours(boolean hasPrev, boolean hasNext, Runnable prev, Runnable next) {
        onPrev = prev;
        onNext = next;
        if (!simpleStyle) {
            if (prevBtn != null) prevBtn.setVisibility(hasPrev ? View.VISIBLE : View.INVISIBLE);
            if (nextBtn != null) nextBtn.setVisibility(hasNext ? View.VISIBLE : View.INVISIBLE);
        }
    }

    public float currentSeconds() { return pos; }
    public float durationSeconds() { return dur; }
    public void seekToSeconds(float t) {
        mediaSeek(t);
        pos = t;
        updateSeek();
    }

    private final androidx.media3.common.Timeline.Window timelineWindow = new androidx.media3.common.Timeline.Window();
    private long lastExoRawMs = -1L;
    private long liveClockMs = 0L;
    private long lastTickWallMs = 0L;

    private void resetLiveClock(long targetMs) {
        liveClockMs = Math.max(0L, targetMs);
        lastExoRawMs = exo != null ? Math.max(0L, exo.getCurrentPosition()) : liveClockMs;
        lastTickWallMs = android.os.SystemClock.elapsedRealtime();
    }

    private void syncExoTime() {
        if (exo == null) return;
        long nowWall = android.os.SystemClock.elapsedRealtime();
        long rawMs = Math.max(0L, exo.getCurrentPosition());
        long d = exo.getDuration();
        if (d == C.TIME_UNSET || d <= 0L) {
            androidx.media3.common.Timeline tl = exo.getCurrentTimeline();
            int winIdx = exo.getCurrentMediaItemIndex();
            if (!tl.isEmpty() && winIdx >= 0 && winIdx < tl.getWindowCount()) {
                long wd = tl.getWindow(winIdx, timelineWindow).getDurationMs();
                if (wd != C.TIME_UNSET && wd > 0L) d = wd;
            }
        }
        boolean activelyPlaying = exo.isPlaying() || (exo.getPlayWhenReady() && exo.getPlaybackState() == Player.STATE_READY);
        if (lastExoRawMs < 0L) {
            liveClockMs = rawMs;
        } else if (rawMs != lastExoRawMs) {
            // ExoPlayer's native position moved: trust it directly
            liveClockMs = rawMs;
        } else if (activelyPlaying && lastTickWallMs > 0L) {
            // Broken/PTS-frozen HLS stream fallback: keep live clock advancing with playback speed
            long dt = Math.max(0L, Math.min(2000L, nowWall - lastTickWallMs));
            float spd = exo.getPlaybackParameters() != null ? exo.getPlaybackParameters().speed : 1f;
            liveClockMs += (long) (dt * Math.max(0.25f, spd));
            if (d != C.TIME_UNSET && d > 0L && liveClockMs > d) liveClockMs = d;
        }
        lastExoRawMs = rawMs;
        lastTickWallMs = nowWall;

        long curMs = Math.max(0L, liveClockMs);
        long bufMs = Math.max(curMs, exo.getBufferedPosition());
        // For HLS streams that don't expose #EXT-X-ENDLIST upfront, use buffered/current ceiling so seekbar & clock always move
        long effectiveDur = (d != C.TIME_UNSET && d > 0L) ? d : (bufMs > 0L ? bufMs : 0L);
        pos = curMs / 1000f;
        dur = effectiveDur > 0L ? effectiveDur / 1000f : 0f;
        if (!userSeeking && mode != SEEK) {
            updateSeek();
            if (effectiveDur > 0L) {
                seek.setSecondaryProgress((int) (clamp((float) bufMs / effectiveDur, 0f, 1f) * 1000));
            }
        }
    }

    private final Runnable exoTicker = new Runnable() {
        @Override public void run() {
            if (exo == null) return;
            syncExoTime();
            h.postDelayed(this, 250);
        }
    };


    private void mediaSeek(float seconds) {
        if (yt != null) yt.seekTo(seconds);
        else if (exo != null) {
            long targetMs = Math.max(0L, (long) (seconds * 1000f));
            exo.seekTo(targetMs);
            resetLiveClock(targetMs);
        }
    }
    private void mediaPlay() { if (yt != null) yt.play(); else if (exo != null) exo.play(); }
    private void mediaPause() { if (yt != null) yt.pause(); else if (exo != null) exo.pause(); }
    private void mediaSpeed(float speed) {
        if (yt != null) yt.setSpeed(speed);
        else if (exo != null) exo.setPlaybackParameters(new PlaybackParameters(speed));
    }

    // ------------------------------------------------------------------ UI helpers

    private int dp(float v) { return UI.dp(getContext(), v); }

    private Typeface titleFont() {
        try {
            Typeface tf = ResourcesCompat.getFont(getContext(), R.font.inter_display_bold);
            if (tf != null) return tf;
        } catch (Exception ignored) {}
        return UI.font(getContext(), 2);
    }

    private TextView txt(String s, float sp) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(sp);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(UI.font(getContext(), 1));
        return t;
    }

    /** Subtle frosted glass top/bottom icon button (YouTube official feel). */
    private ImageView iconGhost(int res, int iconDp, int sizeDp) {
        ImageView v = new ImageView(getContext());
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setImageDrawable(UI.icon(getContext(), res, iconDp, Color.WHITE));
        v.setBackground(UI.box(0x40141214, dp(sizeDp), 0x24FFFFFF, dp(1)));
        v.setForeground(UI.rippleOver(getContext(), dp(sizeDp)));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        Motion.press(v);
        return v;
    }

    /** Frosted dark-glass transport circle (play, prev, next). */
    private ImageView iconRound(int res, int iconDp, int sizeDp, boolean heroRedRing) {
        ImageView v = new ImageView(getContext());
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setImageDrawable(UI.icon(getContext(), res, iconDp, Color.WHITE));
        int bg = heroRedRing ? 0xCC161214 : DARK_GLASS;
        int stroke = heroRedRing ? 0xCCE53950 : 0x33FFFFFF;
        v.setBackground(UI.box(bg, dp(sizeDp), stroke, heroRedRing ? dp(1.5f) : dp(1)));
        v.setForeground(UI.rippleOver(getContext(), dp(sizeDp)));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        Motion.press(v);
        return v;
    }

    /** 10-second jump circle with frosted glass border. */
    private FrameLayout skipButton(boolean forward) {
        FrameLayout f = new FrameLayout(getContext());
        f.setBackground(UI.box(DARK_GLASS, dp(46), 0x30FFFFFF, dp(1)));
        f.setForeground(UI.rippleOver(getContext(), dp(46)));
        ImageView ic = new ImageView(getContext());
        ic.setScaleType(ImageView.ScaleType.CENTER);
        ic.setImageDrawable(UI.icon(getContext(), forward ? R.drawable.ic_forward : R.drawable.ic_rewind, 26, Color.WHITE));
        f.addView(ic, new FrameLayout.LayoutParams(-1, -1));
        TextView n = txt("10", 9);
        f.addView(n, new FrameLayout.LayoutParams(-1, -1));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
        Motion.press(f);
        return f;
    }

    /** Material 3 dark frosted obsidian pill (always crisp over video). */
    private void stylePill(TextView t, boolean accent) {
        int bg = accent ? RED_GLASS : 0xC4161314;
        int stroke = accent ? RED : 0x38FFFFFF;
        t.setBackground(UI.box(bg, dp(16), stroke, dp(1)));
        t.setForeground(UI.rippleOver(getContext(), dp(16)));
        t.setTextColor(accent ? 0xFFFFD9DC : Color.WHITE);
    }

    private TextView pillLabel(String text, int minWidthDp) {
        TextView t = txt(text, 11.5f);
        t.setPadding(dp(10), 0, dp(10), 0);
        stylePill(t, false);
        t.setMinWidth(dp(minWidthDp));
        Motion.press(t);
        return t;
    }

    private void buildUi(String title) {
        Context c = getContext();

        // Double-tap seek flash overlays (left & right, just like official YouTube)
        leftFlash = txt("\u00AB  10s", 14);
        leftFlash.setBackground(UI.box(0x88161314, dp(48), 0x45E53950, dp(1)));
        leftFlash.setPadding(dp(18), dp(12), dp(18), dp(12));
        leftFlash.setVisibility(View.GONE);
        FrameLayout.LayoutParams lfp = new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL);
        lfp.leftMargin = dp(28);
        addView(leftFlash, lfp);

        rightFlash = txt("10s  \u00BB", 14);
        rightFlash.setBackground(UI.box(0x88161314, dp(48), 0x45E53950, dp(1)));
        rightFlash.setPadding(dp(18), dp(12), dp(18), dp(12));
        rightFlash.setVisibility(View.GONE);
        FrameLayout.LayoutParams rfp = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        rfp.rightMargin = dp(28);
        addView(rightFlash, rfp);

        controls = new FrameLayout(c);

        boolean simpleP2 = this.simpleStyle;

        // Smooth cinema gradients (top + bottom)
        View topGrad = new View(c);
        topGrad.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xC4000000, 0x40000000, 0x00000000}));
        if (simpleP2) topGrad.setVisibility(View.GONE);
        controls.addView(topGrad, new FrameLayout.LayoutParams(-1, dp(76), Gravity.TOP));

        View botGrad = new View(c);
        botGrad.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xC8000000, 0x45000000, 0x00000000}));
        controls.addView(botGrad, new FrameLayout.LayoutParams(-1, dp(96), Gravity.BOTTOM));

        // ---- TOP BAR (Official YouTube layout: Back + Title + HD Badge + Playlist + Settings Gear) ----
        topBar = new LinearLayout(c);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(10), dp(8), dp(10), dp(4));

        ImageView back = iconGhost(R.drawable.ic_back, 20, 38);
        back.setOnClickListener(v -> host.onBack());
        topBar.addView(back);

        TextView ttl = txt(title, 14.5f);
        ttl.setTypeface(titleFont());
        ttl.setSingleLine(true);
        ttl.setEllipsize(TextUtils.TruncateAt.END);
        ttl.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams ttlLp = new LinearLayout.LayoutParams(0, -2, 1f);
        ttlLp.leftMargin = dp(10);
        ttlLp.rightMargin = dp(8);
        topBar.addView(ttl, ttlLp);

        copyUrlBtn = pillLabel("Copy URL", 68);
        copyUrlBtn.setVisibility(View.GONE);
        copyUrlBtn.setOnClickListener(v -> { if (onCopyStreamUrl != null) onCopyStreamUrl.run(); scheduleHide(); });
        LinearLayout.LayoutParams cuLp = new LinearLayout.LayoutParams(-2, dp(28));
        cuLp.rightMargin = dp(8);
        topBar.addView(copyUrlBtn, cuLp);

        hdBadge = txt("HD", 10);
        hdBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        hdBadge.setBackground(UI.box(RED_GLASS, dp(8), RED, dp(1)));
        hdBadge.setTextColor(0xFFFFD9DC);
        hdBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams hbLp = new LinearLayout.LayoutParams(-2, -2);
        hbLp.rightMargin = dp(8);
        topBar.addView(hdBadge, hbLp);

        playlistBtn = iconGhost(R.drawable.ic_playlist, 20, 38);
        playlistBtn.setOnClickListener(v -> { if (onPlaylist != null) onPlaylist.run(); });
        playlistBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams plLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        plLp.rightMargin = dp(8);
        topBar.addView(playlistBtn, plLp);

        settingsBtn = iconGhost(R.drawable.ic_settings, 20, 38);
        settingsBtn.setOnClickListener(v -> {
            v.animate().rotationBy(60f).setDuration(240).setInterpolator(Motion.SMOOTH).withLayer().start();
            showSettingsSheet();
        });
        topBar.addView(settingsBtn);

        if (simpleP2) topBar.setVisibility(View.GONE);
        controls.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // ---- CENTER TRANSPORT ROW (Prev, -10s, Hero Play/Pause, +10s, Next) ----
        LinearLayout center = new LinearLayout(c);
        center.setOrientation(LinearLayout.HORIZONTAL);
        center.setGravity(Gravity.CENTER);

        prevBtn = iconRound(R.drawable.ic_skip_prev, 20, 40, false);
        prevBtn.setOnClickListener(v -> { if (onPrev != null) onPrev.run(); });
        prevBtn.setVisibility(View.INVISIBLE);

        FrameLayout b10 = skipButton(false);
        b10.setOnClickListener(v -> { skip(-10); scheduleHide(); });

        if (simpleP2) {
            playBtn = new ImageView(c);
            playBtn.setScaleType(ImageView.ScaleType.CENTER);
            playBtn.setImageDrawable(UI.icon(c, R.drawable.ic_play, 30, Color.BLACK));
            playBtn.setBackground(UI.box(0xF2FFFFFF, dp(64), 0, 0));
            playBtn.setForeground(UI.rippleOver(c, dp(64)));
            playBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(64), dp(64)));
            Motion.press(playBtn);
        } else {
            playBtn = iconRound(R.drawable.ic_play, 30, 62, true);
        }
        playBtn.setOnClickListener(v -> { togglePlay(); scheduleHide(); });

        FrameLayout f10 = skipButton(true);
        f10.setOnClickListener(v -> { skip(10); scheduleHide(); });

        nextBtn = iconRound(R.drawable.ic_skip_next, 20, 40, false);
        nextBtn.setOnClickListener(v -> { if (onNext != null) onNext.run(); });
        nextBtn.setVisibility(View.INVISIBLE);

        if (simpleP2) {
            prevBtn.setVisibility(View.GONE);
            nextBtn.setVisibility(View.GONE);
            center.addView(playBtn, new LinearLayout.LayoutParams(dp(64), dp(64)));
        } else {
            LinearLayout.LayoutParams mPrev = new LinearLayout.LayoutParams(dp(40), dp(40));
            mPrev.rightMargin = dp(12);
            center.addView(prevBtn, mPrev);

            LinearLayout.LayoutParams mSkipL = new LinearLayout.LayoutParams(dp(46), dp(46));
            mSkipL.rightMargin = dp(18);
            center.addView(b10, mSkipL);

            center.addView(playBtn, new LinearLayout.LayoutParams(dp(62), dp(62)));

            LinearLayout.LayoutParams mSkipR = new LinearLayout.LayoutParams(dp(46), dp(46));
            mSkipR.leftMargin = dp(18);
            center.addView(f10, mSkipR);

            LinearLayout.LayoutParams mNext = new LinearLayout.LayoutParams(dp(40), dp(40));
            mNext.leftMargin = dp(12);
            center.addView(nextBtn, mNext);
        }

        controls.addView(center, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // ---- BOTTOM BAR (Clean minimal HTML5-style controls for Player 2; classic YouTube for Player 1) ----
        bottomBar = new LinearLayout(c);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(dp(14), 0, dp(14), dp(8));

        LinearLayout infoRow = new LinearLayout(c);
        infoRow.setOrientation(LinearLayout.HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);

        timeView = txt("0:00 / --:--", simpleP2 ? 14f : 12f);
        timeView.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        infoRow.addView(timeView, new LinearLayout.LayoutParams(0, -2, 1f));

        speedBtn = pillLabel("1x", 40);
        speedBtn.setOnClickListener(v -> showSpeedMenu());
        qualBtn = pillLabel("Auto", 48);
        qualBtn.setOnClickListener(v -> showQualityMenu());
        audioBtn = pillLabel("Audio", 48);
        audioBtn.setVisibility(View.GONE);
        audioBtn.setOnClickListener(v -> showAudioMenu());
        subBtn = pillLabel("CC", 36);
        subBtn.setVisibility(View.GONE);
        subBtn.setOnClickListener(v -> showSubtitleMenu());
        zoomBtn = pillLabel("Fit", 38);
        zoomBtn.setVisibility(exo != null ? View.VISIBLE : View.GONE);
        zoomBtn.setOnClickListener(v -> cycleZoomMode());

        if (simpleP2) {
            volBtn = new ImageView(c);
            volBtn.setScaleType(ImageView.ScaleType.CENTER);
            volBtn.setImageDrawable(UI.icon(c, R.drawable.ic_volume, 22, Color.WHITE));
            volBtn.setForeground(UI.rippleOver(c, dp(20)));
            volBtn.setOnClickListener(v -> {
                muted = !muted;
                if (exo != null) exo.setVolume(muted ? 0f : 1f);
                volBtn.setAlpha(muted ? 0.42f : 1f);
                scheduleHide();
            });
            Motion.press(volBtn);
            LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(dp(38), dp(38));
            vLp.rightMargin = dp(8);
            infoRow.addView(volBtn, vLp);

            fsBtn = new ImageView(c);
            fsBtn.setScaleType(ImageView.ScaleType.CENTER);
            fsBtn.setImageDrawable(UI.icon(c, R.drawable.ic_fullscreen, 22, Color.WHITE));
            fsBtn.setForeground(UI.rippleOver(c, dp(20)));
            fsBtn.setOnClickListener(v -> { host.toggleFullscreen(); scheduleHide(); });
            Motion.press(fsBtn);
            infoRow.addView(fsBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));
        } else {
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(-2, dp(26));
            spLp.rightMargin = dp(6);
            infoRow.addView(speedBtn, spLp);

            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-2, dp(26));
            aLp.rightMargin = dp(6);
            infoRow.addView(audioBtn, aLp);

            LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(-2, dp(26));
            ccLp.rightMargin = dp(6);
            infoRow.addView(subBtn, ccLp);

            LinearLayout.LayoutParams zLp = new LinearLayout.LayoutParams(-2, dp(26));
            zLp.rightMargin = dp(6);
            infoRow.addView(zoomBtn, zLp);

            LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(-2, dp(26));
            qLp.rightMargin = dp(6);
            infoRow.addView(qualBtn, qLp);

            fsBtn = iconGhost(R.drawable.ic_fullscreen, 19, 34);
            fsBtn.setOnClickListener(v -> { host.toggleFullscreen(); scheduleHide(); });
            infoRow.addView(fsBtn);
        }

        bottomBar.addView(infoRow, new LinearLayout.LayoutParams(-1, -2));

        seek = new SeekBar(c);
        seek.setMax(1000);
        seek.setPadding(dp(4), dp(6), dp(4), dp(6));
        int barCol = simpleP2 ? Color.WHITE : RED;
        seek.setProgressTintList(ColorStateList.valueOf(barCol));
        seek.setThumbTintList(ColorStateList.valueOf(barCol));
        seek.setSecondaryProgressTintList(ColorStateList.valueOf(0x77FFFFFF));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x4DFFFFFF));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser && dur > 0) {
                    float preview = p / 1000f * dur;
                    setTimeText(preview, dur);
                    showHud(fmt(preview) + " / " + fmt(dur), 0);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {
                userSeeking = true;
                h.removeCallbacks(autoHide);
            }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (dur > 0) {
                    float t = sb.getProgress() / 1000f * dur;
                    mediaSeek(t);
                    pos = t;
                    updateSeek();
                }
                h.removeCallbacks(hideHud);
                h.postDelayed(hideHud, 300);
                scheduleHide();
            }
        });
        LinearLayout.LayoutParams skLp = new LinearLayout.LayoutParams(-1, dp(26));
        skLp.topMargin = dp(2);
        bottomBar.addView(seek, skLp);
        controls.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        addView(controls, new FrameLayout.LayoutParams(-1, -1));

        // Official YouTube-style Lock Screen unlock pill (bottom-center)
        unlockPill = txt("Screen locked • Tap to unlock", 12.5f);
        unlockPill.setPadding(dp(16), dp(9), dp(16), dp(9));
        unlockPill.setBackground(UI.box(0xD9161314, dp(22), RED, dp(1.2f)));
        unlockPill.setForeground(UI.rippleOver(c, dp(22)));
        UI.withIcon(unlockPill, R.drawable.ic_unlock, 16);
        unlockPill.setVisibility(View.GONE);
        unlockPill.setOnClickListener(v -> unlock());
        Motion.press(unlockPill);
        FrameLayout.LayoutParams up = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        up.bottomMargin = dp(20);
        addView(unlockPill, up);

        // Top frosted-glass HUD pill for 2x speed, brightness, volume, seek preview
        hud = txt("", 13.5f);
        hud.setPadding(dp(16), dp(8), dp(16), dp(8));
        hud.setBackground(UI.box(0xDF161314, dp(20), 0x80E53950, dp(1)));
        hud.setVisibility(View.GONE);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hp.topMargin = dp(18);
        addView(hud, hp);
    }

    // ------------------------------------------------------------------ gestures

    private class Gesture extends GestureDetector.SimpleOnGestureListener {
        @Override public boolean onDown(MotionEvent e) { return true; }

        @Override public boolean onSingleTapConfirmed(MotionEvent e) {
            if (locked) showUnlock();
            else if (shown) hideControls();
            else showControls();
            return true;
        }

        @Override public boolean onDoubleTap(MotionEvent e) {
            if (locked) return true;
            float x = e.getX() / Math.max(1, getWidth());
            if (x < 0.4f) { skip(-10); flashSeek(false); }
            else if (x > 0.6f) { skip(10); flashSeek(true); }
            else togglePlay();
            return true;
        }

        @Override public void onLongPress(MotionEvent e) {
            if (locked || mode != NONE) return;
            longPress = true;
            mediaSpeed(2f);
            showHud("2x Speed  \u25B6\u25B6", 0);
        }
    }

    private void flashSeek(boolean forward) {
        TextView v = forward ? rightFlash : leftFlash;
        v.animate().cancel();
        v.setAlpha(0f);
        v.setScaleX(0.9f);
        v.setScaleY(0.9f);
        v.setVisibility(View.VISIBLE);
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140).withLayer()
                .withEndAction(() -> v.animate().alpha(0f).setStartDelay(220).setDuration(220).withLayer()
                        .withEndAction(() -> v.setVisibility(View.GONE)).start())
                .start();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (scaleDetector != null && e.getPointerCount() >= 2) {
            scaleDetector.onTouchEvent(e);
            return true;
        }
        gd.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                mode = NONE;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!locked && !longPress) drag(e);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                endGesture();
                break;
            default:
                break;
        }
        return true;
    }

    private void drag(MotionEvent e) {
        float dx = e.getX() - downX, dy = e.getY() - downY;
        if (mode == NONE) {
            if (Math.abs(dx) < slop * 2 && Math.abs(dy) < slop * 2) return;
            if (Math.abs(dx) > Math.abs(dy)) {
                if (dur <= 0) return;
                mode = SEEK;
                seekBase = pos;
                seekTarget = pos;
            } else if (downX < getWidth() / 2f) {
                mode = BRIGHT;
                levelBase = getBrightness();
            } else {
                mode = VOL;
                levelBase = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) maxVol;
            }
        }
        float range = Math.max(1, getHeight() * 0.8f);
        switch (mode) {
            case SEEK:
                seekTarget = clamp(seekBase + dx / Math.max(1, getWidth()) * 120f, 0f, dur);
                float diff = seekTarget - seekBase;
                showHud(fmt(seekTarget) + " / " + fmt(dur) + "  (" + (diff >= 0 ? "+" : "-")
                        + Math.abs((int) diff) + "s)", 0);
                break;
            case BRIGHT: {
                float v = clamp(levelBase - dy / range, 0.02f, 1f);
                setBrightness(v);
                showHud("Brightness " + Math.round(v * 100) + "%", 0);
                break;
            }
            case VOL: {
                float v = clamp(levelBase - dy / range, 0f, 1f);
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(v * maxVol), 0);
                showHud("Volume " + Math.round(v * 100) + "%", 0);
                break;
            }
            default:
                break;
        }
    }

    private void endGesture() {
        if (mode == SEEK) {
            mediaSeek(seekTarget);
            pos = seekTarget;
            updateSeek();
        }
        if (longPress) {
            longPress = false;
            mediaSpeed(SPEEDS[speedIdx]);
        }
        if (hud.getVisibility() == View.VISIBLE) {
            h.removeCallbacks(hideHud);
            h.postDelayed(hideHud, 450);
        }
        mode = NONE;
    }

    // ------------------------------------------------------------------ actions & YouTube Settings Sheet

    private void togglePlay() {
        if (ended) {
            ended = false;
            playing = true;
            mediaSeek(0);
            mediaPlay();
        } else if (playing) {
            playing = false;
            mediaPause();
        } else {
            playing = true;
            mediaPlay();
        }
        updatePlayIcon();
    }

    private void skip(int sec) {
        if (exo != null) syncExoTime();
        float t = pos + sec;
        t = dur > 0 ? clamp(t, 0f, dur) : Math.max(0f, t);
        if (yt != null) yt.seekBy(sec);
        else mediaSeek(t);
        pos = t;
        updateSeek();
        showHud(sec > 0 ? "+" + sec + "s" : sec + "s", 600);
    }

    private void applySpeed(float sp) {
        for (int i = 0; i < SPEEDS.length; i++) if (SPEEDS[i] == sp) speedIdx = i;
        mediaSpeed(sp);
        speedBtn.setText(speedLabel(sp));
        stylePill(speedBtn, sp != 1f);
        showHud("Speed " + speedLabel(sp), 700);
    }

    private String currentQualitySummary() {
        if (streamQualLabels != null && streamQualIdx >= 0 && streamQualIdx < streamQualLabels.length) {
            return streamQualLabels[streamQualIdx];
        }
        if (yt != null) return YT_QUALITY[ytQualityIdx];
        return exoQualityHeight > 0 ? (exoQualityHeight + "p") : "Auto";
    }

    private String currentSpeedSummary() {
        float sp = SPEEDS[speedIdx];
        return sp == 1f ? "Normal (1x)" : speedLabel(sp);
    }

    /** Official YouTube-style Settings Menu (Quality, Speed, Screen Fit, Lock Screen). */
    private void showSettingsSheet() {
        h.removeCallbacks(autoHide);
        String[] items = {"Quality", "Playback speed", "Screen fit", "Lock screen"};
        String[] subs = {
                currentQualitySummary(),
                currentSpeedSummary(),
                FIT_NAMES[fitMode] + " mode",
                "Disable touch controls while watching"
        };
        GlassDialog.menu(act, "Player Settings", items, subs, -1, idx -> {
            if (idx == 0) showQualityMenu();
            else if (idx == 1) showSpeedMenu();
            else if (idx == 2) showFitMenu();
            else if (idx == 3) lock();
        });
    }

    private void showFitMenu() {
        h.removeCallbacks(autoHide);
        String[] subs = {
                "Original aspect ratio (no crop)",
                "Fill screen edge-to-edge",
                "Stretch to full display"
        };
        GlassDialog.menu(act, "Screen Fit", FIT_NAMES, subs, fitMode, i -> {
            applyFit(i);
            scheduleHide();
        });
    }

    private void applyFit(int modeIdx) {
        fitMode = modeIdx % FIT_NAMES.length;
        if (yt != null) yt.setFitMode(fitMode);
        else if (exoView != null) {
            int[] modes = {AspectRatioFrameLayout.RESIZE_MODE_FIT,
                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                    AspectRatioFrameLayout.RESIZE_MODE_FILL};
            exoView.setResizeMode(modes[fitMode]);
        }
        showHud("Screen: " + FIT_NAMES[fitMode], 700);
    }

    private void showSpeedMenu() {
        h.removeCallbacks(autoHide);
        int max = yt != null ? (int) (YT_MAX_SPEED * 100) : 400;
        List<Float> list = new ArrayList<>();
        for (float sp : SPEEDS) if ((int) (sp * 100) <= max) list.add(sp);
        String[] names = new String[list.size()];
        String[] subs = new String[list.size()];
        int checked = 0;
        for (int i = 0; i < names.length; i++) {
            float sp = list.get(i);
            names[i] = sp == 1f ? "Normal (1x)" : speedLabel(sp);
            subs[i] = sp < 1f ? "Slower playback" : sp == 1f ? "Default speed" : "Faster revision";
            if (sp == SPEEDS[speedIdx]) checked = i;
        }
        GlassDialog.menu(act, yt != null ? "Playback Speed (Max 2x)" : "Playback Speed", names, subs, checked, i -> {
            applySpeed(list.get(i));
            scheduleHide();
        });
    }

    private int collectExoQualities(
            List<Integer> heights,
            List<String> labels,
            List<String> subs,
            List<TrackSelectionOverride> overrides) {
        if (exo == null) return 0;
        java.util.Map<Integer, Integer> bestBitrateByH = new java.util.HashMap<>();
        java.util.Map<Integer, TrackSelectionOverride> overrideByH = new java.util.HashMap<>();
        List<int[]> bitrateOnly = new ArrayList<>(); // [bitrate, groupIdx, trackIdx]
        List<Tracks.Group> groups = exo.getCurrentTracks().getGroups();

        for (int gIdx = 0; gIdx < groups.size(); gIdx++) {
            Tracks.Group g = groups.get(gIdx);
            if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                Format f = g.getTrackFormat(i);
                int br = Math.max(0, f.bitrate);
                if (f.height > 0) {
                    Integer prevBr = bestBitrateByH.get(f.height);
                    if (prevBr == null || br > prevBr) {
                        bestBitrateByH.put(f.height, br);
                        overrideByH.put(f.height, new TrackSelectionOverride(g.getMediaTrackGroup(), i));
                    }
                } else if (br > 0) {
                    bitrateOnly.add(new int[]{br, gIdx, i});
                }
            }
        }

        if (!bestBitrateByH.isEmpty()) {
            List<Integer> sortedH = new ArrayList<>(bestBitrateByH.keySet());
            java.util.Collections.sort(sortedH, java.util.Collections.reverseOrder());
            for (int ht : sortedH) {
                heights.add(ht);
                String tag = ht >= 2160 ? " • 4K" : ht >= 1440 ? " • 2K" : ht >= 1080 ? " • Full HD" : ht >= 720 ? " • HD" : "";
                labels.add(ht + "p" + tag);
                int br = bestBitrateByH.get(ht) != null ? bestBitrateByH.get(ht) : 0;
                if (br >= 1_000_000) {
                    subs.add(String.format(Locale.US, "HLS • %.1f Mbps", br / 1_000_000.0));
                } else if (br >= 1000) {
                    subs.add("HLS • " + (br / 1000) + " kbps");
                } else {
                    subs.add("Fixed stream resolution");
                }
                overrides.add(overrideByH.get(ht));
            }
            return heights.size();
        }

        if (bitrateOnly.size() >= 2) {
            java.util.Collections.sort(bitrateOnly, (a, b) -> Integer.compare(b[0], a[0]));
            int rank = 1;
            for (int[] row : bitrateOnly) {
                int br = row[0];
                Tracks.Group g = groups.get(row[1]);
                heights.add(br);
                String lbl = br >= 1_000_000
                        ? String.format(Locale.US, "%.1f Mbps", br / 1_000_000.0)
                        : (br / 1000) + " kbps";
                labels.add("Quality " + rank + " (" + lbl + ")");
                subs.add("Adaptive HLS stream variant");
                overrides.add(new TrackSelectionOverride(g.getMediaTrackGroup(), row[2]));
                rank++;
            }
            return heights.size();
        }
        return 0;
    }

    private void refreshExoQualityButton() {
        refreshTrackButtons();
        if (exo == null || qualBtn == null) return;
        List<Integer> heights = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<String> subs = new ArrayList<>();
        List<TrackSelectionOverride> overrides = new ArrayList<>();
        int count = collectExoQualities(heights, labels, subs, overrides);
        boolean preferExo = count >= 2 && (streamQualLabels == null || streamQualLabels.length <= 1 || streamQualLabels.length < count);
        if (preferExo) {
            if (exoQualityHeight > 0 && exoQualityHeight <= 4320) {
                qualBtn.setText(exoQualityHeight + "p");
                stylePill(qualBtn, true);
            } else {
                qualBtn.setText("Auto");
                stylePill(qualBtn, false);
            }
            qualBtn.setVisibility(View.VISIBLE);
            if (hdBadge != null && !heights.isEmpty() && heights.get(0) >= 720 && heights.get(0) <= 4320) {
                hdBadge.setVisibility(View.VISIBLE);
            }
        }
    }

    private void showQualityMenu() {
        h.removeCallbacks(autoHide);
        if (exo != null) {
            final List<Integer> heights = new ArrayList<>();
            final List<String> exoLabels = new ArrayList<>();
            final List<String> exoSubs = new ArrayList<>();
            final List<TrackSelectionOverride> overrides = new ArrayList<>();
            int exoCount = collectExoQualities(heights, exoLabels, exoSubs, overrides);
            boolean useExoAdaptive = exoCount >= 2 && (
                    streamQualLabels == null
                    || streamQualLabels.length <= 1
                    || streamQualLabels.length < exoCount
            );
            if (useExoAdaptive) {
                String[] names = new String[exoCount + 1];
                String[] subs = new String[exoCount + 1];
                names[0] = "Auto";
                subs[0] = "Best quality for your connection";
                int checked = 0;
                for (int i = 0; i < exoCount; i++) {
                    names[i + 1] = exoLabels.get(i);
                    subs[i + 1] = exoSubs.get(i);
                    if (heights.get(i) == exoQualityHeight) checked = i + 1;
                }
                GlassDialog.menu(act, "Video Quality", names, subs, checked, i -> {
                    androidx.media3.common.TrackSelectionParameters.Builder b = exo.getTrackSelectionParameters().buildUpon();
                    if (i == 0) {
                        exoQualityHeight = 0;
                        b.clearOverridesOfType(C.TRACK_TYPE_VIDEO);
                        qualBtn.setText("Auto");
                        stylePill(qualBtn, false);
                        showHud("Quality Auto", 900);
                    } else {
                        exoQualityHeight = heights.get(i - 1);
                        b.setOverrideForType(overrides.get(i - 1));
                        String pillText = exoQualityHeight <= 4320 ? (exoQualityHeight + "p") : ("Q" + i);
                        qualBtn.setText(pillText);
                        stylePill(qualBtn, true);
                        showHud("Quality " + pillText, 900);
                    }
                    exo.setTrackSelectionParameters(b.build());
                    scheduleHide();
                });
                return;
            }
        }
        if (streamQualLabels != null && streamQualLabels.length > 0 && onStreamQualityPick != null) {
            GlassDialog.menu(act, "Video Quality", streamQualLabels, streamQualSubtitles, streamQualIdx, i -> {
                streamQualIdx = i;
                exoQualityHeight = 0;
                if (exo != null) {
                    exo.setTrackSelectionParameters(
                            exo.getTrackSelectionParameters().buildUpon()
                                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                                    .build());
                }
                String shortLbl = (streamQualShort != null && i < streamQualShort.length) ? streamQualShort[i] : streamQualLabels[i];
                qualBtn.setText(shortLbl);
                stylePill(qualBtn, true);
                showHud("Quality " + shortLbl, 1000);
                onStreamQualityPick.accept(i);
                scheduleHide();
            });
            return;
        }
        if (yt != null) {
            String[] ytSubs = {
                    "Adapts automatically to your connection",
                    "Ultra sharp Full HD",
                    "Crisp HD playback",
                    "Balanced quality & data",
                    "Data saver quality",
                    "Low bandwidth mode"
            };
            GlassDialog.menu(act, "Video Quality", YT_QUALITY, ytSubs, ytQualityIdx, i -> {
                ytQualityIdx = i;
                yt.setQuality(YT_QUALITY_KEY[i]);
                qualBtn.setText(YT_QUALITY[i]);
                stylePill(qualBtn, i > 0);
                showHud("Quality " + YT_QUALITY[i] + " (YouTube may adjust it)", 1400);
                scheduleHide();
            });
            return;
        }
        if (exo == null) return;
        final List<Integer> heights = new ArrayList<>();
        final List<String> exoLabels = new ArrayList<>();
        final List<String> exoSubs = new ArrayList<>();
        final List<TrackSelectionOverride> overrides = new ArrayList<>();
        collectExoQualities(heights, exoLabels, exoSubs, overrides);
        showHud(heights.isEmpty() ? "Quality is not available yet" : "Single quality (" + exoLabels.get(0) + ")", 1400);
        scheduleHide();
    }

    private static String niceLang(String raw, int fallbackIdx, String prefix) {
        if (raw == null || raw.trim().isEmpty() || "und".equalsIgnoreCase(raw.trim())) {
            return prefix + " " + (fallbackIdx + 1);
        }
        String code = raw.trim();
        try {
            java.util.Locale loc = java.util.Locale.forLanguageTag(code);
            String name = loc.getDisplayLanguage(java.util.Locale.ENGLISH);
            if (name != null && !name.isEmpty() && !name.equalsIgnoreCase("und")) return name;
        } catch (Exception ignored) {}
        return code.toUpperCase(java.util.Locale.US);
    }

    public void refreshTrackButtons() {
        if (exo == null) {
            if (audioBtn != null) audioBtn.setVisibility(View.GONE);
            if (subBtn != null) subBtn.setVisibility(View.GONE);
            return;
        }
        int audioCount = 0;
        int subCount = 0;
        boolean subSelected = false;
        Tracks tracks = exo.getCurrentTracks();
        if (tracks != null) {
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() == C.TRACK_TYPE_AUDIO) {
                    for (int i = 0; i < g.length; i++) if (g.isTrackSupported(i)) audioCount++;
                } else if (g.getType() == C.TRACK_TYPE_TEXT) {
                    for (int i = 0; i < g.length; i++) {
                        if (g.isTrackSupported(i)) {
                            subCount++;
                            if (g.isTrackSelected(i)) subSelected = true;
                        }
                    }
                }
            }
        }
        if (audioBtn != null) {
            audioBtn.setVisibility(audioCount > 1 ? View.VISIBLE : View.GONE);
            stylePill(audioBtn, audioCount > 1);
        }
        if (subBtn != null) {
            boolean subDisabled = exo.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
            subBtn.setVisibility(subCount > 0 ? View.VISIBLE : View.GONE);
            stylePill(subBtn, subCount > 0 && subSelected && !subDisabled);
            subBtn.setText((subCount > 0 && subSelected && !subDisabled) ? "CC ON" : "CC");
        }
    }

    private void showAudioMenu() {
        if (exo == null) return;
        List<String> labels = new ArrayList<>();
        List<String> subs = new ArrayList<>();
        List<TrackSelectionOverride> overrides = new ArrayList<>();
        int selected = 0;
        Tracks tracks = exo.getCurrentTracks();
        if (tracks != null) {
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
                for (int i = 0; i < g.length; i++) {
                    if (!g.isTrackSupported(i)) continue;
                    Format f = g.getTrackFormat(i);
                    String base = (f.label != null && !f.label.trim().isEmpty())
                            ? f.label.trim()
                            : niceLang(f.language, labels.size(), "Audio Track");
                    String ch = f.channelCount > 2 ? f.channelCount + "ch" : (f.channelCount == 2 ? "Stereo" : "Mono");
                    if (g.isTrackSelected(i)) selected = labels.size();
                    labels.add(base);
                    subs.add(f.language != null && !f.language.isEmpty() ? f.language.toUpperCase(java.util.Locale.US) + " • " + ch : ch);
                    overrides.add(new TrackSelectionOverride(g.getMediaTrackGroup(), java.util.Collections.singletonList(i)));
                }
            }
        }
        if (labels.isEmpty()) {
            showHud("No alternate audio tracks found", 1200);
            return;
        }
        GlassDialog.menu(act, "Audio Track (Dub)", labels.toArray(new String[0]), subs.toArray(new String[0]), selected, idx -> {
            exo.setTrackSelectionParameters(
                    exo.getTrackSelectionParameters().buildUpon()
                            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                            .addOverride(overrides.get(idx))
                            .build()
            );
            showHud("Audio: " + labels.get(idx), 1200);
            refreshTrackButtons();
            scheduleHide();
        });
    }

    private void showSubtitleMenu() {
        if (exo == null) return;
        List<String> labels = new ArrayList<>();
        List<String> subs = new ArrayList<>();
        List<TrackSelectionOverride> overrides = new ArrayList<>();
        labels.add("Off");
        subs.add("Hide subtitles");
        overrides.add(null);
        boolean subDisabled = exo.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
        int selected = 0;
        Tracks tracks = exo.getCurrentTracks();
        if (tracks != null) {
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() != C.TRACK_TYPE_TEXT) continue;
                for (int i = 0; i < g.length; i++) {
                    if (!g.isTrackSupported(i)) continue;
                    Format f = g.getTrackFormat(i);
                    String base = (f.label != null && !f.label.trim().isEmpty())
                            ? f.label.trim()
                            : niceLang(f.language, labels.size() - 1, "Subtitle");
                    if (!subDisabled && g.isTrackSelected(i)) selected = labels.size();
                    labels.add(base);
                    subs.add(f.language != null && !f.language.isEmpty() ? f.language.toUpperCase(java.util.Locale.US) + " • Embedded" : "Embedded track");
                    overrides.add(new TrackSelectionOverride(g.getMediaTrackGroup(), java.util.Collections.singletonList(i)));
                }
            }
        }
        if (labels.size() <= 1) {
            showHud("No embedded subtitles found", 1200);
            return;
        }
        GlassDialog.menu(act, "Subtitles / CC", labels.toArray(new String[0]), subs.toArray(new String[0]), selected, idx -> {
            if (idx == 0) {
                exo.setTrackSelectionParameters(
                        exo.getTrackSelectionParameters().buildUpon()
                                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                .build()
                );
                showHud("Subtitles Off", 1000);
            } else {
                exo.setTrackSelectionParameters(
                        exo.getTrackSelectionParameters().buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                .addOverride(overrides.get(idx))
                                .build()
                );
                showHud("Subtitle: " + labels.get(idx), 1200);
            }
            refreshTrackButtons();
            scheduleHide();
        });
    }

    private void cycleZoomMode() {
        if (exoView == null) return;
        zoomScale = 1.0f;
        exoView.setScaleX(1f);
        exoView.setScaleY(1f);
        resizeModeIdx = (resizeModeIdx + 1) % 3;
        if (resizeModeIdx == 0) {
            exoView.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
            if (zoomBtn != null) { zoomBtn.setText("Fit"); stylePill(zoomBtn, false); }
            showHud("Aspect: Fit", 900);
        } else if (resizeModeIdx == 1) {
            exoView.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
            if (zoomBtn != null) { zoomBtn.setText("Fill"); stylePill(zoomBtn, true); }
            showHud("Aspect: Fill (Crop)", 900);
        } else {
            exoView.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL);
            if (zoomBtn != null) { zoomBtn.setText("Stretch"); stylePill(zoomBtn, true); }
            showHud("Aspect: Stretch", 900);
        }
        scheduleHide();
    }

    private void lock() {
        locked = true;
        hideControls();
        showHud("Screen locked", 900);
        showUnlock();
    }

    private void unlock() {
        locked = false;
        h.removeCallbacks(hideUnlock);
        unlockPill.setVisibility(View.GONE);
        showHud("Screen unlocked", 700);
        showControls();
    }

    private void showUnlock() {
        unlockPill.animate().cancel();
        unlockPill.setAlpha(0f);
        unlockPill.setVisibility(View.VISIBLE);
        unlockPill.animate().alpha(1f).setDuration(160).withLayer().start();
        h.removeCallbacks(hideUnlock);
        h.postDelayed(hideUnlock, 2800);
    }

    private void showControls() {
        shown = true;
        if (exo != null) syncExoTime();
        updatePlaylistBtn();
        controls.animate().cancel();
        if (controls.getVisibility() != View.VISIBLE) {
            controls.setAlpha(0f);
            controls.setVisibility(View.VISIBLE);
            topBar.setTranslationY(-dp(6));
            bottomBar.setTranslationY(dp(6));
        }
        controls.animate().alpha(1f).setDuration(180).withLayer().start();
        topBar.animate().translationY(0f).setDuration(200).setInterpolator(Motion.SMOOTH).withLayer().start();
        bottomBar.animate().translationY(0f).setDuration(200).setInterpolator(Motion.SMOOTH).withLayer().start();
        scheduleHide();
    }

    private void hideControls() {
        shown = false;
        h.removeCallbacks(autoHide);
        controls.animate().cancel();
        topBar.animate().translationY(-dp(6)).setDuration(150).withLayer().start();
        bottomBar.animate().translationY(dp(6)).setDuration(150).withLayer().start();
        controls.animate().alpha(0f).setDuration(160).withLayer()
                .withEndAction(() -> { if (!shown) controls.setVisibility(View.GONE); }).start();
    }

    private void scheduleHide() {
        h.removeCallbacks(autoHide);
        if (shown && playing && !userSeeking) h.postDelayed(autoHide, HIDE_MS);
    }

    private void showHud(String text, long hideAfterMs) {
        hud.animate().cancel();
        hud.setText(text);
        if (hud.getVisibility() != View.VISIBLE) {
            hud.setAlpha(0f);
            hud.setVisibility(View.VISIBLE);
        }
        hud.animate().alpha(1f).setDuration(120).withLayer().start();
        h.removeCallbacks(hideHud);
        if (hideAfterMs > 0) h.postDelayed(hideHud, hideAfterMs);
    }

    // ------------------------------------------------------------------ state -> views

    private void updatePlayIcon() {
        int playIc = ended ? R.drawable.ic_replay : (playing ? R.drawable.ic_pause : R.drawable.ic_play);
        int iconTint = simpleStyle ? Color.BLACK : Color.WHITE;
        playBtn.setImageDrawable(UI.icon(getContext(), playIc, 30, iconTint));
    }

    private void setTimeText(float current, float total) {
        String cStr = fmt(current);
        String dStr = total > 0 ? fmt(total) : "--:--";
        SpannableString ss = new SpannableString(cStr + " / " + dStr);
        ss.setSpan(new ForegroundColorSpan(Color.WHITE), 0, cStr.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new ForegroundColorSpan(0x99FFFFFF), cStr.length(), ss.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        timeView.setText(ss);
    }

    private void updateSeek() {
        setTimeText(pos, dur);
        seek.setProgress(dur > 0 ? (int) (clamp(pos / dur, 0f, 1f) * 1000) : 0);
    }

    // ------------------------------------------------------------------ brightness

    private float getBrightness() {
        WindowManager.LayoutParams lp = act.getWindow().getAttributes();
        if (lp.screenBrightness >= 0) return lp.screenBrightness;
        try {
            return Settings.System.getInt(act.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f;
        } catch (Exception e) {
            return 0.5f;
        }
    }

    private void setBrightness(float v) {
        WindowManager.LayoutParams lp = act.getWindow().getAttributes();
        lp.screenBrightness = v;
        act.getWindow().setAttributes(lp);
    }

    // ------------------------------------------------------------------ helpers

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    private static String speedLabel(float s) {
        return (s == (int) s ? String.valueOf((int) s) : String.valueOf(s)) + "x";
    }

    private static String fmt(float seconds) {
        int t = Math.max(0, (int) seconds);
        int hh = t / 3600, mm = (t % 3600) / 60, ss = t % 60;
        return hh > 0 ? String.format(Locale.US, "%d:%02d:%02d", hh, mm, ss)
                : String.format(Locale.US, "%02d:%02d", mm, ss);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (exo != null) {
            h.removeCallbacks(exoTicker);
            h.post(exoTicker);
        }
    }

    @Override protected void onDetachedFromWindow() {
        h.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }
}
