package com.ashwithkumar.musicwidget;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;

import java.io.File;

/** Shared state snapshot for the currently tracked music or Cast MediaSession. */
final class MusicStateStore {
    static final String LAUNCHER_PKG = "com.ashwithkumar.tvhome";
    static final String ACTION_STATE_CHANGED = "com.ashwithkumar.musicwidget.STATE_CHANGED";

    static final String[] COLUMNS = {
            "active", "playing", "pkg", "source_label", "title", "artist", "album",
            "has_art", "art_version", "track_key"
    };

    private static boolean active;
    private static boolean playing;
    private static String pkg = "";
    private static String sourceLabel = "";
    private static String title = "";
    private static String artist = "";
    private static String album = "";
    private static boolean hasArt;
    private static long artVersion;
    private static String trackKey = "";

    private MusicStateStore() {}

    static synchronized void updateSession(Context ctx, boolean isActive, boolean isPlaying,
                                           String nextPkg, String nextSourceLabel,
                                           String nextTitle, String nextArtist, String nextAlbum) {
        active = isActive;
        playing = isPlaying;
        pkg = safe(nextPkg);
        sourceLabel = safe(nextSourceLabel);
        title = safe(nextTitle);
        artist = safe(nextArtist);
        album = safe(nextAlbum);

        String nextKey = isActive ? (pkg + "\n" + title + "\n" + artist + "\n" + album) : "";
        if (!nextKey.equals(trackKey)) {
            trackKey = nextKey;
            hasArt = false;
            artVersion++;
        }
        notifyLauncher(ctx);
    }

    static synchronized void clear(Context ctx) {
        active = false;
        playing = false;
        pkg = "";
        sourceLabel = "";
        title = "";
        artist = "";
        album = "";
        hasArt = false;
        artVersion++;
        trackKey = "";
        File cover = coverFile(ctx);
        if (cover.exists()) //noinspection ResultOfMethodCallIgnored
            cover.delete();
        notifyLauncher(ctx);
    }

    static synchronized void setHasArt(Context ctx, String forKey, boolean ready) {
        if (!active || !trackKey.equals(forKey)) return;
        hasArt = ready;
        artVersion++;
        notifyLauncher(ctx);
    }

    static synchronized boolean hasArtFor(String forKey) {
        return active && trackKey.equals(forKey) && hasArt;
    }

    static synchronized String currentTrackKey() {
        return trackKey;
    }

    static synchronized String currentPkg() {
        return pkg;
    }

    static File coverFile(Context ctx) {
        return new File(ctx.getCacheDir(), "cover.png");
    }

    static synchronized Cursor toCursor() {
        MatrixCursor c = new MatrixCursor(COLUMNS, 1);
        c.addRow(new Object[]{
                active ? 1 : 0,
                playing ? 1 : 0,
                pkg,
                sourceLabel,
                title,
                artist,
                album,
                hasArt ? 1 : 0,
                artVersion,
                trackKey
        });
        return c;
    }

    static void notifyLauncher(Context ctx) {
        Intent i = new Intent(ACTION_STATE_CHANGED);
        i.setPackage(LAUNCHER_PKG);
        ctx.sendBroadcast(i);
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
