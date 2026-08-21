package com.percy.typhoto;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 将系统文档选择器返回的媒体复制到 Ty 自有 MediaStore 目录。
 */
public final class MediaImportManager {
    public enum ImportType {
        PHOTO("image/", MediaRepository.IMPORTED_PHOTO_PATH),
        VIDEO("video/", MediaRepository.IMPORTED_VIDEO_PATH);

        private final String mimePrefix;
        private final String relativePath;

        ImportType(String mimePrefix, String relativePath) {
            this.mimePrefix = mimePrefix;
            this.relativePath = relativePath;
        }
    }

    public static final class ImportResult {
        private final int importedCount;
        private final List<String> failures;

        private ImportResult(int importedCount, List<String> failures) {
            this.importedCount = importedCount;
            this.failures = Collections.unmodifiableList(new ArrayList<>(failures));
        }

        @NonNull
        public static ImportResult failed(String reason) {
            List<String> failures = new ArrayList<>();
            failures.add(reason);
            return new ImportResult(0, failures);
        }

        public int getImportedCount() {
            return importedCount;
        }

        public int getFailureCount() {
            return failures.size();
        }

        @NonNull
        public String getFailureSummary(int maximumItems) {
            int limit = Math.max(0, Math.min(maximumItems, failures.size()));
            StringBuilder summary = new StringBuilder();
            for (int index = 0; index < limit; index++) {
                if (index > 0) {
                    summary.append("；");
                }
                summary.append(failures.get(index));
            }
            if (failures.size() > limit) {
                summary.append("；另有 ").append(failures.size() - limit).append(" 项");
            }
            return summary.toString();
        }
    }

    private static final int COPY_BUFFER_SIZE = 64 * 1024;
    private static final int MAX_FILE_NAME_LENGTH = 120;

    private MediaImportManager() {
    }

    @NonNull
    public static ImportResult importMedia(
            Context context,
            List<Uri> sourceUris,
            ImportType type) {
        int imported = 0;
        List<String> failures = new ArrayList<>();
        for (Uri sourceUri : sourceUris) {
            if (Thread.currentThread().isInterrupted()) {
                failures.add("导入任务已取消");
                break;
            }
            String sourceName = readDisplayName(context.getContentResolver(), sourceUri);
            try {
                copyOne(context, sourceUri, type, sourceName);
                imported++;
            } catch (IOException | RuntimeException error) {
                String reason = error.getMessage();
                if (reason == null || reason.trim().isEmpty()) {
                    reason = error.getClass().getSimpleName();
                }
                failures.add(safeLabel(sourceName) + "：" + reason);
            }
        }
        return new ImportResult(imported, failures);
    }

    private static void copyOne(
            Context context,
            Uri sourceUri,
            ImportType type,
            @Nullable String sourceName) throws IOException {
        if (sourceUri == null || !"content".equalsIgnoreCase(sourceUri.getScheme())) {
            throw new IOException("不是有效的系统媒体地址");
        }

        ContentResolver resolver = context.getContentResolver();
        String mimeType;
        try {
            mimeType = resolver.getType(sourceUri);
        } catch (SecurityException error) {
            throw new IOException("无法读取媒体类型", error);
        }
        if (mimeType == null
                || !mimeType.toLowerCase(Locale.ROOT).startsWith(type.mimePrefix)) {
            throw new IOException(type == ImportType.PHOTO
                    ? "文件不是照片"
                    : "文件不是视频");
        }

        String displayName = normalizedFileName(sourceName, mimeType, type);
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
        values.put(MediaStore.MediaColumns.DATE_ADDED, System.currentTimeMillis() / 1_000L);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, type.relativePath);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri collection = type == ImportType.PHOTO
                ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        Uri targetUri;
        try {
            targetUri = resolver.insert(collection, values);
        } catch (RuntimeException error) {
            throw new IOException("无法创建目标媒体项", error);
        }
        if (targetUri == null) {
            throw new IOException("MediaStore 未返回目标地址");
        }

        boolean published = false;
        try {
            long copied = copyBytes(resolver, sourceUri, targetUri);
            if (copied <= 0L) {
                throw new IOException("源文件内容为空");
            }

            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            int updated;
            try {
                updated = resolver.update(targetUri, ready, null, null);
            } catch (RuntimeException error) {
                throw new IOException("发布导入媒体失败", error);
            }
            if (updated <= 0) {
                throw new IOException("MediaStore 未确认导入完成");
            }
            published = true;
        } finally {
            if (!published) {
                try {
                    resolver.delete(targetUri, null, null);
                } catch (RuntimeException ignored) {
                    // 尽力回滚；原始异常仍是本次导入失败的直接原因。
                }
            }
        }
    }

    private static long copyBytes(
            ContentResolver resolver,
            Uri sourceUri,
            Uri targetUri) throws IOException {
        try (InputStream input = resolver.openInputStream(sourceUri);
             OutputStream output = resolver.openOutputStream(targetUri, "w")) {
            if (input == null) {
                throw new IOException("无法打开源文件");
            }
            if (output == null) {
                throw new IOException("无法打开目标文件");
            }
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            long total = 0L;
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) {
                    InterruptedIOException interrupted =
                            new InterruptedIOException("导入任务已取消");
                    Thread.currentThread().interrupt();
                    throw interrupted;
                }
                output.write(buffer, 0, read);
                total += read;
            }
            output.flush();
            return total;
        } catch (SecurityException error) {
            throw new IOException("没有读取所选文件的权限", error);
        }
    }

    @Nullable
    private static String readDisplayName(ContentResolver resolver, Uri uri) {
        if (uri == null) {
            return null;
        }
        try (Cursor cursor = resolver.query(
                uri,
                new String[]{OpenableColumns.DISPLAY_NAME},
                null,
                null,
                null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    return cursor.getString(column);
                }
            }
        } catch (RuntimeException ignored) {
            // 名称查询失败不影响后续 MIME 校验；将使用安全的默认文件名。
        }
        return null;
    }

    private static String normalizedFileName(
            @Nullable String sourceName,
            String mimeType,
            ImportType type) {
        String fallback = type == ImportType.PHOTO ? "TY_Imported" : "TY_Video_Imported";
        String candidate = sourceName == null ? "" : sourceName.trim();
        candidate = candidate.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (candidate.isEmpty() || ".".equals(candidate) || "..".equals(candidate)) {
            candidate = fallback;
        }
        if (candidate.length() > MAX_FILE_NAME_LENGTH) {
            candidate = candidate.substring(0, MAX_FILE_NAME_LENGTH);
        }
        if (candidate.lastIndexOf('.') <= 0) {
            String extension = MimeTypeMap.getSingleton()
                    .getExtensionFromMimeType(mimeType.toLowerCase(Locale.ROOT));
            if (extension == null || extension.isEmpty()) {
                extension = type == ImportType.PHOTO ? "jpg" : "mp4";
            }
            candidate += "." + extension;
        }
        return candidate;
    }

    private static String safeLabel(@Nullable String sourceName) {
        if (sourceName == null || sourceName.trim().isEmpty()) {
            return "未命名文件";
        }
        return sourceName.trim();
    }
}
