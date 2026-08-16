package com.percy.typhoto;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** 按原视频 URI 保存可继续编辑的标注工程、背景音乐和最近导出结果。 */
public final class VideoEditStore {
    private static final String PREFS = "ty_video_edit_projects";
    private static final String JSON = "json|";
    private static final String MUSIC = "music|";
    private static final String OUTPUT = "output|";
    private static final String ROTATION = "rotation|";
    private static final String TRIM_START = "trim_start|";
    private static final String TRIM_END = "trim_end|";
    private static final String CROP_LEFT = "crop_left|";
    private static final String CROP_TOP = "crop_top|";
    private static final String CROP_RIGHT = "crop_right|";
    private static final String CROP_BOTTOM = "crop_bottom|";

    public static final class Project {
        @Nullable public final String annotationsJson;
        @Nullable public final Uri musicUri;
        @Nullable public final Uri outputUri;
        public final int rotationDegrees;
        public final long trimStartMs;
        public final long trimEndMs;
        public final float cropLeft;
        public final float cropTop;
        public final float cropRight;
        public final float cropBottom;

        private Project(
                @Nullable String annotationsJson,
                @Nullable Uri musicUri,
                @Nullable Uri outputUri,
                int rotationDegrees,
                long trimStartMs,
                long trimEndMs,
                float cropLeft,
                float cropTop,
                float cropRight,
                float cropBottom) {
            this.annotationsJson = annotationsJson;
            this.musicUri = musicUri;
            this.outputUri = outputUri;
            this.rotationDegrees = normalizeRotation(rotationDegrees);
            this.trimStartMs = Math.max(0L, trimStartMs);
            this.trimEndMs = trimEndMs;
            float[] crop = normalizeCrop(
                    cropLeft, cropTop, cropRight, cropBottom);
            this.cropLeft = crop[0];
            this.cropTop = crop[1];
            this.cropRight = crop[2];
            this.cropBottom = crop[3];
        }
    }

    private VideoEditStore() {
    }

    @NonNull
    public static Project load(@NonNull Context context, @NonNull Uri sourceUri) {
        SharedPreferences preferences = preferences(context);
        String key = sourceUri.toString();
        return new Project(
                preferences.getString(JSON + key, null),
                parse(preferences.getString(MUSIC + key, null)),
                parse(preferences.getString(OUTPUT + key, null)),
                preferences.getInt(ROTATION + key, 0),
                preferences.getLong(TRIM_START + key, 0L),
                preferences.getLong(TRIM_END + key, Long.MAX_VALUE),
                preferences.getFloat(CROP_LEFT + key, 0f),
                preferences.getFloat(CROP_TOP + key, 0f),
                preferences.getFloat(CROP_RIGHT + key, 1f),
                preferences.getFloat(CROP_BOTTOM + key, 1f));
    }

    public static boolean save(
            @NonNull Context context,
            @NonNull Uri sourceUri,
            @NonNull String annotationsJson,
            @Nullable Uri musicUri,
            @NonNull Uri outputUri,
            int rotationDegrees,
            long trimStartMs,
            long trimEndMs,
            float cropLeft,
            float cropTop,
            float cropRight,
            float cropBottom) {
        String key = sourceUri.toString();
        float[] crop = normalizeCrop(
                cropLeft, cropTop, cropRight, cropBottom);
        SharedPreferences.Editor editor = preferences(context).edit()
                .putString(JSON + key, annotationsJson)
                .putString(OUTPUT + key, outputUri.toString())
                .putInt(ROTATION + key, normalizeRotation(rotationDegrees))
                .putLong(TRIM_START + key, Math.max(0L, trimStartMs))
                .putLong(TRIM_END + key, trimEndMs)
                .putFloat(CROP_LEFT + key, crop[0])
                .putFloat(CROP_TOP + key, crop[1])
                .putFloat(CROP_RIGHT + key, crop[2])
                .putFloat(CROP_BOTTOM + key, crop[3]);
        if (musicUri == null) {
            editor.remove(MUSIC + key);
        } else {
            editor.putString(MUSIC + key, musicUri.toString());
        }
        return editor.commit();
    }

    private static int normalizeRotation(int rotationDegrees) {
        int normalized = rotationDegrees % 360;
        if (normalized < 0) {
            normalized += 360;
        }
        return (normalized / 90) * 90;
    }

    private static float[] normalizeCrop(
            float left,
            float top,
            float right,
            float bottom) {
        if (!Float.isFinite(left)
                || !Float.isFinite(top)
                || !Float.isFinite(right)
                || !Float.isFinite(bottom)) {
            return new float[]{0f, 0f, 1f, 1f};
        }
        float safeLeft = Math.max(0f, Math.min(0.98f, left));
        float safeTop = Math.max(0f, Math.min(0.98f, top));
        float safeRight = Math.max(
                safeLeft + 0.02f, Math.min(1f, right));
        float safeBottom = Math.max(
                safeTop + 0.02f, Math.min(1f, bottom));
        return new float[]{safeLeft, safeTop, safeRight, safeBottom};
    }

    @Nullable
    private static Uri parse(@Nullable String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Uri.parse(value);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
