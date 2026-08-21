package com.percy.typhoto;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.annotation.Nullable;

/** 保存照片工程选用的背景音乐及最近生成的音乐照片视频。 */
public final class PhotoMusicStore {
    public static final long DEFAULT_DURATION_MS = 5_000L;
    public static final long MIN_DURATION_MS = 1_000L;
    public static final long MAX_DURATION_MS = 600_000L;

    private static final String PREFS = "ty_photo_music_projects";
    private static final String MUSIC = "music|";
    private static final String OUTPUT = "output|";
    private static final String DURATION = "duration|";

    private PhotoMusicStore() {
    }

    @Nullable
    public static Uri loadMusic(Context context, Uri photoUri) {
        return parse(preferences(context).getString(MUSIC + photoUri, null));
    }

    @Nullable
    public static Uri loadOutput(Context context, Uri photoUri) {
        return parse(preferences(context).getString(OUTPUT + photoUri, null));
    }

    public static long loadDurationMs(Context context, Uri photoUri) {
        return clampDuration(preferences(context).getLong(
                DURATION + photoUri, DEFAULT_DURATION_MS));
    }

    public static boolean save(
            Context context,
            Uri photoUri,
            Uri musicUri,
            Uri outputUri,
            long durationMs) {
        return preferences(context).edit()
                .putString(MUSIC + photoUri, musicUri.toString())
                .putString(OUTPUT + photoUri, outputUri.toString())
                .putLong(DURATION + photoUri, clampDuration(durationMs))
                .commit();
    }

    /**
     * 清除背景音乐工程状态，但保留照片生成音乐 MP4 时采用的显示时长。
     */
    public static boolean clearMusic(Context context, Uri photoUri, long durationMs) {
        return preferences(context).edit()
                .remove(MUSIC + photoUri)
                .remove(OUTPUT + photoUri)
                .putLong(DURATION + photoUri, clampDuration(durationMs))
                .commit();
    }

    public static boolean clear(Context context, Uri photoUri) {
        return preferences(context).edit()
                .remove(MUSIC + photoUri)
                .remove(OUTPUT + photoUri)
                .remove(DURATION + photoUri)
                .commit();
    }

    private static long clampDuration(long durationMs) {
        return Math.max(MIN_DURATION_MS, Math.min(MAX_DURATION_MS, durationMs));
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
