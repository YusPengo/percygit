package com.percy.typhoto;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 校验并更新 Ty 目录内媒体的真实 MediaStore 文件名。 */
public final class MediaRenameManager {
    private static final int MAX_BASE_LENGTH = 80;
    private static final Pattern EXTENSION_PATTERN =
            Pattern.compile("(?i)(\\.[a-z0-9]{1,8})$");
    private static final Pattern INVALID_PATTERN =
            Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");

    private MediaRenameManager() {
    }

    @NonNull
    public static String editableBaseName(@NonNull MediaEntry media) {
        String name = media.getDisplayName().trim();
        String extension = correctExtension(media);
        if (name.toLowerCase(Locale.ROOT).endsWith(extension.toLowerCase(Locale.ROOT))) {
            return name.substring(0, name.length() - extension.length());
        }
        Matcher matcher = EXTENSION_PATTERN.matcher(name);
        return matcher.find() ? name.substring(0, matcher.start()) : name;
    }

    @NonNull
    public static String correctExtension(@NonNull MediaEntry media) {
        String name = media.getDisplayName();
        Matcher matcher = EXTENSION_PATTERN.matcher(name);
        if (matcher.find()) {
            return matcher.group(1).toLowerCase(Locale.ROOT);
        }
        String mime = media.getMimeType().toLowerCase(Locale.ROOT);
        if (media.getKind() == MediaEntry.Kind.VIDEO) {
            return mime.contains("quicktime") ? ".mov" : ".mp4";
        }
        if (mime.contains("png")) {
            return ".png";
        }
        if (mime.contains("webp")) {
            return ".webp";
        }
        return ".jpg";
    }

    @NonNull
    public static ValidationResult validate(
            @NonNull MediaEntry media,
            @NonNull String requestedBaseName) {
        String value = requestedBaseName.trim();
        String extension = correctExtension(media);
        if (value.toLowerCase(Locale.ROOT).endsWith(extension.toLowerCase(Locale.ROOT))) {
            value = value.substring(0, value.length() - extension.length()).trim();
        } else {
            Matcher suppliedExtension = EXTENSION_PATTERN.matcher(value);
            if (suppliedExtension.find()) {
                return ValidationResult.invalid(
                        "文件扩展名不可修改，将保留 " + extension);
            }
        }
        if (value.isEmpty()) {
            return ValidationResult.invalid("文件名不能为空");
        }
        if (value.length() > MAX_BASE_LENGTH) {
            return ValidationResult.invalid("文件名不得超过 80 个字符");
        }
        if (INVALID_PATTERN.matcher(value).find()
                || value.endsWith(".")
                || value.equals(".")
                || value.equals("..")) {
            return ValidationResult.invalid("文件名包含非法字符");
        }
        return ValidationResult.valid(value + extension);
    }

    public static void rename(
            @NonNull Context context,
            @NonNull MediaEntry media,
            @NonNull String validatedDisplayName) throws IOException {
        Uri target = media.getOriginalUri();
        ContentResolver resolver = context.getContentResolver();
        if (!belongsToTyDirectory(resolver, target, media.getKind())) {
            throw new IOException("仅允许修改 Ty 列表内媒体");
        }

        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, validatedDisplayName);
        try {
            int updated = resolver.update(target, values, null, null);
            if (updated <= 0) {
                throw new IOException("MediaStore 未更新文件名");
            }
        } catch (SecurityException | IllegalArgumentException error) {
            throw new IOException("系统拒绝修改该媒体文件名", error);
        }
    }

    private static boolean belongsToTyDirectory(
            ContentResolver resolver,
            Uri uri,
            MediaEntry.Kind expectedKind) {
        String[] projection = {
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.MIME_TYPE
        };
        try (Cursor cursor = resolver.query(uri, projection, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) {
                return false;
            }
            String path = cursor.getString(0);
            String mime = cursor.getString(1);
            boolean tyPath = path != null && (path.startsWith("Pictures/Ty/")
                    || path.startsWith("Movies/Ty/"));
            boolean expectedMime = mime != null && (expectedKind == MediaEntry.Kind.PHOTO
                    ? mime.startsWith("image/")
                    : mime.startsWith("video/"));
            return tyPath && expectedMime;
        } catch (RuntimeException error) {
            return false;
        }
    }

    public static final class ValidationResult {
        private final String displayName;
        private final String error;

        private ValidationResult(String displayName, String error) {
            this.displayName = displayName;
            this.error = error;
        }

        @NonNull
        static ValidationResult valid(String displayName) {
            return new ValidationResult(displayName, "");
        }

        @NonNull
        static ValidationResult invalid(String error) {
            return new ValidationResult("", error);
        }

        public boolean isValid() {
            return error.isEmpty();
        }

        @NonNull
        public String getDisplayName() {
            return displayName;
        }

        @NonNull
        public String getError() {
            return error;
        }
    }
}
