package com.ashwithkumar.tvcursor;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Status and remote-controls reference for TV Mouse Cursor. */
public class MainActivity extends Activity {
    private TextView statusView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (36 * d);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setBackgroundColor(0xFF0E1015);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);

        statusView = new TextView(this);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusView.setPadding(0, (int) (10 * d), 0, (int) (18 * d));

        TextView help = new TextView(this);
        help.setTextColor(0xFFB8C0CC);
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        help.setLineSpacing(4f * d, 1f);
        help.setText("Controls inside Chrome:\n"
                + "• D-Pad Arrows: Move cursor (hold to glide; scrolls at top/bottom edge)\n"
                + "• OK / Select: Click web link (hold for right-click / link menu)\n"
                + "• Channel Up / Down: Scroll page up / down\n"
                + "• Menu button: Pause or resume cursor anytime\n"
                + "• On-screen keyboard automatically restores normal D-Pad while typing");
        help.setPadding(0, 0, 0, (int) (22 * d));

        Button btnSettings = new Button(this);
        btnSettings.setText("Open Accessibility Settings");
        btnSettings.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Exception ignored) {}
        });

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        root.addView(title);
        root.addView(statusView);
        root.addView(help);
        root.addView(btnSettings, btnLp);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean on = CursorService.isRunning();
        statusView.setText(on ? "Status: Active (auto-enables inside Chrome)" : "Status: Disabled — turn on TV Mouse Cursor in Accessibility");
        statusView.setTextColor(on ? 0xFF4ADE80 : 0xFFF87171);
    }
}
