package com.percy.typhoto;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 可复用的可视化裁剪遮罩。
 *
 * <p>裁剪框坐标以内容区域的 0..1 归一化坐标保存，因此同一组参数可以同时用于
 * 照片位图裁剪、视频预览以及 Media3 导出。</p>
 */
public final class CropOverlayView extends View {
    private static final int NONE = 0;
    private static final int TOP_LEFT = 1;
    private static final int TOP_RIGHT = 2;
    private static final int BOTTOM_RIGHT = 3;
    private static final int BOTTOM_LEFT = 4;
    private static final int MOVE = 5;

    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF contentBounds = new RectF();
    private final RectF cropBounds = new RectF();
    private final float density;

    private float contentAspectRatio = 1f;
    private float normalizedLeft;
    private float normalizedTop;
    private float normalizedRight = 1f;
    private float normalizedBottom = 1f;
    private boolean guideMode;
    private int dragTarget = NONE;
    private float lastX;
    private float lastY;

    public CropOverlayView(Context context) {
        this(context, null);
    }

    public CropOverlayView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CropOverlayView(
            Context context,
            @Nullable AttributeSet attrs,
            int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        setClickable(true);
        setFocusable(true);
        setContentDescription("拖动四个角调整裁剪区域");

        dimPaint.setColor(0xB3000000);
        dimPaint.setStyle(Paint.Style.FILL);

        borderPaint.setColor(Color.WHITE);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(dp(2f));

        gridPaint.setColor(0xBFFFFFFF);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(dp(1f));

        handlePaint.setColor(0xFF2161F5);
        handlePaint.setStyle(Paint.Style.FILL);
    }

    /**
     * 设置内容在控件中的宽高比。控件会按 fit-center 计算实际可裁剪区域。
     */
    public void setContentAspectRatio(float aspectRatio) {
        if (!Float.isFinite(aspectRatio) || aspectRatio <= 0f) {
            return;
        }
        contentAspectRatio = aspectRatio;
        updateBounds();
        invalidate();
    }

    /**
     * 设置归一化裁剪矩形，坐标范围为 0..1。
     */
    public void setCropNormalized(float left, float top, float right, float bottom) {
        float safeLeft = clamp(left, 0f, 0.98f);
        float safeTop = clamp(top, 0f, 0.98f);
        float safeRight = clamp(right, safeLeft + 0.02f, 1f);
        float safeBottom = clamp(bottom, safeTop + 0.02f, 1f);
        normalizedLeft = safeLeft;
        normalizedTop = safeTop;
        normalizedRight = safeRight;
        normalizedBottom = safeBottom;
        updateCropBounds();
        invalidate();
    }

    public void resetCrop() {
        setCropNormalized(0f, 0f, 1f, 1f);
    }

    /**
     * 只读引导模式仅显示最终保留区域，不显示可拖动角点和九宫格。
     */
    public void setGuideMode(boolean guideMode) {
        this.guideMode = guideMode;
        dragTarget = NONE;
        invalidate();
    }

    /**
     * 返回内容区域内的归一化裁剪矩形。
     */
    @NonNull
    public RectF getCropNormalized() {
        updateNormalizedFromBounds();
        return new RectF(
                normalizedLeft,
                normalizedTop,
                normalizedRight,
                normalizedBottom);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateBounds();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (contentBounds.isEmpty() || cropBounds.isEmpty()) {
            return;
        }

        canvas.drawRect(0f, 0f, getWidth(), cropBounds.top, dimPaint);
        canvas.drawRect(
                0f, cropBounds.bottom, getWidth(), getHeight(), dimPaint);
        canvas.drawRect(
                0f, cropBounds.top, cropBounds.left, cropBounds.bottom, dimPaint);
        canvas.drawRect(
                cropBounds.right, cropBounds.top,
                getWidth(), cropBounds.bottom, dimPaint);

        canvas.drawRect(cropBounds, borderPaint);
        if (guideMode) {
            return;
        }
        float oneThirdWidth = cropBounds.width() / 3f;
        float oneThirdHeight = cropBounds.height() / 3f;
        canvas.drawLine(
                cropBounds.left + oneThirdWidth,
                cropBounds.top,
                cropBounds.left + oneThirdWidth,
                cropBounds.bottom,
                gridPaint);
        canvas.drawLine(
                cropBounds.left + oneThirdWidth * 2f,
                cropBounds.top,
                cropBounds.left + oneThirdWidth * 2f,
                cropBounds.bottom,
                gridPaint);
        canvas.drawLine(
                cropBounds.left,
                cropBounds.top + oneThirdHeight,
                cropBounds.right,
                cropBounds.top + oneThirdHeight,
                gridPaint);
        canvas.drawLine(
                cropBounds.left,
                cropBounds.top + oneThirdHeight * 2f,
                cropBounds.right,
                cropBounds.top + oneThirdHeight * 2f,
                gridPaint);

        float handleRadius = dp(7f);
        canvas.drawCircle(cropBounds.left, cropBounds.top, handleRadius, handlePaint);
        canvas.drawCircle(cropBounds.right, cropBounds.top, handleRadius, handlePaint);
        canvas.drawCircle(cropBounds.right, cropBounds.bottom, handleRadius, handlePaint);
        canvas.drawCircle(cropBounds.left, cropBounds.bottom, handleRadius, handlePaint);
    }

    @Override
    public boolean onTouchEvent(@NonNull MotionEvent event) {
        if (!isEnabled() || contentBounds.isEmpty()) {
            return false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                && !contentBounds.contains(event.getX(), event.getY())) {
            return false;
        }
        float x = clamp(event.getX(), contentBounds.left, contentBounds.right);
        float y = clamp(event.getY(), contentBounds.top, contentBounds.bottom);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragTarget = findTarget(x, y);
                lastX = x;
                lastY = y;
                return dragTarget != NONE;
            case MotionEvent.ACTION_MOVE:
                if (dragTarget == NONE) {
                    return false;
                }
                moveTarget(x, y);
                lastX = x;
                lastY = y;
                updateNormalizedFromBounds();
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                if (dragTarget == NONE) {
                    return false;
                }
                moveTarget(x, y);
                updateNormalizedFromBounds();
                dragTarget = NONE;
                performClick();
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragTarget = NONE;
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private int findTarget(float x, float y) {
        float hitRadius = dp(34f);
        float bestDistance = Float.MAX_VALUE;
        int best = NONE;
        float[][] corners = {
                {cropBounds.left, cropBounds.top},
                {cropBounds.right, cropBounds.top},
                {cropBounds.right, cropBounds.bottom},
                {cropBounds.left, cropBounds.bottom}
        };
        for (int index = 0; index < corners.length; index++) {
            float dx = x - corners[index][0];
            float dy = y - corners[index][1];
            float distance = (float) Math.hypot(dx, dy);
            if (distance <= hitRadius && distance < bestDistance) {
                bestDistance = distance;
                best = index + 1;
            }
        }
        if (best != NONE) {
            return best;
        }
        return cropBounds.contains(x, y) ? MOVE : NONE;
    }

    private void moveTarget(float x, float y) {
        float minWidth = Math.min(dp(72f), contentBounds.width() * 0.35f);
        float minHeight = Math.min(dp(72f), contentBounds.height() * 0.35f);
        if (dragTarget == MOVE) {
            float dx = x - lastX;
            float dy = y - lastY;
            dx = clamp(
                    dx,
                    contentBounds.left - cropBounds.left,
                    contentBounds.right - cropBounds.right);
            dy = clamp(
                    dy,
                    contentBounds.top - cropBounds.top,
                    contentBounds.bottom - cropBounds.bottom);
            cropBounds.offset(dx, dy);
            return;
        }
        if (dragTarget == TOP_LEFT || dragTarget == BOTTOM_LEFT) {
            cropBounds.left = clamp(
                    x, contentBounds.left, cropBounds.right - minWidth);
        } else {
            cropBounds.right = clamp(
                    x, cropBounds.left + minWidth, contentBounds.right);
        }
        if (dragTarget == TOP_LEFT || dragTarget == TOP_RIGHT) {
            cropBounds.top = clamp(
                    y, contentBounds.top, cropBounds.bottom - minHeight);
        } else {
            cropBounds.bottom = clamp(
                    y, cropBounds.top + minHeight, contentBounds.bottom);
        }
    }

    private void updateBounds() {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            contentBounds.setEmpty();
            cropBounds.setEmpty();
            return;
        }
        float viewAspect = width / (float) height;
        if (contentAspectRatio >= viewAspect) {
            float contentHeight = width / contentAspectRatio;
            float top = (height - contentHeight) * 0.5f;
            contentBounds.set(0f, top, width, top + contentHeight);
        } else {
            float contentWidth = height * contentAspectRatio;
            float left = (width - contentWidth) * 0.5f;
            contentBounds.set(left, 0f, left + contentWidth, height);
        }
        updateCropBounds();
    }

    private void updateCropBounds() {
        if (contentBounds.isEmpty()) {
            return;
        }
        cropBounds.set(
                contentBounds.left + normalizedLeft * contentBounds.width(),
                contentBounds.top + normalizedTop * contentBounds.height(),
                contentBounds.left + normalizedRight * contentBounds.width(),
                contentBounds.top + normalizedBottom * contentBounds.height());
    }

    private void updateNormalizedFromBounds() {
        if (contentBounds.isEmpty()) {
            return;
        }
        normalizedLeft = clamp(
                (cropBounds.left - contentBounds.left) / contentBounds.width(),
                0f,
                1f);
        normalizedTop = clamp(
                (cropBounds.top - contentBounds.top) / contentBounds.height(),
                0f,
                1f);
        normalizedRight = clamp(
                (cropBounds.right - contentBounds.left) / contentBounds.width(),
                0f,
                1f);
        normalizedBottom = clamp(
                (cropBounds.bottom - contentBounds.top) / contentBounds.height(),
                0f,
                1f);
    }

    private float dp(float value) {
        return value * density;
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
