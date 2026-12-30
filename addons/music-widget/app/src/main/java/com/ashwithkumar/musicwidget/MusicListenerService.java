package com.ashwithkumar.musicwidget;

import android.app.ActivityManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Watches active MediaSessions for Amazon Music, Google Cast (Spotify, Apple Music, YouTube Music),
 * AirPlay, YouTube Music, and Spotify, bridging transport controls and metadata to the Home widget.
 */
public class MusicListenerService extends NotificationListenerService {
    static final String CMD_PLAY_PAUSE = "PLAY_PAUSE";
    static final String CMD_PREV = "PREV";
    static final String CMD_NEXT = "NEXT";
    static final String CMD_CLOSE = "CLOSE";
    static final String CMD_OPEN_APP = "OPEN_APP";
    static final String CMD_REFRESH = "REFRESH";

    private static final String CAST_SHELL_PKG = "com.google.android.apps.mediashell";
    private static final Set<String> SUPPORTED_PACKAGES = new HashSet<>(Arrays.asList(
            "com.amazon.music.tv",
            CAST_SHELL_PKG,
            "com.google.android.youtube.tvmusic",
            "com.google.android.youtube.tv",
            "com.spotify.tv.android",
            "com.spotify.music",
            "com.apple.android.music",
            "com.apple.music.tv",
            "com.sony.dtv.airplayapp",
            "com.sony.dtv.osat.music",
            "com.pandora.android.atv",
            "com.tidal.android",
            "deezer.android.tv"
    ));

    private static MusicListenerService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSessionManager sessionManager;
    private final List<MediaController> trackedControllers = new ArrayList<>();
    private final Map<String, String> sourceNames = new HashMap<>();
    private final Set<String> userClosedPackages = new HashSet<>();
    private MediaController activeController;
    private String lastFetchedArtKey = "";

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            this::updateTrackedControllers;

    private final MediaController.Callback sharedCallback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            selectAndPublish();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            selectAndPublish();
        }

        @Override
        public void onSessionDestroyed() {
            syncSessions();
        }
    };

    public MusicListenerService() {
        sourceNames.put("com.amazon.music.tv", "Amazon Music");
        sourceNames.put(CAST_SHELL_PKG, "Google Cast");
        sourceNames.put("com.google.android.youtube.tvmusic", "YouTube Music");
        sourceNames.put("com.google.android.youtube.tv", "YouTube");
        sourceNames.put("com.spotify.tv.android", "Spotify");
        sourceNames.put("com.spotify.music", "Spotify");
        sourceNames.put("com.apple.android.music", "Apple Music");
        sourceNames.put("com.apple.music.tv", "Apple Music");
        sourceNames.put("com.sony.dtv.airplayapp", "AirPlay");
        sourceNames.put("com.sony.dtv.osat.music", "Music");
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
        setupSessionListener();
        syncSessions();
    }

    @Override
    public void onListenerDisconnected() {
        clearTrackedCallbacks();
        activeController = null;
        if (sessionManager != null) {
            try { sessionManager.removeOnActiveSessionsChangedListener(sessionsListener); }
            catch (Exception ignored) {}
        }
        if (instance == this) instance = null;
        super.onListenerDisconnected();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn != null && SUPPORTED_PACKAGES.contains(sbn.getPackageName())) {
            syncSessions();
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn != null && SUPPORTED_PACKAGES.contains(sbn.getPackageName())) {
            syncSessions();
        }
    }

    private void setupSessionListener() {
        sessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (sessionManager == null) return;
        try {
            ComponentName cn = new ComponentName(this, MusicListenerService.class);
            sessionManager.addOnActiveSessionsChangedListener(sessionsListener, cn);
        } catch (SecurityException ignored) {
        }
    }

    private void syncSessions() {
        if (sessionManager == null) return;
        try {
            ComponentName cn = new ComponentName(this, MusicListenerService.class);
            updateTrackedControllers(sessionManager.getActiveSessions(cn));
        } catch (SecurityException ignored) {
        }
    }

    private void updateTrackedControllers(List<MediaController> controllers) {
        clearTrackedCallbacks();
        if (controllers != null) {
            for (MediaController mc : controllers) {
                if (mc != null && SUPPORTED_PACKAGES.contains(mc.getPackageName())) {
                    trackedControllers.add(mc);
                    try { mc.registerCallback(sharedCallback, handler); }
                    catch (Exception ignored) {}
                }
            }
        }
        selectAndPublish();
    }

    private void clearTrackedCallbacks() {
        for (MediaController mc : trackedControllers) {
            try { mc.unregisterCallback(sharedCallback); }
            catch (Exception ignored) {}
        }
        trackedControllers.clear();
    }

    private void selectAndPublish() {
        // Un-suppress any package that has actively started playing again.
        for (MediaController mc : trackedControllers) {
            if (isActivelyPlaying(mc.getPlaybackState())) {
                userClosedPackages.remove(mc.getPackageName());
            }
        }

        MediaController bestPlaying = null;
        MediaController bestPaused = null;
        for (MediaController mc : trackedControllers) {
            String pkg = mc.getPackageName();
            if (userClosedPackages.contains(pkg)) continue;
            MediaMetadata meta = mc.getMetadata();
            if (meta == null || extractTitle(meta).isEmpty()) continue;

            PlaybackState st = mc.getPlaybackState();
            int code = st != null ? st.getState() : PlaybackState.STATE_NONE;
            if (code == PlaybackState.STATE_PLAYING || code == PlaybackState.STATE_BUFFERING) {
                if (bestPlaying == null) bestPlaying = mc;
            } else if (code == PlaybackState.STATE_PAUSED) {
                if (bestPaused == null) bestPaused = mc;
            }
        }

        activeController = bestPlaying != null ? bestPlaying : bestPaused;
        if (activeController == null) {
            MusicStateStore.clear(this);
            return;
        }
        publishController(activeController);
    }

    private void publishController(MediaController mc) {
        PlaybackState state = mc.getPlaybackState();
        MediaMetadata meta = mc.getMetadata();
        String pkg = mc.getPackageName();
        String title = meta != null ? extractTitle(meta) : "";
        if (title.isEmpty()) {
            MusicStateStore.clear(this);
            return;
        }

        String artist = str(meta, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        if (artist.isEmpty()) artist = str(meta, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, null);
        String album = str(meta, MediaMetadata.METADATA_KEY_ALBUM, null);

        Bitmap artBmp = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (artBmp == null) artBmp = meta.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (artBmp == null) artBmp = meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);

        String artUri = str(meta, MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI);
        if (artUri.isEmpty()) artUri = str(meta, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, null);

        boolean playing = isActivelyPlaying(state);
        String label = sourceNames.containsKey(pkg) ? sourceNames.get(pkg) : "Now Playing";
        MusicStateStore.updateSession(this, true, playing, pkg, label, title, artist, album);

        String trackKey = MusicStateStore.currentTrackKey();
        if (artBmp != null) {
            if (!trackKey.equals(lastFetchedArtKey)) {
                lastFetchedArtKey = trackKey;
                MusicMetadataFetcher.saveBitmapCover(this, trackKey, artBmp);
            }
        } else if (!trackKey.equals(lastFetchedArtKey)) {
            lastFetchedArtKey = trackKey;
            MusicMetadataFetcher.fetchArtFromUriOrSearch(this, trackKey, artUri, title, artist);
        }
    }

    private static boolean isActivelyPlaying(PlaybackState st) {
        if (st == null) return false;
        int code = st.getState();
        return code == PlaybackState.STATE_PLAYING || code == PlaybackState.STATE_BUFFERING;
    }

    private static String extractTitle(MediaMetadata meta) {
        return str(meta, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
    }

    private static String str(MediaMetadata meta, String k1, String k2) {
        if (meta == null) return "";
        CharSequence cs = meta.getText(k1);
        if ((cs == null || cs.length() == 0) && k2 != null) cs = meta.getText(k2);
        return cs != null ? cs.toString().trim() : "";
    }

    static PendingIntent getSessionPendingIntent() {
        MusicListenerService svc = instance;
        if (svc != null && svc.activeController != null) {
            svc.userClosedPackages.remove(svc.activeController.getPackageName());
            return svc.activeController.getSessionActivity();
        }
        return null;
    }

    static void performControl(Context ctx, String cmd) {
        MusicListenerService svc = instance;
        if (CMD_REFRESH.equals(cmd)) {
            if (svc != null) svc.syncSessions();
            return;
        }
        if (svc == null) return;
        MediaController mc = svc.activeController;
        if (mc != null) {
            MediaController.TransportControls tc = mc.getTransportControls();
            switch (cmd) {
                case CMD_PLAY_PAUSE: {
                    if (isActivelyPlaying(mc.getPlaybackState())) tc.pause();
                    else tc.play();
                    break;
                }
                case CMD_PREV:
                    tc.skipToPrevious();
                    break;
                case CMD_NEXT:
                    tc.skipToNext();
                    break;
                case CMD_CLOSE:
                    svc.closeSession(mc);
                    break;
            }
        } else if (CMD_CLOSE.equals(cmd)) {
            svc.closeSession(null);
        }
    }

    private void closeSession(MediaController mc) {
        String targetPkg = mc != null ? mc.getPackageName() : MusicStateStore.currentPkg();
        if (targetPkg != null && !targetPkg.isEmpty()) {
            userClosedPackages.add(targetPkg);
        }
        lastFetchedArtKey = "";
        if (mc != null) {
            try {
                mc.getTransportControls().pause();
                mc.getTransportControls().stop();
                mc.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP));
                mc.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP));
            } catch (Exception ignored) {
            }
        }
        if (targetPkg != null && !targetPkg.isEmpty()) {
            try {
                StatusBarNotification[] active = getActiveNotifications();
                if (active != null) {
                    for (StatusBarNotification sbn : active) {
                        if (targetPkg.equals(sbn.getPackageName())) {
                            cancelNotification(sbn.getKey());
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        activeController = null;
        selectAndPublish();

        if (targetPkg != null && !targetPkg.isEmpty() && !CAST_SHELL_PKG.equals(targetPkg)) {
            handler.postDelayed(() -> {
                try {
                    ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                    if (am != null) am.killBackgroundProcesses(targetPkg);
                } catch (Exception ignored) {
                }
            }, 400L);
        }
    }
}
