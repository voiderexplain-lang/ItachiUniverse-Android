package com.itachi.universe;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Builds the lecture cards (thumbnail + Play / PDF / Download) and PDF cards, for any folder screen. */
public class LectureCards {
    private final BaseActivity a;
    private final Models.Subject subject;
    private final Models.UnitItem unit, batchDirect;

    public LectureCards(BaseActivity a, Models.Subject subject, Models.UnitItem unit, Models.UnitItem batchDirect) {
        this.a = a;
        this.subject = subject;
        this.unit = unit;
        this.batchDirect = batchDirect;
    }

    public void start() { Downloads.addListener(dlRefresh); }
    public void stop() { Downloads.removeListener(dlRefresh); }
    public void clear() { dlButtons.clear(); dlPanels.clear(); }

    private final Map<Integer, RingButton> dlButtons = new HashMap<>();
    private final Map<Integer, DownloadPanel> dlPanels = new HashMap<>();
    private final Runnable dlRefresh = this::refreshAll;

    private void refreshAll() {
        if (!a.alive()) return;
        for (Map.Entry<Integer, RingButton> e : dlButtons.entrySet()) styleDl(e.getKey(), e.getValue());
        for (DownloadPanel p : dlPanels.values()) p.refresh();
    }

    private void styleDl(int id, RingButton b) {
        int p = Downloads.progress(id);
        if (p >= 0) b.set(R.drawable.ic_close, UI.text(a), p);
        else if (Downloads.has(a, id)) b.set(R.drawable.ic_check, UI.TEAL, -1);
        else b.set(R.drawable.ic_download, UI.text(a), -1);
    }

    /** Name of the folder these lectures sit in: "Subject / Unit", just the subject, or the batch. */
    public String folderLabel() {
        if (unit == batchDirect) return subject.name;
        if (unit == subject.direct) return subject.name;
        return subject.name + " / " + unit.name;
    }

    public void onDlTap(Models.Lecture l) {
        if (Downloads.progress(l.id) >= 0) { Downloads.cancel(l.id); return; }
        if (Downloads.has(a, l.id)) {
            new GlassDialog.Builder(a).setTitle("Remove a download?")
                    .setMessage("You can download it again any time.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove", (d, w) -> Downloads.delete(a, l.id)).show();
            return;
        }
        a.toast("Download started. It is saved privately inside the app.");
        String cat = "courses";
        for (Models.Batch b : Catalog.batches) {
            if (b.name != null && b.name.equals(subject != null ? subject.name : "")) { cat = b.category; break; }
            for (Models.Subject s : b.subjects) {
                if (s == subject || (s.name != null && subject != null && s.name.equals(subject.name))) { cat = b.category; break; }
            }
        }
        boolean allowApp = RemoteConfig.categoryDownloadInApp(cat);
        boolean allowTg = RemoteConfig.categoryDownloadByTelegram(cat);
        if (allowTg && !allowApp) {
            String bot = RemoteConfig.otpBotUsername();
            if (bot.isEmpty()) { a.toast("Telegram download bot not configured."); return; }
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/" + bot + "?start=dl_" + l.id)));
            } catch (Exception ex) { a.toast("Could not open Telegram."); }
            return;
        }
        if (allowTg && allowApp) {
            new GlassDialog.Builder(a)
                .setTitle("Download")
                .setMessage("Choose how you want to download this video:")
                .setPositiveButton("In App", (d, w) -> Downloads.start(a, l.id, l.title, folderLabel(), l.hasPdf, msg -> { if (a.alive()) a.toast(msg); }))
                .setNegativeButton("Via Telegram", (d, w) -> {
                    String bot = RemoteConfig.otpBotUsername();
                    if (bot.isEmpty()) { a.toast("Telegram download bot not configured."); return; }
                    try { a.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/" + bot + "?start=dl_" + l.id))); }
                    catch (Exception ex) { a.toast("Could not open Telegram."); }
                })
                .setNeutralButton("Cancel", null)
                .show();
            return;
        }
        if (!allowApp) { a.toast("Downloads are turned off for this category."); return; }
        Downloads.start(a, l.id, l.title, folderLabel(), l.hasPdf, msg -> { if (a.alive()) a.toast(msg); });
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = UI.matchWrap();
        p.topMargin = UI.dp(a, top);
        return p;
    }

    private static String clock(int secs) { return Progress.clock(secs); }

    /** Thumbnail with a play (or lock) icon in the middle and the video length in the corner. */
    private View thumb(Models.Lecture l, boolean locked) {
        FrameLayout f = new FrameLayout(a);
        boolean pdfOnly = !l.hasVideo;
        int tint = pdfOnly ? UI.PINK : UI.INDIGO;
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{(tint & 0x00FFFFFF) | 0xFF000000, 0xFF1A0C10});
        g.setCornerRadius(UI.dp(a, 14));
        f.setBackground(g);
        f.setClipToOutline(true);
        f.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        if (l.hasVideo || !l.thumbV.isEmpty()) {
            ImageView img = new ImageView(a);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            f.addView(img, new FrameLayout.LayoutParams(-1, -1));
            Thumbs.load(a, img, l.id, l.thumbV);
        }
        View shade = new View(a);
        shade.setBackgroundColor(0x33000000);
        f.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams ic = new FrameLayout.LayoutParams(UI.dp(a, 36), UI.dp(a, 36), Gravity.CENTER);
        ImageView mark = new ImageView(a);
        mark.setScaleType(ImageView.ScaleType.CENTER);
        mark.setImageDrawable(UI.icon(a, locked ? R.drawable.ic_lock : pdfOnly ? R.drawable.ic_pdf : R.drawable.ic_play, 18, Color.WHITE));
        mark.setBackground(UI.box(0x73000000, UI.dp(a, 18), 0x40FFFFFF, 1));
        f.addView(mark, ic);
        int len = l.hasVideo ? Progress.length(a, l.id, l.duration) : 0;
        if (len > 0) {
            TextView t = UI.tv(a, clock(len), 10, true, Color.WHITE);
            t.setPadding(UI.dp(a, 6), UI.dp(a, 2), UI.dp(a, 6), UI.dp(a, 2));
            t.setBackground(UI.box(0xB3000000, UI.dp(a, 6), 0, 0));
            FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            tp.setMargins(0, 0, UI.dp(a, 6), UI.dp(a, 6));
            f.addView(t, tp);
        }
        return f;
    }

    public View lectureCard(Models.Lecture l) {
        boolean locked = Access.isDemo() && !l.free;
        boolean pdfOnly = !l.hasVideo;
        LinearLayout card = UI.card(a, 22, 10, null, null);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        View.OnClickListener open = v -> {
            if (locked) Access.showPremiumRequired(a); else if (pdfOnly) openPdf(l); else play(l);
        };
        View th = thumb(l, locked);
        th.setOnClickListener(open);
        row.addView(th, new LinearLayout.LayoutParams(0, UI.dp(a, 104), 0.4f));

        LinearLayout right = new LinearLayout(a);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UI.tv(a, l.title, 14, true, UI.text(a));
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        right.addView(title, UI.matchWrap());
        TextView folder = UI.tv(a, folderLabel(), 11, false, UI.dim(a));
        folder.setSingleLine(true);
        folder.setEllipsize(android.text.TextUtils.TruncateAt.END);
        right.addView(folder, gap(2));

        boolean canDl = l.hasVideo && !Access.isDemo() && RemoteConfig.enableLectureDownloads();
        LinearLayout acts = new LinearLayout(a);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        TextView main = UI.tv(a, pdfOnly ? RemoteConfig.text("open_pdf_btn", "Open PDF") : RemoteConfig.text("play_btn", "Play"), 14, true, Color.WHITE);
        main.setGravity(Gravity.CENTER);
        main.setPadding(UI.dp(a, 8), 0, UI.dp(a, 8), 0);
        GradientDrawable mg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                pdfOnly ? new int[]{UI.PINK, 0xFFFF9A59} : new int[]{UI.TEAL, UI.PINK});
        mg.setCornerRadius(UI.dp(a, 15));
        main.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), mg, null));
        UI.withIcon(main, locked ? R.drawable.ic_lock : pdfOnly ? R.drawable.ic_pdf : R.drawable.ic_play, 16);
        main.setOnClickListener(open);
        Motion.press(main);
        acts.addView(main, new LinearLayout.LayoutParams(0, UI.dp(a, 40), 1f));
        if (l.hasVideo && l.hasPdf) {
            ImageView pdf = new ImageView(a);
            pdf.setScaleType(ImageView.ScaleType.CENTER);
            pdf.setImageDrawable(UI.icon(a, locked ? R.drawable.ic_lock : R.drawable.ic_pdf, 18, UI.text(a)));
            pdf.setBackground(new GlassDrawable(a, UI.dp(a, 15), 0, 1.5f));
            pdf.setForeground(UI.rippleOver(a, UI.dp(a, 15)));
            pdf.setOnClickListener(v -> { if (locked) Access.showPremiumRequired(a); else openPdf(l); });
            Motion.press(pdf);
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(UI.dp(a, 40), UI.dp(a, 40));
            pp.leftMargin = UI.dp(a, 6);
            acts.addView(pdf, pp);
        }
        if (canDl) {
            RingButton dl = new RingButton(a);
            dl.setOnClickListener(v -> { if (locked) Access.showPremiumRequired(a); else onDlTap(l); });
            styleDl(l.id, dl);
            dlButtons.put(l.id, dl);
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(UI.dp(a, 40), UI.dp(a, 40));
            dp.leftMargin = UI.dp(a, 6);
            acts.addView(dl, dp);
        }
        right.addView(acts, gap(10));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -2, 0.6f);
        rp.leftMargin = UI.dp(a, 12);
        row.addView(right, rp);
        card.addView(row, UI.matchWrap());

        if (canDl) {
            DownloadPanel panel = new DownloadPanel(a, l.id);
            dlPanels.put(l.id, panel);
            card.addView(panel, gap(10));
            panel.refresh();
        }

        LinearLayout.LayoutParams lp = UI.matchWrap();
        lp.bottomMargin = UI.dp(a, 12);
        card.setLayoutParams(lp);
        return card;
    }

    /** The PDF tab: one card per document, with a page tile instead of a video thumbnail. */
    public View pdfCard(Models.Lecture l) {
        boolean locked = Access.isDemo() && !l.free;
        View.OnClickListener open = v -> { if (locked) Access.showPremiumRequired(a); else openPdf(l); };
        LinearLayout card = UI.card(a, 22, 12, null, open);

        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout page = new FrameLayout(a);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{UI.PINK, UI.INDIGO});
        g.setCornerRadius(UI.dp(a, 12));
        page.setBackground(g);
        ImageView pi = new ImageView(a);
        pi.setScaleType(ImageView.ScaleType.CENTER);
        pi.setImageDrawable(UI.icon(a, locked ? R.drawable.ic_lock : R.drawable.ic_pdf, 24, Color.WHITE));
        page.addView(pi, new FrameLayout.LayoutParams(-1, -1));
        TextView lab = UI.tv(a, "PDF", 10, true, Color.WHITE);
        FrameLayout.LayoutParams lpL = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lpL.bottomMargin = UI.dp(a, 6);
        page.addView(lab, lpL);
        row.addView(page, new LinearLayout.LayoutParams(UI.dp(a, 62), UI.dp(a, 82)));

        LinearLayout mid = new LinearLayout(a);
        mid.setOrientation(LinearLayout.VERTICAL);
        TextView title = UI.tv(a, l.title, 15, true, UI.text(a));
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(title, UI.matchWrap());
        TextView folder = UI.tv(a, folderLabel(), 11, false, UI.dim(a));
        folder.setSingleLine(true);
        folder.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(folder, gap(2));
        String note = Downloads.hasPdf(a, l.id) ? "Saved offline" : l.hasVideo ? "Notes of a video lecture" : "Study material";
        TextView n = UI.tv(a, note, 11, true, Downloads.hasPdf(a, l.id) ? UI.TEAL : UI.dim(a));
        if (Downloads.hasPdf(a, l.id)) UI.withIcon(n, R.drawable.ic_check, 13);
        mid.addView(n, gap(4));
        TextView btn = UI.iconPill(a, locked ? R.drawable.ic_lock : R.drawable.ic_pdf, "Open PDF", open);
        btn.setPadding(UI.dp(a, 10), UI.dp(a, 9), UI.dp(a, 10), UI.dp(a, 9));
        mid.addView(btn, gap(8));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, -2, 1f);
        mp.leftMargin = UI.dp(a, 14);
        row.addView(mid, mp);
        card.addView(row, UI.matchWrap());

        LinearLayout.LayoutParams lp = UI.matchWrap();
        lp.bottomMargin = UI.dp(a, 12);
        card.setLayoutParams(lp);
        return card;
    }

    public void play(Models.Lecture l) {
        if (Downloads.has(a, l.id)) {
            launchPlayer(l, "default");
            return;
        }
        if (RemoteConfig.webLecturePlayerEnabled()) {
            launchWebPlayer(l);
            return;
        }
        // Always route course videos (YouTube, Stream, HLS) to Player 1 ("default")
        launchPlayer(l, "default");
    }

    private void launchWebPlayer(Models.Lecture l) {
        Intent i = new Intent(a, LectureWebPlayerActivity.class);
        i.putExtra("id", l.id);
        i.putExtra("title", l.title);
        i.putExtra("subtitle", folderLabel());
        i.putExtra("pdf", l.hasPdf);
        List<Models.Lecture> vids = new ArrayList<>();
        for (Models.Lecture x : unit.lectures) if (x.hasVideo) vids.add(x);
        int n = vids.size();
        int[] ids = new int[n];
        String[] titles = new String[n];
        boolean[] frees = new boolean[n], pdfs = new boolean[n];
        for (int k = 0; k < n; k++) {
            ids[k] = vids.get(k).id;
            titles[k] = vids.get(k).title;
            frees[k] = vids.get(k).free;
            pdfs[k] = vids.get(k).hasPdf;
        }
        i.putExtra("ids", ids);
        i.putExtra("titles", titles);
        i.putExtra("frees", frees);
        i.putExtra("pdfs", pdfs);
        a.startActivity(i);
    }

    private void launchPlayer(Models.Lecture l, String playerMode) {
        Intent i = new Intent(a, PlayerActivity.class);
        i.putExtra("id", l.id);
        i.putExtra("title", l.title);
        i.putExtra("subtitle", folderLabel());
        i.putExtra("pdf", l.hasPdf);
        i.putExtra("player_mode", playerMode);
        // the other videos in a folder, so the player can list them and play the next one
        List<Models.Lecture> vids = new ArrayList<>();
        for (Models.Lecture x : unit.lectures) if (x.hasVideo) vids.add(x);
        int n = vids.size();
        int[] ids = new int[n];
        String[] titles = new String[n];
        boolean[] frees = new boolean[n], pdfs = new boolean[n];
        for (int k = 0; k < n; k++) {
            ids[k] = vids.get(k).id;
            titles[k] = vids.get(k).title;
            frees[k] = vids.get(k).free;
            pdfs[k] = vids.get(k).hasPdf;
        }
        i.putExtra("ids", ids);
        i.putExtra("titles", titles);
        i.putExtra("frees", frees);
        i.putExtra("pdfs", pdfs);
        a.startActivity(i);
    }

    public void openPdf(Models.Lecture l) {
        Intent i = new Intent(a, PdfActivity.class);
        i.putExtra("id", l.id);
        i.putExtra("title", l.title);
        i.putExtra("subtitle", folderLabel());
        a.startActivity(i);
    }
}
