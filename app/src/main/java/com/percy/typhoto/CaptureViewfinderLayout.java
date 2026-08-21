package com.percy.typhoto;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** 将拍摄预览限制为 16:9 或 9:16，保证预览 ViewPort 与照片、视频输出比例一致。 */
public final class CaptureViewfinderLayout extends FrameLayout {
    private boolean portraitMode;

    public CaptureViewfinderLayout(@NonNull Context context) {
        super(context);
    }

    public CaptureViewfinderLayout(
            @NonNull Context context,
            @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public CaptureViewfinderLayout(
            @NonNull Context context,
            @Nullable AttributeSet attrs,
            int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setPortraitMode(boolean portraitMode) {
        if (this.portraitMode == portraitMode) {
            return;
        }
        this.portraitMode = portraitMode;
        requestLayout();
    }

    public boolean isPortraitMode() {
        return portraitMode;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int availableWidth = MeasureSpec.getSize(widthMeasureSpec);
        int availableHeight = MeasureSpec.getSize(heightMeasureSpec);
        if (availableWidth <= 0 || availableHeight <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        float aspectWidth = portraitMode ? 9f : 16f;
        float aspectHeight = portraitMode ? 16f : 9f;
        int targetWidth = availableWidth;
        int targetHeight = Math.round(targetWidth * aspectHeight / aspectWidth);
        if (targetHeight > availableHeight) {
            targetHeight = availableHeight;
            targetWidth = Math.round(targetHeight * aspectWidth / aspectHeight);
        }

        int exactWidth = MeasureSpec.makeMeasureSpec(targetWidth, MeasureSpec.EXACTLY);
        int exactHeight = MeasureSpec.makeMeasureSpec(targetHeight, MeasureSpec.EXACTLY);
        super.onMeasure(exactWidth, exactHeight);

        // FrameLayout 在精确尺寸下会完成子 View 测量；这里额外保证 MATCH_PARENT 子项一致。
        for (int index = 0; index < getChildCount(); index++) {
            View child = getChildAt(index);
            if (child.getVisibility() != GONE) {
                measureChildWithMargins(child, exactWidth, 0, exactHeight, 0);
            }
        }
    }
}
