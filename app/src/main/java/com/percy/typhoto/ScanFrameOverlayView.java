package com.percy.typhoto;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

public final class ScanFrameOverlayView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    public ScanFrameOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setColor(Color.rgb(20, 235, 38));
        paint.setStrokeWidth(getResources().getDisplayMetrics().density * 4);
        paint.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float p = 14 * getResources().getDisplayMetrics().density;
        float l = 42 * getResources().getDisplayMetrics().density;
        float w = getWidth(), h = getHeight();
        canvas.drawLine(p, p, p + l, p, paint); canvas.drawLine(p, p, p, p + l, paint);
        canvas.drawLine(w-p-l, p, w-p, p, paint); canvas.drawLine(w-p, p, w-p, p+l, paint);
        canvas.drawLine(p, h-p, p+l, h-p, paint); canvas.drawLine(p, h-p-l, p, h-p, paint);
        canvas.drawLine(w-p-l, h-p, w-p, h-p, paint); canvas.drawLine(w-p, h-p-l, w-p, h-p, paint);
        paint.setStrokeWidth(getResources().getDisplayMetrics().density);
        canvas.drawLine(p, h / 2f, w - p, h / 2f, paint);
        paint.setStrokeWidth(getResources().getDisplayMetrics().density * 4);
    }
}
