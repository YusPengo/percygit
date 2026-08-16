package com.percy.typhoto;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 聚合 Ty 拍摄及导入的照片、视频。
 */
public final class MediaRepository {
    public static final String IMPORTED_PHOTO_PATH = "Pictures/Ty/Imported/";
    public static final String EDITED_PHOTO_PATH = "Pictures/Ty/Edited/";
    public static final String ORIGINAL_VIDEO_PATH = "Movies/Ty/Original/";
    public static final String IMPORTED_VIDEO_PATH = "Movies/Ty/Imported/";
    public static final String EDITED_VIDEO_PATH = "Movies/Ty/Edited/";

    private static final String EDIT_STATE_PREFS = "ty_photo_edit_state";
    private static final String EDITED_URI_PREFIX = "uri|";

    private MediaRepository() {
    }

    @NonNull
    public static List<MediaEntry> queryMedia(Context context) {
        List<MediaEntry> result = new ArrayList<>();

        // 既有拍照查询会同时恢复照片最近一次保存的标注结果，必须保留。
        result.addAll(PhotoRepository.queryOriginalPhotos(context));
        queryAdditionalPhotos(context, result, IMPORTED_PHOTO_PATH, true);
        // 保存结果也作为独立媒体显示，用户才能从名称位置修改实际文件名。
        queryAdditionalPhotos(context, result, EDITED_PHOTO_PATH, false);
        queryVideos(context, result);

        Collections.sort(result, new Comparator<MediaEntry>() {
            @Override
            public int compare(MediaEntry left, MediaEntry right) {
                int byTime = Long.compare(
                        right.getListOrderAtMillis(), left.getListOrderAtMillis());
                if (byTime != 0) {
                    return byTime;
                }
                int byId = Long.compare(mediaId(right), mediaId(left));
                if (byId != 0) {
                    return byId;
                }
                return right.getUri().toString().compareTo(left.getUri().toString());
            }
        });
        return result;
    }

    private static void queryAdditionalPhotos(
            Context context,
            List<MediaEntry> destination,
            String relativePath,
            boolean restoreLatestEdit) {
        ContentResolver resolver = context.getContentResolver();
        String[] projection = {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.MIME_TYPE
        };
        String selection = MediaStore.Images.Media.RELATIVE_PATH + " LIKE ? AND "
                + MediaStore.Images.Media.IS_PENDING + " = 0";
        String[] selectionArgs = {relativePath + "%"};

        try (Cursor cursor = resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null)) {
            if (cursor == null) {
                return;
            }
            int idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID);
            int nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME);
            int takenColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN);
            int addedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED);
            int modifiedColumn =
                    cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED);
            int mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE);
            while (cursor.moveToNext()) {
                Uri originalUri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idColumn));
                String name = valueOrFallback(cursor.getString(nameColumn), "TY_Imported.jpg");
                String mime = valueOrFallback(cursor.getString(mimeColumn), "image/jpeg");
                long capturedAt = normalizedTime(
                        cursor.getLong(takenColumn),
                        cursor.getLong(addedColumn));
                long listOrderAt = latestChangeTime(
                        cursor.getLong(takenColumn),
                        cursor.getLong(addedColumn),
                        cursor.getLong(modifiedColumn));
                Uri displayUri = restoreLatestEdit
                        ? resolveLatestEditedPhoto(context, originalUri)
                        : originalUri;
                destination.add(new PhotoItem(
                        originalUri,
                        displayUri,
                        name,
                        capturedAt,
                        listOrderAt,
                        mime));
            }
        }
    }

    private static void queryVideos(
            Context context,
            List<MediaEntry> destination) {
        ContentResolver resolver = context.getContentResolver();
        String[] projection = {
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATE_TAKEN,
                MediaStore.Video.Media.DATE_ADDED,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.RELATIVE_PATH,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.MIME_TYPE
        };
        String selection = "(" + MediaStore.Video.Media.RELATIVE_PATH + " LIKE ? OR "
                + MediaStore.Video.Media.RELATIVE_PATH + " LIKE ? OR "
                + MediaStore.Video.Media.RELATIVE_PATH + " LIKE ?) AND "
                + MediaStore.Video.Media.IS_PENDING + " = 0";
        String[] selectionArgs = {
                ORIGINAL_VIDEO_PATH + "%",
                IMPORTED_VIDEO_PATH + "%",
                EDITED_VIDEO_PATH + "%"
        };

        try (Cursor cursor = resolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null)) {
            if (cursor == null) {
                return;
            }
            int idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID);
            int nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME);
            int takenColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_TAKEN);
            int addedColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED);
            int modifiedColumn =
                    cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED);
            int pathColumn =
                    cursor.getColumnIndexOrThrow(MediaStore.Video.Media.RELATIVE_PATH);
            int durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION);
            int mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE);
            while (cursor.moveToNext()) {
                Uri uri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idColumn));
                String name = valueOrFallback(cursor.getString(nameColumn), "TY_Video.mp4");
                String mime = valueOrFallback(cursor.getString(mimeColumn), "video/mp4");
                String relativePath = valueOrFallback(
                        cursor.getString(pathColumn), "");
                long capturedAt = normalizedTime(
                        cursor.getLong(takenColumn),
                        cursor.getLong(addedColumn));
                long listOrderAt = relativePath.startsWith(ORIGINAL_VIDEO_PATH)
                        ? capturedAt
                        : latestChangeTime(
                                cursor.getLong(takenColumn),
                                cursor.getLong(addedColumn),
                                cursor.getLong(modifiedColumn));
                destination.add(new VideoItem(
                        uri,
                        name,
                        capturedAt,
                        listOrderAt,
                        cursor.getLong(durationColumn),
                        mime));
            }
        }
    }

    private static long normalizedTime(long dateTakenMillis, long dateAddedSeconds) {
        if (dateTakenMillis > 0L) {
            return dateTakenMillis;
        }
        if (dateAddedSeconds > 0L) {
            return dateAddedSeconds * 1_000L;
        }
        return 0L;
    }

    /**
     * 导入和编辑结果必须按本次进入 Ty 媒体库的时间排列，不能被源文件携带的旧拍摄时间覆盖。
     */
    private static long latestChangeTime(
            long dateTakenMillis,
            long dateAddedSeconds,
            long dateModifiedSeconds) {
        long latestLibrarySeconds = Math.max(dateAddedSeconds, dateModifiedSeconds);
        if (latestLibrarySeconds > 0L) {
            return latestLibrarySeconds * 1_000L;
        }
        return Math.max(0L, dateTakenMillis);
    }

    private static long mediaId(MediaEntry entry) {
        String lastSegment = entry.getOriginalUri().getLastPathSegment();
        if (lastSegment == null) {
            return Long.MIN_VALUE;
        }
        try {
            return Long.parseLong(lastSegment);
        } catch (NumberFormatException ignored) {
            return Long.MIN_VALUE;
        }
    }

    @NonNull
    private static Uri resolveLatestEditedPhoto(Context context, Uri originalUri) {
        SharedPreferences preferences = context.getSharedPreferences(
                EDIT_STATE_PREFS, Context.MODE_PRIVATE);
        String key = EDITED_URI_PREFIX + originalUri;
        String saved = preferences.getString(key, null);
        if (saved == null || saved.trim().isEmpty()) {
            return originalUri;
        }

        try {
            Uri candidate = Uri.parse(saved);
            try (Cursor cursor = context.getContentResolver().query(
                    candidate,
                    new String[]{MediaStore.Images.Media._ID},
                    null,
                    null,
                    null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    return candidate;
                }
            }
        } catch (RuntimeException ignored) {
            // 已编辑媒体可能已被用户从系统相册删除，列表应回退到原图。
        }
        preferences.edit().remove(key).apply();
        return originalUri;
    }

    private static String valueOrFallback(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }
}
