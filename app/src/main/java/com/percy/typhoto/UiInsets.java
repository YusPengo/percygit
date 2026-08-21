package com.percy.typhoto;

import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/** Android 15 全面屏下，将内容限制在状态栏、挖孔和导航栏之外。 */
public final class UiInsets {
    private UiInsets() {
    }

    public static void applySafeDrawing(View root) {
        final int left = root.getPaddingLeft();
        final int top = root.getPaddingTop();
        final int right = root.getPaddingRight();
        final int bottom = root.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            Insets safe = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(
                    left + safe.left,
                    top + safe.top,
                    right + safe.right,
                    bottom + safe.bottom);
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(root);
    }
}
