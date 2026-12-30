package com.ashwithkumar.musicwidget;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/** Serves current Amazon Music state, album cover art, and lyrics to the Home launcher. */
public class MusicStateProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return MusicStateStore.toCursor();
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (getContext() == null) throw new FileNotFoundException("No context");
        File file = MusicStateStore.coverFile(getContext());
        if (!file.exists()) throw new FileNotFoundException("No cover");
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle res = new Bundle();
        if (getContext() != null && method != null) {
            if ("OPEN_APP".equals(method)) {
                res.putParcelable("session_pi", MusicListenerService.getSessionPendingIntent());
            } else {
                MusicListenerService.performControl(getContext(), method);
            }
        }
        return res;
    }

    @Override public String getType(Uri uri) { return "vnd.android.cursor.item/vnd.ashwithkumar.musicstate"; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
