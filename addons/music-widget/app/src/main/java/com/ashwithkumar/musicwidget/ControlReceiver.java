package com.ashwithkumar.musicwidget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles remote transport commands sent via broadcast. */
public class ControlReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String cmd = intent.getStringExtra("cmd");
        if (cmd != null) {
            MusicListenerService.performControl(context.getApplicationContext(), cmd);
        }
    }
}
