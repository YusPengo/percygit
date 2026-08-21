package com.percy.typhoto;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

public final class ScanDocumentFrameView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public ScanDocumentFrameView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        paint.setColor(0xFF00E53D);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(4));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        // CameraX 通过 PreviewView ViewPort 将输出裁成与预览相同的画面；
        // 四角贴近 ViewPort 边界，确保保存页面与绿色框选区域一致。
        float inset = dp(3);
        float length = dp(48);
        float right = getWidth() - inset;
        float bottom = getHeight() - inset;
        canvas.drawLine(inset, inset, inset + length, inset, paint);
        canvas.drawLine(inset, inset, inset, inset + length, paint);
        canvas.drawLine(right, inset, right - length, inset, paint);
        canvas.drawLine(right, inset, right, inset + length, paint);
        canvas.drawLine(inset, bottom, inset + length, bottom, paint);
        canvas.drawLine(inset, bottom, inset, bottom - length, paint);
        canvas.drawLine(right, bottom, right - length, bottom, paint);
        canvas.drawLine(right, bottom, right, bottom - length, paint);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
