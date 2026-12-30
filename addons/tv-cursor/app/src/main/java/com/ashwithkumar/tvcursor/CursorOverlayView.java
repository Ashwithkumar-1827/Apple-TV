package com.ashwithkumar.tvcursor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** Sleek pointer overlay with click ripple, tip halo, and optional button-focus highlight box. */
final class CursorOverlayView extends View {
    private final float density;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrowPath = new Path();
    private final RectF focusRect = new RectF();
    private final RectF badgeRect = new RectF();

    private float cursorX;
    private float cursorY;
    private float cursorScale = 1f;
    private boolean cursorVisible;
    private boolean focusVisible;
    private long pulseStartMs;
    private String badgeText;
    private long badgeUntilMs;

    CursorOverlayView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(0xFFFFFFFF);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(1.5f * density);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setColor(0xFF0E1117);

        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(0x45000000);

        haloFillPaint.setStyle(Paint.Style.FILL);
        haloFillPaint.setColor(0x2838BDF8);

        haloRimPaint.setStyle(Paint.Style.STROKE);
        haloRimPaint.setStrokeWidth(1.2f * density);
        haloRimPaint.setColor(0x70FFFFFF);

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(2.2f * density);

        focusFillPaint.setStyle(Paint.Style.FILL);
        focusFillPaint.setColor(0x1E38BDF8);

        focusStrokePaint.setStyle(Paint.Style.STROKE);
        focusStrokePaint.setStrokeWidth(2.4f * density);
        focusStrokePaint.setColor(0xE638BDF8);

        badgeBgPaint.setStyle(Paint.Style.FILL);
        badgeBgPaint.setColor(0xD914161C);

        badgeTextPaint.setColor(0xFFFFFFFF);
        badgeTextPaint.setTextSize(14f * density);
        badgeTextPaint.setTextAlign(Paint.Align.CENTER);

        buildModernPointer();
    }

    private void buildModernPointer() {
        float s = density;
        arrowPath.reset();
        // Sleek curved macOS/visionOS-inspired precision pointer; tip sits cleanly at (0, 0).
        arrowPath.moveTo(0.8f * s, 0.8f * s);
        arrowPath.cubicTo(0.2f * s, 0.2f * s, 0f, 1.0f * s, 0f, 2.2f * s);
        arrowPath.lineTo(0f, 18.2f * s);
        arrowPath.cubicTo(0f, 19.6f * s, 1.3f * s, 20.1f * s, 2.4f * s, 19.1f * s);
        arrowPath.lineTo(5.8f * s, 15.8f * s);
        arrowPath.lineTo(8.9f * s, 22.6f * s);
        arrowPath.cubicTo(9.3f * s, 23.4f * s, 10.2f * s, 23.7f * s, 11.0f * s, 23.3f * s);
        arrowPath.lineTo(12.2f * s, 22.7f * s);
        arrowPath.cubicTo(13.0f * s, 22.3f * s, 13.3f * s, 21.4f * s, 12.9f * s, 20.6f * s);
        arrowPath.lineTo(9.8f * s, 13.9f * s);
        arrowPath.lineTo(14.5f * s, 13.6f * s);
        arrowPath.cubicTo(15.9f * s, 13.5f * s, 16.4f * s, 12.0f * s, 15.3f * s, 11.0f * s);
        arrowPath.lineTo(2.0f * s, 1.2f * s);
        arrowPath.close();
    }

    void setCursorPosition(float x, float y, boolean visible) {
        cursorX = x;
        cursorY = y;
        cursorVisible = visible;
        if (!visible) focusVisible = false;
        invalidate();
    }

    void setHighlightRect(Rect rect, boolean visible) {
        if (visible && rect != null && !rect.isEmpty()) {
            float pad = 4f * density;
            focusRect.set(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad);
            focusVisible = true;
        } else {
            focusVisible = false;
        }
        invalidate();
    }

    void triggerClickPulse() {
        pulseStartMs = SystemClock.uptimeMillis();
        invalidate();
    }

    void showBadge(String text) {
        badgeText = text;
        badgeUntilMs = SystemClock.uptimeMillis() + 2000L;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        if (cursorVisible) {
            if (focusVisible && !focusRect.isEmpty()) {
                float r = Math.min(14f * density, Math.min(focusRect.width(), focusRect.height()) * 0.4f);
                canvas.drawRoundRect(focusRect, r, r, focusFillPaint);
                canvas.drawRoundRect(focusRect, r, r, focusStrokePaint);
            }

            float scale = 1f;
            if (pulseStartMs > 0) {
                long elapsed = now - pulseStartMs;
                if (elapsed < 300L) {
                    float t = elapsed / 300f;
                    scale = elapsed < 90L ? 0.86f : (0.86f + 0.14f * Math.min(1f, (elapsed - 90L) / 140f));
                    int alpha = (int) ((1f - t) * 235f);
                    ringPaint.setColor((alpha << 24) | 0x38BDF8);
                    canvas.drawCircle(cursorX, cursorY, (5f + 18f * t) * density, ringPaint);
                    postInvalidateOnAnimation();
                } else {
                    pulseStartMs = 0;
                }
            }
            cursorScale = scale;

            canvas.drawCircle(cursorX, cursorY, 4.5f * density, haloFillPaint);
            canvas.drawCircle(cursorX, cursorY, 4.5f * density, haloRimPaint);

            canvas.save();
            canvas.translate(cursorX + 1.4f * density, cursorY + 2.0f * density);
            canvas.scale(cursorScale, cursorScale);
            canvas.drawPath(arrowPath, shadowPaint);
            canvas.restore();

            canvas.save();
            canvas.translate(cursorX, cursorY);
            canvas.scale(cursorScale, cursorScale);
            canvas.drawPath(arrowPath, fillPaint);
            canvas.drawPath(arrowPath, strokePaint);
            canvas.restore();
        }

        if (badgeText != null && now < badgeUntilMs) {
            float tw = badgeTextPaint.measureText(badgeText);
            float padX = 16f * density;
            float h = 34f * density;
            float cx = getWidth() / 2f;
            float bottom = getHeight() - 36f * density;
            badgeRect.set(cx - tw / 2f - padX, bottom - h, cx + tw / 2f + padX, bottom);
            canvas.drawRoundRect(badgeRect, h / 2f, h / 2f, badgeBgPaint);
            Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
            float textY = badgeRect.centerY() - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(badgeText, cx, textY, badgeTextPaint);
            postInvalidateDelayed(120);
        } else {
            badgeText = null;
        }
    }
}
