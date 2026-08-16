package com.percy.typhoto;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 将短按与按住动作分离。移动超过系统触摸阈值、多指触摸、视图分离均会取消。
 */
public final class HoldActionHelper {
    public static final long HOLD_DURATION_MS = 2_000L;

    private HoldActionHelper() {
    }

    @NonNull
    public static Binding attach(@NonNull View view) {
        return new Binding(view, HOLD_DURATION_MS);
    }

    @NonNull
    public static Binding attach(
            @NonNull View view,
            @Nullable Runnable clickAction,
            @Nullable Runnable holdAction) {
        return attach(view, clickAction, holdAction, HOLD_DURATION_MS);
    }

    @NonNull
    public static Binding attach(
            @NonNull View view,
            @Nullable Runnable clickAction,
            @Nullable Runnable holdAction,
            long holdDurationMs) {
        if (holdDurationMs <= 0L) {
            throw new IllegalArgumentException("holdDurationMs must be positive");
        }
        Binding binding = new Binding(view, holdDurationMs);
        binding.setActions(clickAction, holdAction);
        return binding;
    }

    public static final class Binding
            implements View.OnTouchListener, View.OnAttachStateChangeListener {
        private final View view;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final int touchSlop;
        private final long holdDurationMs;

        @Nullable
        private Runnable clickAction;
        @Nullable
        private Runnable holdAction;
        @Nullable
        private Runnable pendingHold;
        private long downAt;
        private float downX;
        private float downY;
        private boolean pointerDown;
        private boolean moved;
        private boolean holdTriggered;
        private boolean released;

        private Binding(@NonNull View view, long holdDurationMs) {
            this.view = view;
            this.holdDurationMs = holdDurationMs;
            touchSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
            view.setOnTouchListener(this);
            view.addOnAttachStateChangeListener(this);
        }

        public void setActions(
                @Nullable Runnable clickAction,
                @Nullable Runnable holdAction) {
            cancel();
            this.clickAction = clickAction;
            this.holdAction = holdAction;
            view.setClickable(clickAction != null || holdAction != null);
            view.setOnClickListener(clickAction == null
                    ? null
                    : ignored -> {
                        Runnable action = this.clickAction;
                        if (!released && action != null) {
                            action.run();
                        }
                    });
        }

        public void cancel() {
            cancelPendingHold();
            pointerDown = false;
            moved = false;
            holdTriggered = false;
            view.setPressed(false);
        }

        public void release() {
            if (released) {
                return;
            }
            cancel();
            released = true;
            clickAction = null;
            holdAction = null;
            view.setOnTouchListener(null);
            view.setOnClickListener(null);
            view.removeOnAttachStateChangeListener(this);
        }

        @Override
        @SuppressLint("ClickableViewAccessibility")
        public boolean onTouch(View target, MotionEvent event) {
            if (released) {
                return true;
            }
            if (!target.isEnabled()) {
                cancel();
                return true;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    beginHold(target, event);
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    moved = true;
                    cancelPendingHold();
                    target.setPressed(false);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (event.getPointerCount() > 1
                            || Math.abs(event.getRawX() - downX) > touchSlop
                            || Math.abs(event.getRawY() - downY) > touchSlop) {
                        moved = true;
                        cancelPendingHold();
                        target.setPressed(false);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    finishHold(target, event);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    cancel();
                    return true;
                default:
                    return true;
            }
        }

        private void beginHold(View target, MotionEvent event) {
            cancel();
            pointerDown = true;
            downAt = event.getEventTime();
            downX = event.getRawX();
            downY = event.getRawY();
            target.setPressed(true);
            scheduleHoldAt(downAt + holdDurationMs);
        }

        private void scheduleHoldAt(long triggerAt) {
            pendingHold = new Runnable() {
                @Override
                public void run() {
                    if (pendingHold != this || released || !pointerDown || moved) {
                        return;
                    }
                    long remaining = triggerAt - SystemClock.uptimeMillis();
                    if (remaining > 0L) {
                        handler.postAtTime(this, triggerAt);
                        return;
                    }
                    pendingHold = null;
                    triggerHold();
                }
            };
            handler.postAtTime(pendingHold, triggerAt);
        }

        private void finishHold(View target, MotionEvent event) {
            if (pointerDown
                    && !moved
                    && !holdTriggered
                    && event.getEventTime() - downAt >= holdDurationMs) {
                // 即使主线程繁忙导致延迟任务尚未执行，也按实际按压时长判定长按。
                triggerHold();
            }
            cancelPendingHold();
            target.setPressed(false);
            boolean shouldClick = pointerDown && !moved && !holdTriggered;
            pointerDown = false;
            moved = false;
            holdTriggered = false;
            if (shouldClick) {
                target.performClick();
            }
        }

        private void triggerHold() {
            Runnable action = holdAction;
            if (released
                    || !view.isEnabled()
                    || !pointerDown
                    || moved
                    || holdTriggered
                    || action == null) {
                return;
            }
            holdTriggered = true;
            view.setPressed(false);
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            action.run();
        }

        private void cancelPendingHold() {
            if (pendingHold != null) {
                handler.removeCallbacks(pendingHold);
                pendingHold = null;
            }
        }

        @Override
        public void onViewAttachedToWindow(View attachedView) {
            // 无需恢复；新的 ACTION_DOWN 会重新计时。
        }

        @Override
        public void onViewDetachedFromWindow(View detachedView) {
            cancel();
        }
    }
}
