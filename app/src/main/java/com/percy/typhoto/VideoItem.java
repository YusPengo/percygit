package com.percy.typhoto;

import android.net.Uri;

import androidx.annotation.NonNull;

public final class VideoItem implements MediaEntry {
    private final Uri uri;
    private final String displayName;
    private final long capturedAtMillis;
    private final long listOrderAtMillis;
    private final long durationMs;
    private final String mimeType;

    public VideoItem(
            @NonNull Uri uri,
            @NonNull String displayName,
            long capturedAtMillis,
            long durationMs,
            @NonNull String mimeType) {
        this(
                uri,
                displayName,
                capturedAtMillis,
                capturedAtMillis,
                durationMs,
                mimeType);
    }

    public VideoItem(
            @NonNull Uri uri,
            @NonNull String displayName,
            long capturedAtMillis,
            long listOrderAtMillis,
            long durationMs,
            @NonNull String mimeType) {
        this.uri = uri;
        this.displayName = displayName;
        this.capturedAtMillis = capturedAtMillis;
        this.listOrderAtMillis = listOrderAtMillis;
        this.durationMs = Math.max(0L, durationMs);
        this.mimeType = mimeType;
    }

    @Override
    public Kind getKind() {
        return Kind.VIDEO;
    }

    @Override
    public Uri getUri() {
        return uri;
    }

    @Override
    public Uri getOriginalUri() {
        return uri;
    }

    @Override
    public String getDisplayName() {
        return displayName;
    }

    @Override
    public long getCapturedAtMillis() {
        return capturedAtMillis;
    }

    @Override
    public long getListOrderAtMillis() {
        return listOrderAtMillis;
    }

    @Override
    public long getDurationMs() {
        return durationMs;
    }

    @Override
    public String getMimeType() {
        return mimeType;
    }
}
