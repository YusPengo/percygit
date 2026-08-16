package com.percy.typhoto;

import android.net.Uri;

import androidx.annotation.NonNull;

public final class PhotoItem implements MediaEntry {
    private final Uri originalUri;
    private final Uri displayUri;
    private final String displayName;
    private final long capturedAtMillis;
    private final long listOrderAtMillis;
    private final String mimeType;

    public PhotoItem(Uri uri, String displayName, long capturedAtMillis) {
        this(uri, uri, displayName, capturedAtMillis, "image/jpeg");
    }

    public PhotoItem(Uri originalUri, Uri displayUri, String displayName, long capturedAtMillis) {
        this(originalUri, displayUri, displayName, capturedAtMillis, "image/jpeg");
    }

    public PhotoItem(
            @NonNull Uri originalUri,
            @NonNull Uri displayUri,
            @NonNull String displayName,
            long capturedAtMillis,
            @NonNull String mimeType) {
        this(
                originalUri,
                displayUri,
                displayName,
                capturedAtMillis,
                capturedAtMillis,
                mimeType);
    }

    public PhotoItem(
            @NonNull Uri originalUri,
            @NonNull Uri displayUri,
            @NonNull String displayName,
            long capturedAtMillis,
            long listOrderAtMillis,
            @NonNull String mimeType) {
        this.originalUri = originalUri;
        this.displayUri = displayUri;
        this.displayName = displayName;
        this.capturedAtMillis = capturedAtMillis;
        this.listOrderAtMillis = listOrderAtMillis;
        this.mimeType = mimeType;
    }

    @Override
    public Kind getKind() {
        return Kind.PHOTO;
    }

    /** 结果列表缩略图和无新增修改时的分享地址。 */
    @Override
    public Uri getUri() {
        return displayUri;
    }

    /** 始终指向拍照原图，标注编辑以原图为底图。 */
    @Override
    public Uri getOriginalUri() {
        return originalUri;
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
        return 0L;
    }

    @Override
    public String getMimeType() {
        return mimeType;
    }
}
