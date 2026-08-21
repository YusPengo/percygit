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

import java.util.Locale;

/** 带上下刻度的竖向相机调节标尺，用于曝光补偿和变焦倍率。 */
public final class VerticalScaleSliderView extends View {
    public interface OnValueChangedListener {
        void onValueChanged(float value, boolean fromUser);
    }

    public interface ValueFormatter {
        @NonNull String format(float value);
    }

    private static final int TICK_COUNT = 10;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF thumbRect = new RectF();
    private float minimum;
    private float maximum = 1f;
    private float value;
    private float trackTop;
    private float trackBottom;
    private String label = "";
    private ValueFormatter formatter = current ->
            String.format(Locale.CHINA, "%.1f", current);
    private OnValueChangedListener listener;

    public VerticalScaleSliderView(Context context) {
        this(context, null);
    }

    public VerticalScaleSliderView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public VerticalScaleSliderView(
            Context context,
            @Nullable AttributeSet attrs,
            int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setFocusable(true);
        setClickable(true);
        setMinimumWidth(Math.round(dp(32)));
        setMinimumHeight(Math.round(dp(80)));
    }

    public void setLabel(@NonNull String value) {
        label = value;
        updateDescription();
        invalidate();
    }

    public void setValueFormatter(@NonNull ValueFormatter valueFormatter) {
        formatter = valueFormatter;
        updateDescription();
        invalidate();
    }

    public void setOnValueChangedListener(@Nullable OnValueChangedListener valueListener) {
        listener = valueListener;
    }

    public void setRange(float min, float max, float current) {
        if (!Float.isFinite(min) || !Float.isFinite(max) || max < min) {
            minimum = 0f;
            maximum = 1f;
            value = 0f;
            setEnabled(false);
        } else if (Math.abs(max - min) < 0.0001f) {
            minimum = min;
            maximum = max;
            value = min;
            setEnabled(false);
        } else {
            minimum = min;
            maximum = max;
            value = clamp(current);
            setEnabled(true);
        }
        updateDescription();
        invalidate();
    }

    public void setValue(float current) {
        setValueInternal(current, false);
    }

    public float getValue() {
        return value;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float centerX = width * 0.48f;
        trackTop = dp(17);
        trackBottom = Math.max(trackTop + dp(24), getHeight() - dp(17));
        int muted = isEnabled() ? Color.rgb(102, 112, 133) : Color.rgb(208, 213, 221);
        int active = isEnabled() ? Color.rgb(21, 94, 239) : Color.rgb(152, 162, 179);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(muted);
        canvas.drawLine(centerX, trackTop, centerX, trackBottom, paint);

        for (int index = 0; index <= TICK_COUNT; index++) {
            float fraction = index / (float) TICK_COUNT;
            float y = trackBottom - fraction * (trackBottom - trackTop);
            float tickLength = dp(index % 5 == 0 ? 8 : 5);
            paint.setStrokeWidth(index % 5 == 0 ? dp(1.5f) : dp(1));
            canvas.drawLine(centerX, y, centerX + tickLength, y, paint);
        }

        float fraction = maximum <= minimum
                ? 0f
                : (value - minimum) / (maximum - minimum);
        float thumbY = trackBottom - fraction * (trackBottom - trackTop);
        float thumbRadius = dp(5);
        thumbRect.set(
                centerX - thumbRadius,
                thumbY - thumbRadius,
                centerX + thumbRadius,
                thumbY + thumbRadius);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(active);
        canvas.drawOval(thumbRect, paint);

        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(sp(7.5f));
        paint.setColor(isEnabled() ? Color.rgb(16, 24, 40) : muted);
        canvas.drawText(label, width / 2f, sp(8f), paint);
        canvas.drawText(formatter.format(value), width / 2f, getHeight() - dp(3), paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            getParent().requestDisallowInterceptTouchEvent(true);
            setPressed(true);
            updateFromTouch(event.getY());
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            updateFromTouch(event.getY());
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            updateFromTouch(event.getY());
            setPressed(false);
            getParent().requestDisallowInterceptTouchEvent(false);
            performClick();
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            setPressed(false);
            getParent().requestDisallowInterceptTouchEvent(false);
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private void updateFromTouch(float y) {
        if (trackBottom <= trackTop) {
            trackTop = dp(17);
            trackBottom = Math.max(trackTop + dp(24), getHeight() - dp(17));
        }
        float fraction = (trackBottom - y) / Math.max(1f, trackBottom - trackTop);
        fraction = Math.max(0f, Math.min(1f, fraction));
        setValueInternal(minimum + fraction * (maximum - minimum), true);
    }

    private void setValueInternal(float current, boolean fromUser) {
        float next = clamp(current);
        if (Math.abs(next - value) < 0.0001f) {
            return;
        }
        value = next;
        updateDescription();
        invalidate();
        if (listener != null) {
            listener.onValueChanged(value, fromUser);
        }
    }

    private float clamp(float current) {
        if (!Float.isFinite(current)) {
            return minimum;
        }
        return Math.max(minimum, Math.min(maximum, current));
    }

    private void updateDescription() {
        setContentDescription(label + " " + formatter.format(value));
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }
}
