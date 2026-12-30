package com.ashwithkumar.musicwidget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Extracts or fetches album cover artwork in the background for the active music or Cast track. */
final class MusicMetadataFetcher {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final int MAX_ART_PX = 512;

    private MusicMetadataFetcher() {}

    static void saveBitmapCover(Context ctx, String trackKey, Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return;
        Bitmap scaled = scaleBitmap(bmp);
        try (FileOutputStream fos = new FileOutputStream(MusicStateStore.coverFile(ctx))) {
            scaled.compress(Bitmap.CompressFormat.PNG, 92, fos);
            MusicStateStore.setHasArt(ctx, trackKey, true);
        } catch (Exception ignored) {
        } finally {
            if (scaled != bmp) scaled.recycle();
        }
    }

    static void fetchArtFromUriOrSearch(Context ctx, String trackKey, String artUri,
                                        String title, String artist) {
        final Context app = ctx.getApplicationContext();
        EXEC.execute(() -> {
            if (!trackKey.equals(MusicStateStore.currentTrackKey())) return;
            if (MusicStateStore.hasArtFor(trackKey)) return;

            if (artUri != null && !artUri.isEmpty()) {
                if (artUri.startsWith("http://") || artUri.startsWith("https://")) {
                    if (downloadAndSaveBitmap(app, trackKey, artUri)) return;
                } else if (artUri.startsWith("content://") || artUri.startsWith("file://")) {
                    if (decodeContentUri(app, trackKey, artUri)) return;
                }
            }
            if (!trackKey.equals(MusicStateStore.currentTrackKey()) || title.isEmpty()) return;

            String query = (artist + " " + title).trim();
            try {
                String url = "https://itunes.apple.com/search?term="
                        + URLEncoder.encode(query, "UTF-8")
                        + "&entity=song&limit=1";
                String body = httpGet(url);
                if (body != null) {
                    JSONObject root = new JSONObject(body);
                    JSONArray results = root.optJSONArray("results");
                    if (results != null && results.length() > 0) {
                        String art = results.getJSONObject(0).optString("artworkUrl100", "");
                        if (!art.isEmpty()) {
                            art = art.replace("100x100bb", "512x512bb");
                            downloadAndSaveBitmap(app, trackKey, art);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        });
    }

    private static boolean decodeContentUri(Context ctx, String trackKey, String uriStr) {
        try (InputStream is = ctx.getContentResolver().openInputStream(Uri.parse(uriStr))) {
            if (is == null) return false;
            Bitmap bmp = BitmapFactory.decodeStream(is);
            if (bmp == null) return false;
            saveBitmapCover(ctx, trackKey, bmp);
            bmp.recycle();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean downloadAndSaveBitmap(Context ctx, String trackKey, String rawUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(rawUrl).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "AppleTVLauncher-MusicWidget/1.0");
            if (conn.getResponseCode() != 200) return false;
            try (InputStream is = conn.getInputStream()) {
                Bitmap bmp = BitmapFactory.decodeStream(is);
                if (bmp == null) return false;
                saveBitmapCover(ctx, trackKey, bmp);
                bmp.recycle();
                return true;
            }
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String httpGet(String rawUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(rawUrl).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "AppleTVLauncher-MusicWidget/1.0");
            if (conn.getResponseCode() != 200) return null;
            try (InputStream is = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Bitmap scaleBitmap(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        if (w <= MAX_ART_PX && h <= MAX_ART_PX) return src;
        float ratio = Math.min((float) MAX_ART_PX / w, (float) MAX_ART_PX / h);
        return Bitmap.createScaledBitmap(src, Math.max(1, Math.round(w * ratio)),
                Math.max(1, Math.round(h * ratio)), true);
    }
}
