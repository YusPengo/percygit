package com.percy.typhoto;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public final class ObjectRecognitionOverlayView extends View {
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint detectionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF normalizedBounds = new RectF();
    private final RectF drawBounds = new RectF();
    private boolean hasDetection;

    public ObjectRecognitionOverlayView(@NonNull Context context) {
        this(context, null);
    }

    public ObjectRecognitionOverlayView(
            @NonNull Context context,
            @Nullable AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        cornerPaint.setColor(Color.rgb(20, 235, 38));
        cornerPaint.setStrokeWidth(4f * density);
        cornerPaint.setStrokeCap(Paint.Cap.SQUARE);
        cornerPaint.setStyle(Paint.Style.STROKE);
        detectionPaint.setColor(Color.rgb(255, 193, 7));
        detectionPaint.setStrokeWidth(3f * density);
        detectionPaint.setStyle(Paint.Style.STROKE);
        detectionPaint.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setDetection(@Nullable Rect bounds, int sourceWidth, int sourceHeight) {
        if (bounds == null || sourceWidth <= 0 || sourceHeight <= 0) {
            clearDetection();
            return;
        }
        normalizedBounds.set(
                clamp(bounds.left / (float) sourceWidth),
                clamp(bounds.top / (float) sourceHeight),
                clamp(bounds.right / (float) sourceWidth),
                clamp(bounds.bottom / (float) sourceHeight));
        hasDetection = normalizedBounds.width() > 0.01f && normalizedBounds.height() > 0.01f;
        invalidate();
    }

    public void showCentralDetection() {
        normalizedBounds.set(0.16f, 0.12f, 0.84f, 0.88f);
        hasDetection = true;
        invalidate();
    }

    public void clearDetection() {
        hasDetection = false;
        normalizedBounds.setEmpty();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float inset = 3f * density;
        float length = Math.min(34f * density, Math.min(getWidth(), getHeight()) / 3f);
        float right = getWidth() - inset;
        float bottom = getHeight() - inset;
        canvas.drawLine(inset, inset, inset + length, inset, cornerPaint);
        canvas.drawLine(inset, inset, inset, inset + length, cornerPaint);
        canvas.drawLine(right - length, inset, right, inset, cornerPaint);
        canvas.drawLine(right, inset, right, inset + length, cornerPaint);
        canvas.drawLine(inset, bottom, inset + length, bottom, cornerPaint);
        canvas.drawLine(inset, bottom - length, inset, bottom, cornerPaint);
        canvas.drawLine(right - length, bottom, right, bottom, cornerPaint);
        canvas.drawLine(right, bottom - length, right, bottom, cornerPaint);

        if (hasDetection) {
            drawBounds.set(
                    normalizedBounds.left * getWidth(),
                    normalizedBounds.top * getHeight(),
                    normalizedBounds.right * getWidth(),
                    normalizedBounds.bottom * getHeight());
            float padding = 5f * density;
            drawBounds.inset(-padding, -padding);
            drawBounds.intersect(inset, inset, right, bottom);
            canvas.drawOval(drawBounds, detectionPaint);
        }
    }

    private static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
