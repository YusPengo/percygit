package com.percy.typhoto;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 将 Transformer 临时文件以事务方式发布到系统视频库。 */
public final class VideoExportRepository {
    public static final String EDITED_PATH = "Movies/Ty/Edited/";

    private VideoExportRepository() {
    }

    @NonNull
    public static Uri publishMp4(
            @NonNull Context context,
            @NonNull File sourceFile,
            @NonNull String sourceName) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, outputName(sourceName, now));
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.DATE_TAKEN, now);
        values.put(MediaStore.Video.Media.RELATIVE_PATH, EDITED_PATH);
        values.put(MediaStore.Video.Media.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            throw new IOException("MediaStore 未返回视频保存地址");
        }

        boolean copied = false;
        try (FileInputStream input = new FileInputStream(sourceFile);
             OutputStream output = resolver.openOutputStream(uri, "w")) {
            if (output == null) {
                throw new IOException("无法打开视频输出流");
            }
            byte[] buffer = new byte[128 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                output.write(buffer, 0, count);
            }
            output.flush();
            copied = true;
        } finally {
            if (!copied) {
                resolver.delete(uri, null, null);
            }
        }

        ContentValues ready = new ContentValues();
        ready.put(MediaStore.Video.Media.IS_PENDING, 0);
        if (resolver.update(uri, ready, null, null) <= 0) {
            resolver.delete(uri, null, null);
            throw new IOException("视频发布失败");
        }
        return uri;
    }

    private static String outputName(String sourceName, long now) {
        String base = sourceName == null ? "TY" : sourceName;
        base = base.replaceFirst("(?i)\\.[a-z0-9]{2,5}$", "");
        base = base.replaceAll("[^a-zA-Z0-9_\\-]", "_");
        if (base.isEmpty()) {
            base = "TY";
        }
        String time = new SimpleDateFormat(
                "yyyyMMdd_HHmmss_SSS", Locale.CHINA).format(new Date(now));
        return base + "_EDIT_" + time + ".mp4";
    }
}
