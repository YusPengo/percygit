package com.percy.typhoto;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** 拍摄中心绿色四角取景框；实际保存范围由同尺寸 PreviewView 的 ViewPort 决定。 */
public final class CaptureFrameOverlayView extends View {
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float insetPx;
    private final float cornerLengthPx;

    public CaptureFrameOverlayView(@NonNull Context context) {
        this(context, null);
    }

    public CaptureFrameOverlayView(
            @NonNull Context context,
            @Nullable AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        insetPx = 3f * density;
        cornerLengthPx = 34f * density;
        cornerPaint.setColor(Color.rgb(20, 235, 38));
        cornerPaint.setStrokeWidth(4f * density);
        cornerPaint.setStrokeCap(Paint.Cap.SQUARE);
        cornerPaint.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(false);
        setFocusable(false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = insetPx;
        float top = insetPx;
        float right = Math.max(left, getWidth() - insetPx);
        float bottom = Math.max(top, getHeight() - insetPx);
        float length = Math.min(cornerLengthPx, Math.min(right - left, bottom - top) / 3f);

        canvas.drawLine(left, top, left + length, top, cornerPaint);
        canvas.drawLine(left, top, left, top + length, cornerPaint);
        canvas.drawLine(right - length, top, right, top, cornerPaint);
        canvas.drawLine(right, top, right, top + length, cornerPaint);
        canvas.drawLine(left, bottom, left + length, bottom, cornerPaint);
        canvas.drawLine(left, bottom - length, left, bottom, cornerPaint);
        canvas.drawLine(right - length, bottom, right, bottom, cornerPaint);
        canvas.drawLine(right, bottom - length, right, bottom, cornerPaint);
    }
}
