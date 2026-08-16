package com.percy.typhoto;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

/** 为应用自己的选项文案提供精确 2 秒按压改名和持久化。 */
public final class LabelRenameHelper {
    private static final String PREFS = "ty_custom_labels";
    private static final long HOLD_DURATION_MS = 2_000L;

    private LabelRenameHelper() {
    }

    public static String getDisplayName(
            Context context,
            String key,
            CharSequence defaultText) {
        SharedPreferences preferences =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String saved = preferences.getString(key, null);
        return TextUtils.isEmpty(saved) ? defaultText.toString() : saved;
    }

    public static void attach(Activity activity, TextView view, String key) {
        attach(activity, view, key, 20);
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void attach(Activity activity, TextView view, String key, int maxLength) {
        attach(activity, view, key, maxLength, null);
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void attach(
            Activity activity,
            TextView view,
            String key,
            int maxLength,
            Runnable onNameChanged) {
        CharSequence defaultText = view.getText();
        SharedPreferences preferences = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String saved = preferences.getString(key, null);
        if (!TextUtils.isEmpty(saved)) {
            view.setText(saved);
        }

        Handler handler = new Handler(Looper.getMainLooper());
        int touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        float[] down = new float[2];
        boolean[] triggered = new boolean[1];
        boolean[] moved = new boolean[1];
        Runnable[] pending = new Runnable[1];

        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View attachedView) {
                // 无需处理；延迟任务会再次确认窗口状态。
            }

            @Override
            public void onViewDetachedFromWindow(View detachedView) {
                cancel(handler, pending[0]);
                pending[0] = null;
                detachedView.setPressed(false);
            }
        });

        view.setOnTouchListener((target, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancel(handler, pending[0]);
                    down[0] = event.getRawX();
                    down[1] = event.getRawY();
                    triggered[0] = false;
                    moved[0] = false;
                    target.setPressed(true);
                    pending[0] = () -> {
                        if (!activity.isDestroyed()
                                && !activity.isFinishing()
                                && target.isAttachedToWindow()
                                && target.getWindowToken() != null) {
                            triggered[0] = true;
                            target.setPressed(false);
                            showRenameDialog(
                                    activity,
                                    view,
                                    key,
                                    defaultText,
                                    maxLength,
                                    preferences,
                                    onNameChanged);
                        }
                        pending[0] = null;
                    };
                    handler.postDelayed(pending[0], HOLD_DURATION_MS);
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    moved[0] = true;
                    target.setPressed(false);
                    cancel(handler, pending[0]);
                    pending[0] = null;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (event.getPointerCount() > 1
                            || Math.abs(event.getRawX() - down[0]) > touchSlop
                            || Math.abs(event.getRawY() - down[1]) > touchSlop) {
                        moved[0] = true;
                        target.setPressed(false);
                        cancel(handler, pending[0]);
                        pending[0] = null;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    cancel(handler, pending[0]);
                    pending[0] = null;
                    target.setPressed(false);
                    if (!triggered[0] && !moved[0]) {
                        target.performClick();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    cancel(handler, pending[0]);
                    pending[0] = null;
                    target.setPressed(false);
                    return true;
                default:
                    return true;
            }
        });
    }

    private static void cancel(Handler handler, Runnable pending) {
        if (pending != null) {
            handler.removeCallbacks(pending);
        }
    }

    private static void showRenameDialog(
            Activity activity,
            TextView view,
            String key,
            CharSequence defaultText,
            int maxLength,
            SharedPreferences preferences,
            Runnable onNameChanged) {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setHint(R.string.rename_hint);
        input.setText(view.getText());
        input.setSelection(input.length());
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        int horizontal = dp(activity, 22);
        input.setPadding(horizontal, dp(activity, 8), horizontal, dp(activity, 8));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.rename_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.restore_default, null)
                .setPositiveButton(R.string.confirm, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                String value = input.getText().toString().trim();
                if (value.isEmpty()) {
                    Toast.makeText(activity, R.string.name_empty, Toast.LENGTH_SHORT).show();
                    return;
                }
                preferences.edit().putString(key, value).apply();
                view.setText(value);
                notifyNameChanged(onNameChanged);
                dialog.dismiss();
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(button -> {
                preferences.edit().remove(key).apply();
                view.setText(defaultText);
                notifyNameChanged(onNameChanged);
                dialog.dismiss();
            });
            input.requestFocus();
            dialog.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        });
        dialog.show();
    }

    private static void notifyNameChanged(Runnable onNameChanged) {
        if (onNameChanged != null) {
            onNameChanged.run();
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
