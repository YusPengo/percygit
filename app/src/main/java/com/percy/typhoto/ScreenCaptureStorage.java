package com.percy.typhoto;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 录屏截图专用存储；文件同时登记到统一文件记录数据库。 */
final class ScreenCaptureStorage {
    private static final String DIRECTORY = "screen_capture";
    private static final String SCREENSHOT_PREFIX = "TY_SCREENSHOT_";
    private static final String RECORDING_PREFIX = "TY_SCREENRECORD_";

    private ScreenCaptureStorage() {
    }

    @NonNull
    static File createPendingScreenshot(@NonNull Context context) throws IOException {
        return uniqueOutput(context, SCREENSHOT_PREFIX, "jpg");
    }

    @NonNull
    static File createPendingRecording(@NonNull Context context) throws IOException {
        return uniqueOutput(context, RECORDING_PREFIX, "mp4");
    }

    @NonNull
    static FileRecordEntry commitScreenshot(
            @NonNull Context context,
            @NonNull File file) throws IOException {
        return commit(
                context,
                file,
                FileRecordEntry.KIND_PHOTO,
                FileRecordEntry.FORMAT_PHOTO,
                "image/jpeg",
                0L);
    }

    @NonNull
    static FileRecordEntry commitRecording(
            @NonNull Context context,
            @NonNull File file) throws IOException {
        long durationMs = RecordStorage.readDurationMs(file);
        if (durationMs <= 0L) {
            throw new IOException("录屏文件没有有效时长");
        }
        return commit(
                context,
                file,
                FileRecordEntry.KIND_VIDEO,
                FileRecordEntry.FORMAT_VIDEO,
                "video/mp4",
                durationMs);
    }

    @NonNull
    static List<FileRecordEntry> list(@NonNull Context context) {
        List<FileRecordEntry> all = FileRecordDatabase.getInstance(context)
                .queryRecords(null, 0L);
        List<FileRecordEntry> result = new ArrayList<>();
        for (FileRecordEntry entry : all) {
            if (isScreenCapture(context, entry)) {
                result.add(entry);
            }
        }
        return result;
    }

    @Nullable
    static FileRecordEntry latest(@NonNull Context context) {
        List<FileRecordEntry> records = list(context);
        return records.isEmpty() ? null : records.get(0);
    }

    static boolean isScreenCapture(
            @NonNull Context context,
            @NonNull FileRecordEntry entry) {
        if (!entry.isPhoto() && !entry.isVideo()) {
            return false;
        }
        try {
            File directory = directory(context).getCanonicalFile();
            File file = new File(entry.getFilePath()).getCanonicalFile();
            return file.getPath().startsWith(directory.getPath() + File.separator);
        } catch (IOException ignored) {
            return false;
        }
    }

    static void discard(@Nullable File file) {
        if (file != null && file.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    @NonNull
    private static FileRecordEntry commit(
            @NonNull Context context,
            @NonNull File file,
            @NonNull String kind,
            @NonNull String format,
            @NonNull String mimeType,
            long durationMs) throws IOException {
        File checkedDirectory = directory(context).getCanonicalFile();
        File checkedFile = file.getCanonicalFile();
        if (!checkedFile.getPath().startsWith(checkedDirectory.getPath() + File.separator)
                || !checkedFile.isFile()
                || checkedFile.length() <= 0L) {
            throw new IOException("录屏截图文件无效或超出受管目录");
        }
        checkedFile.setLastModified(System.currentTimeMillis());
        long recordId;
        try {
            recordId = FileRecordDatabase.getInstance(context).insertRecord(
                    checkedFile.getName(),
                    kind,
                    format,
                    mimeType,
                    checkedFile.getAbsolutePath(),
                    0L,
                    Math.max(0L, durationMs),
                    "",
                    false);
        } catch (RuntimeException error) {
            discard(checkedFile);
            throw new IOException("无法登记录屏截图文件", error);
        }
        FileRecordEntry result = FileRecordDatabase.getInstance(context).getRecord(recordId);
        if (result == null) {
            discard(checkedFile);
            throw new IOException("录屏截图记录写入后无法读取");
        }
        return result;
    }

    @NonNull
    private static File uniqueOutput(
            @NonNull Context context,
            @NonNull String prefix,
            @NonNull String extension) throws IOException {
        File directory = directory(context);
        String timestamp = new SimpleDateFormat(
                "yyyyMMdd_HHmmss_SSS",
                Locale.US).format(new Date());
        for (int index = 0; index < 10_000; index++) {
            String suffix = index == 0 ? "" : "_" + index;
            File candidate = new File(
                    directory,
                    prefix + timestamp + suffix + "." + extension);
            if (!candidate.exists()) {
                return candidate.getCanonicalFile();
            }
        }
        throw new IOException("无法生成不重复的录屏截图文件名");
    }

    @NonNull
    private static File directory(@NonNull Context context) throws IOException {
        File directory = new File(RecordStorage.rootDirectory(context), DIRECTORY);
        if (!directory.isDirectory()
                && !directory.mkdirs()
                && !directory.isDirectory()) {
            throw new IOException("无法创建录屏截图目录");
        }
        return directory.getCanonicalFile();
    }
}
