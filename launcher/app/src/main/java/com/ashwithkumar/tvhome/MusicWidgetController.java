package com.ashwithkumar.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Translucent album-tinted Apple-Music-style Home widget for Amazon Music TV,
 * backed by com.ashwithkumar.musicwidget.
 */
final class MusicWidgetController {
    private static final Uri STATE_URI = Uri.parse("content://com.ashwithkumar.musicwidget.state/now");
    private static final Uri ART_URI = Uri.parse("content://com.ashwithkumar.musicwidget.state/art");
    private static final String ACTION_STATE_CHANGED = "com.ashwithkumar.musicwidget.STATE_CHANGED";
    private static final String ACTION_CONTROL = "com.ashwithkumar.musicwidget.ACTION_CONTROL";
    private static final String BRIDGE_PKG = "com.ashwithkumar.musicwidget";

    private static final class Snapshot {
        boolean active;
        boolean playing;
        String pkg = "";
        String sourceLabel = "";
        String title = "";
        String artist = "";
        String album = "";
        boolean hasArt;
        long artVersion;
    }

    interface HostCallbacks {
        void onFocusTopBar();
        void onFocusDock();
    }

    private final Context ctx;
    private final View widget;
    private final View header;
    private final ImageView artView;
    private final View noteBadge;
    private final TextView titleView;
    private final TextView artistView;
    private final ImageButton btnPrev;
    private final ImageButton btnPlayPause;
    private final ImageButton btnNext;
    private final ImageButton btnClose;
    private final float density;
    private final boolean animations;
    private final boolean reducedMotion;
    private final HostCallbacks callbacks;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private Snapshot current = new Snapshot();
    private long loadedArtVersion = -1L;
    private Bitmap coverBitmap;
    private boolean inGrid;
    private boolean started;
    private boolean widgetHasFocus;

    private final ViewTreeObserver.OnGlobalFocusChangeListener focusListener =
            (oldFocus, newFocus) -> updateCornerCloseState(isChildOfWidget(newFocus));

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshAsync();
        }
    };

    MusicWidgetController(Context ctx, FrameLayout root, View widget, float density,
                          boolean animations, boolean reducedMotion, HostCallbacks callbacks) {
        this.ctx = ctx;
        this.widget = widget;
        this.density = density;
        this.animations = animations;
        this.reducedMotion = reducedMotion;
        this.callbacks = callbacks;

        header = widget.findViewById(R.id.musicHeader);
        artView = widget.findViewById(R.id.musicArt);
        noteBadge = widget.findViewById(R.id.musicNoteBadge);
        titleView = widget.findViewById(R.id.musicTitle);
        artistView = widget.findViewById(R.id.musicArtist);
        btnPrev = widget.findViewById(R.id.btnMusicPrev);
        btnPlayPause = widget.findViewById(R.id.btnMusicPlayPause);
        btnNext = widget.findViewById(R.id.btnMusicNext);
        btnClose = widget.findViewById(R.id.btnMusicClose);

        roundView(artView, 18f * density);

        View.OnFocusChangeListener scaleFocus = (v, focused) -> {
            v.animate().cancel();
            float s = focused ? (v == header ? 1.03f : 1.12f) : 1.0f;
            v.animate().scaleX(s).scaleY(s).setDuration(140).start();
        };
        header.setOnFocusChangeListener(scaleFocus);
        btnPrev.setOnFocusChangeListener(scaleFocus);
        btnPlayPause.setOnFocusChangeListener(scaleFocus);
        btnNext.setOnFocusChangeListener(scaleFocus);
        btnClose.setOnFocusChangeListener(scaleFocus);

        artView.setOnClickListener(v -> sendControl("OPEN_APP"));
        header.setOnClickListener(v -> sendControl("OPEN_APP"));
        btnPrev.setOnClickListener(v -> sendControl("PREV"));
        btnPlayPause.setOnClickListener(v -> sendControl("PLAY_PAUSE"));
        btnNext.setOnClickListener(v -> sendControl("NEXT"));
        btnClose.setOnClickListener(v -> closeMusicApp());

        header.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                callbacks.onFocusTopBar();
                return true;
            }
            return false;
        });

        btnClose.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                callbacks.onFocusTopBar();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                callbacks.onFocusTopBar();
                return true;
            }
            return false;
        });

        View.OnKeyListener bottomRowKeys = (v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                callbacks.onFocusDock();
                return true;
            }
            return false;
        };
        btnPrev.setOnKeyListener(bottomRowKeys);
        btnPlayPause.setOnKeyListener(bottomRowKeys);
        btnNext.setOnKeyListener(bottomRowKeys);
    }

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    void start() {
        if (started) return;
        started = true;
        IntentFilter filter = new IntentFilter(ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ctx.registerReceiver(stateReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            ctx.registerReceiver(stateReceiver, filter);
        }
        widget.getViewTreeObserver().addOnGlobalFocusChangeListener(focusListener);
        updateCornerCloseState(widget.hasFocus());
        sendControl("REFRESH");
        refreshAsync();
    }

    void stop() {
        if (!started) return;
        started = false;
        try {
            widget.getViewTreeObserver().removeOnGlobalFocusChangeListener(focusListener);
        } catch (Exception ignored) {
        }
        try {
            ctx.unregisterReceiver(stateReceiver);
        } catch (Exception ignored) {
        }
    }

    void shutdown() {
        stop();
        io.shutdownNow();
        if (coverBitmap != null && !coverBitmap.isRecycled()) {
            coverBitmap.recycle();
            coverBitmap = null;
        }
    }

    boolean isVisible() {
        return current.active && !inGrid && widget.getVisibility() == View.VISIBLE;
    }

    boolean requestWidgetFocus() {
        if (!isVisible()) return false;
        return header.requestFocus() || btnPlayPause.requestFocus();
    }

    boolean requestControlsFocus() {
        if (!isVisible()) return false;
        return btnPlayPause.requestFocus() || header.requestFocus();
    }

    void setInGrid(boolean inAppGrid) {
        this.inGrid = inAppGrid;
        if (!current.active) return;
        if (inAppGrid) {
            if (widget instanceof ViewGroup) ((ViewGroup) widget).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            widget.animate().alpha(0f).translationY(-80f * density).setDuration(200)
                    .withEndAction(() -> {
                        if (inGrid) widget.setVisibility(View.GONE);
                    }).start();
        } else {
            widget.setVisibility(View.VISIBLE);
            if (widget instanceof ViewGroup) ((ViewGroup) widget).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            widget.animate().alpha(1f).translationY(0f).setDuration(200).start();
        }
    }

    void refreshAsync() {
        io.execute(() -> {
            Snapshot snap = querySnapshot();
            Bitmap nextArt = coverBitmap;
            if (snap.active && snap.hasArt) {
                if (snap.artVersion != loadedArtVersion || coverBitmap == null) {
                    Bitmap decoded = loadArtBitmap();
                    if (decoded != null) {
                        nextArt = decoded;
                        loadedArtVersion = snap.artVersion;
                    }
                }
            } else {
                nextArt = null;
                loadedArtVersion = -1L;
            }
            final Bitmap finalArt = nextArt;
            handler.post(() -> applySnapshot(snap, finalArt));
        });
    }

    private Snapshot querySnapshot() {
        Snapshot s = new Snapshot();
        try (Cursor c = ctx.getContentResolver().query(STATE_URI, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                s.active = c.getInt(c.getColumnIndexOrThrow("active")) == 1;
                s.playing = c.getInt(c.getColumnIndexOrThrow("playing")) == 1;
                int pkgIdx = c.getColumnIndex("pkg");
                int srcIdx = c.getColumnIndex("source_label");
                s.pkg = pkgIdx >= 0 ? safeStr(c.getString(pkgIdx)) : "";
                s.sourceLabel = srcIdx >= 0 ? safeStr(c.getString(srcIdx)) : "";
                s.title = safeStr(c.getString(c.getColumnIndexOrThrow("title")));
                s.artist = safeStr(c.getString(c.getColumnIndexOrThrow("artist")));
                s.album = safeStr(c.getString(c.getColumnIndexOrThrow("album")));
                s.hasArt = c.getInt(c.getColumnIndexOrThrow("has_art")) == 1;
                s.artVersion = c.getLong(c.getColumnIndexOrThrow("art_version"));
            }
        } catch (Exception ignored) {
        }
        return s;
    }

    private Bitmap loadArtBitmap() {
        try (InputStream is = ctx.getContentResolver().openInputStream(ART_URI)) {
            if (is == null) return null;
            return BitmapFactory.decodeStream(is);
        } catch (Exception e) {
            return null;
        }
    }

    private void applySnapshot(Snapshot s, Bitmap nextArt) {
        if (nextArt != coverBitmap) {
            if (coverBitmap != null && !coverBitmap.isRecycled()) coverBitmap.recycle();
            coverBitmap = nextArt;
        }
        current = s;

        if (!s.active) {
            if (widget.getVisibility() == View.VISIBLE) {
                boolean hadFocus = widget.hasFocus();
                widget.animate().alpha(0f).setDuration(160).withEndAction(() -> {
                    if (!current.active) widget.setVisibility(View.GONE);
                }).start();
                if (hadFocus) callbacks.onFocusDock();
            }
            updateCornerCloseState(false);
            return;
        }

        if (!inGrid && widget.getVisibility() != View.VISIBLE) {
            widget.setAlpha(0f);
            widget.setTranslationY(-10f * density);
            widget.setVisibility(View.VISIBLE);
            widget.animate().alpha(1f).translationY(0f)
                    .setDuration(animations && !reducedMotion ? 220 : 0).start();
        }

        titleView.setText(s.title);
        String sub = !s.artist.isEmpty() ? s.artist : s.album;
        if (sub.isEmpty()) sub = !s.sourceLabel.isEmpty() ? s.sourceLabel : "Now Playing";
        artistView.setText(sub);

        int iconRes = s.playing ? R.drawable.ic_music_pause : R.drawable.ic_music_play;
        btnPlayPause.setImageResource(iconRes);

        if (coverBitmap != null) {
            artView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            artView.setImageBitmap(coverBitmap);
            applyAlbumPalette(coverBitmap);
        } else {
            artView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            artView.setImageResource(R.drawable.ic_music_note);
            applyAlbumPalette(null);
        }
    }

    private void updateCornerCloseState(boolean insideWidget) {
        if (insideWidget == widgetHasFocus && noteBadge.getVisibility() == (insideWidget ? View.GONE : View.VISIBLE)) {
            return;
        }
        widgetHasFocus = insideWidget;
        if (insideWidget) {
            noteBadge.setVisibility(View.GONE);
            btnClose.setVisibility(View.VISIBLE);
        } else {
            btnClose.setVisibility(View.GONE);
            noteBadge.setVisibility(View.VISIBLE);
        }
    }

    private boolean isChildOfWidget(View v) {
        while (v != null) {
            if (v == widget) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    private void closeMusicApp() {
        boolean hadFocus = widget.hasFocus();
        Snapshot empty = new Snapshot();
        applySnapshot(empty, null);
        if (hadFocus) callbacks.onFocusDock();
        sendControl("CLOSE");
    }

    private void sendControl(String cmd) {
        io.execute(() -> {
            try {
                android.os.Bundle res = ctx.getContentResolver().call(STATE_URI, cmd, null, null);
                if ("OPEN_APP".equals(cmd)) {
                    android.app.PendingIntent pi = res != null ? res.getParcelable("session_pi") : null;
                    handler.post(() -> launchAmazonMusic(pi));
                }
            } catch (Exception e) {
                if ("OPEN_APP".equals(cmd)) {
                    handler.post(() -> launchAmazonMusic(null));
                } else {
                    Intent i = new Intent(ACTION_CONTROL);
                    i.setPackage(BRIDGE_PKG);
                    i.putExtra("cmd", cmd);
                    ctx.sendBroadcast(i);
                }
            }
        });
    }

    private void launchAmazonMusic(android.app.PendingIntent pi) {
        if (pi != null) {
            try {
                pi.send();
                return;
            } catch (Exception ignored) {
            }
        }
        String pkg = current.pkg.isEmpty() ? "com.amazon.music.tv" : current.pkg;
        Intent launch = ctx.getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (launch == null) launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(launch);
        }
    }

    private void applyAlbumPalette(Bitmap bmp) {
        int topColor;
        int bottomColor;
        if (bmp != null && !bmp.isRecycled() && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
            int[] cols = extractTranslucentPalette(bmp);
            topColor = cols[0];
            bottomColor = cols[1];
        } else {
            topColor = 0x5E404A56;
            bottomColor = 0x70262C36;
        }
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{topColor, bottomColor});
        cardBg.setShape(GradientDrawable.RECTANGLE);
        cardBg.setCornerRadius(24f * density);
        // No border stroke per design request.
        widget.setBackground(cardBg);
    }

    private static int[] extractTranslucentPalette(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        double sumR = 0, sumG = 0, sumB = 0, totalW = 0;
        for (int y = 0; y < 8; y++) {
            int py = (int) ((y + 0.5f) * h / 8f);
            for (int x = 0; x < 8; x++) {
                int px = (int) ((x + 0.5f) * w / 8f);
                int c = bmp.getPixel(px, py);
                int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
                float[] hsv = new float[3];
                Color.RGBToHSV(r, g, b, hsv);
                double weight = 0.3 + hsv[1] * 1.4;
                if (hsv[2] < 0.08f || hsv[2] > 0.94f) weight *= 0.25;
                sumR += r * weight;
                sumG += g * weight;
                sumB += b * weight;
                totalW += weight;
            }
        }
        int avgR = totalW > 0 ? (int) Math.round(sumR / totalW) : 64;
        int avgG = totalW > 0 ? (int) Math.round(sumG / totalW) : 82;
        int avgB = totalW > 0 ? (int) Math.round(sumB / totalW) : 96;

        float[] hsv = new float[3];
        Color.RGBToHSV(avgR, avgG, avgB, hsv);
        float sat = Math.min(0.66f, Math.max(hsv[1] * 1.2f, hsv[1] > 0.04f ? 0.18f : 0f));
        float valTop = Math.max(0.32f, Math.min(0.54f, hsv[2] * 0.9f + 0.16f));
        float valBot = Math.max(0.20f, valTop - 0.12f);
        // Translucent album-colored glass (~38% -> ~45% opacity) so the wallpaper shows through softly.
        int topColor = hsvArgb(0x62, hsv[0], sat, valTop);
        int bottomColor = hsvArgb(0x74, hsv[0], Math.min(0.70f, sat + 0.05f), valBot);
        return new int[]{topColor, bottomColor};
    }

    private static int hsvArgb(int alpha, float h, float s, float v) {
        int rgb = Color.HSVToColor(new float[]{h, s, v});
        return (alpha << 24) | (rgb & 0x00FFFFFF);
    }

    private static String safeStr(String s) {
        return s == null ? "" : s;
    }

    private static void roundView(View view, float radiusPx) {
        view.setClipToOutline(true);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radiusPx);
            }
        });
    }
}
