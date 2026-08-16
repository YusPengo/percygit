package com.percy.typhoto;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Size;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.ImageCapture;

import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** MediaStore 数据访问：原图和编辑图分目录保存，结果页仅列出原始拍照。 */
public final class PhotoRepository {
    public static final String ORIGINAL_PATH = "Pictures/Ty/Original/";
    public static final String EDITED_PATH = "Pictures/Ty/Edited/";
    private static final String MIME_JPEG = "image/jpeg";
    private static final String EDIT_STATE_PREFS = "ty_photo_edit_state";
    private static final String URI_PREFIX = "uri|";
    private static final String JSON_PREFIX = "json|";
    private static final int MAX_EDIT_DIMENSION = 3_072;
    private static final long MAX_EDIT_PIXELS = 8_000_000L;

    private PhotoRepository() {
    }

    public static ImageCapture.OutputFileOptions createCaptureOutputOptions(Context context) {
        ContentValues values = new ContentValues();
        long now = System.currentTimeMillis();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, createName("TY", now));
        values.put(MediaStore.Images.Media.MIME_TYPE, MIME_JPEG);
        values.put(MediaStore.Images.Media.DATE_TAKEN, now);
        values.put(MediaStore.Images.Media.RELATIVE_PATH, ORIGINAL_PATH);
        return new ImageCapture.OutputFileOptions.Builder(
                context.getContentResolver(),
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values).build();
    }

    @NonNull
    public static List<PhotoItem> queryOriginalPhotos(Context context) {
        List<PhotoItem> result = new ArrayList<>();
        ContentResolver resolver = context.getContentResolver();
        String[] projection = {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_ADDED
        };
        String selection = MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?";
        String[] selectionArgs = {ORIGINAL_PATH + "%"};
        String sort = MediaStore.Images.Media.DATE_TAKEN + " DESC, "
                + MediaStore.Images.Media._ID + " DESC";

        try (Cursor cursor = resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sort)) {
            if (cursor == null) {
                return result;
            }
            int idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID);
            int nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME);
            int takenColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN);
            int addedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED);
            while (cursor.moveToNext()) {
                long id = cursor.getLong(idColumn);
                String name = cursor.getString(nameColumn);
                long taken = cursor.getLong(takenColumn);
                if (taken <= 0L) {
                    taken = cursor.getLong(addedColumn) * 1_000L;
                }
                Uri uri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
                Uri latest = resolveLatestEditedUri(context, uri);
                result.add(new PhotoItem(
                        uri,
                        latest,
                        name == null ? "TY.jpg" : name,
                        taken));
            }
        }
        return result;
    }

    @Nullable
    public static Bitmap loadThumbnail(Context context, Uri uri, int sizePx) {
        try {
            return context.getContentResolver().loadThumbnail(
                    uri, new Size(sizePx, sizePx), null);
        } catch (IOException | SecurityException error) {
            return null;
        }
    }

    @NonNull
    public static Bitmap loadEditableBitmap(Context context, Uri uri, int maxDimension)
            throws IOException {
        int dimensionLimit = maxDimension > 0
                ? Math.min(maxDimension, MAX_EDIT_DIMENSION)
                : MAX_EDIT_DIMENSION;
        Bitmap decoded = null;
        try {
            ImageDecoder.Source source = ImageDecoder.createSource(
                    context.getContentResolver(), uri);
            decoded = ImageDecoder.decodeBitmap(source, (decoder, info, ignored) -> {
                int width = info.getSize().getWidth();
                int height = info.getSize().getHeight();
                if (width <= 0 || height <= 0) {
                    throw new IllegalArgumentException("图片尺寸无效");
                }
                int sample = calculateInSampleSize(
                        width, height, dimensionLimit, MAX_EDIT_PIXELS);
                if (sample > 1) {
                    decoder.setTargetSampleSize(sample);
                }
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                decoder.setMemorySizePolicy(ImageDecoder.MEMORY_POLICY_LOW_RAM);
            });

            Bitmap limited = scaleWithinLimits(
                    decoded, dimensionLimit, MAX_EDIT_PIXELS);
            if (limited != decoded) {
                decoded.recycle();
            }
            return limited;
        } catch (IOException error) {
            recycleQuietly(decoded);
            throw error;
        } catch (RuntimeException | OutOfMemoryError error) {
            recycleQuietly(decoded);
            throw new IOException("图片解码或缩放失败", error);
        }
    }

    @NonNull
    public static Uri saveEditedBitmap(Context context, Bitmap bitmap, String sourceName)
            throws IOException {
        ContentResolver resolver = context.getContentResolver();
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, editedName(sourceName, now));
        values.put(MediaStore.Images.Media.MIME_TYPE, MIME_JPEG);
        values.put(MediaStore.Images.Media.DATE_TAKEN, now);
        values.put(MediaStore.Images.Media.RELATIVE_PATH, EDITED_PATH);
        values.put(MediaStore.Images.Media.IS_PENDING, 1);

        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            throw new IOException("MediaStore 未返回保存地址");
        }
        boolean success = false;
        try (OutputStream output = resolver.openOutputStream(uri, "w")) {
            if (output == null || !bitmap.compress(Bitmap.CompressFormat.JPEG, 94, output)) {
                throw new IOException("JPEG 编码失败");
            }
            success = true;
        } finally {
            if (!success) {
                resolver.delete(uri, null, null);
            }
        }

        ContentValues ready = new ContentValues();
        ready.put(MediaStore.Images.Media.IS_PENDING, 0);
        try {
            int updated = resolver.update(uri, ready, null, null);
            if (updated <= 0) {
                throw new IOException("MediaStore 未确认图片写入完成");
            }
            return uri;
        } catch (IOException error) {
            resolver.delete(uri, null, null);
            throw error;
        } catch (RuntimeException error) {
            try {
                resolver.delete(uri, null, null);
            } catch (RuntimeException ignored) {
                error.addSuppressed(ignored);
            }
            throw new IOException("MediaStore 图片发布失败", error);
        }
    }

    public static void recordEditState(
            Context context,
            Uri originalUri,
            Uri editedUri,
            String annotationsJson) throws IOException {
        String key = originalUri.toString();
        String uriKey = URI_PREFIX + key;
        String jsonKey = JSON_PREFIX + key;
        SharedPreferences preferences = editPreferences(context);
        String previousUri = null;
        String previousJson = null;
        boolean previousUriPresent = false;
        boolean previousJsonPresent = false;
        boolean writeAttempted = false;
        IOException failure;
        try {
            previousUriPresent = preferences.contains(uriKey);
            previousJsonPresent = preferences.contains(jsonKey);
            previousUri = preferences.getString(uriKey, null);
            previousJson = preferences.getString(jsonKey, null);
            SharedPreferences.Editor update = preferences.edit()
                    .putString(uriKey, editedUri.toString())
                    .putString(jsonKey, annotationsJson);
            writeAttempted = true;
            boolean committed = update.commit();
            if (committed) {
                return;
            }
            failure = new IOException("编辑状态写入失败");
        } catch (RuntimeException | OutOfMemoryError error) {
            failure = new IOException("编辑状态写入失败", error);
        }

        if (writeAttempted) {
            try {
                SharedPreferences.Editor rollback = preferences.edit();
                if (previousUriPresent) {
                    rollback.putString(uriKey, previousUri);
                } else {
                    rollback.remove(uriKey);
                }
                if (previousJsonPresent) {
                    rollback.putString(jsonKey, previousJson);
                } else {
                    rollback.remove(jsonKey);
                }
                if (!rollback.commit()) {
                    failure.addSuppressed(new IOException("旧编辑状态回滚失败"));
                }
            } catch (RuntimeException | OutOfMemoryError rollbackError) {
                failure.addSuppressed(rollbackError);
            }
        }

        try {
            int deleted = context.getContentResolver().delete(editedUri, null, null);
            if (deleted <= 0) {
                failure.addSuppressed(new IOException("新编辑图片回滚失败"));
            }
        } catch (RuntimeException | OutOfMemoryError deleteError) {
            failure.addSuppressed(deleteError);
        }
        throw failure;
    }

    @Nullable
    public static String loadAnnotationState(Context context, Uri originalUri) {
        return editPreferences(context).getString(JSON_PREFIX + originalUri, null);
    }

    @NonNull
    private static Uri resolveLatestEditedUri(Context context, Uri originalUri) {
        SharedPreferences preferences = editPreferences(context);
        String key = originalUri.toString();
        String saved = preferences.getString(URI_PREFIX + key, null);
        if (saved == null || saved.isEmpty()) {
            clearEditState(preferences, key);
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
        } catch (RuntimeException | OutOfMemoryError ignored) {
            // 用户可能在系统图库删除了编辑图，或媒体查询失败；回退原图并清理关联。
        }
        clearEditState(preferences, key);
        return originalUri;
    }

    private static int calculateInSampleSize(
            int width,
            int height,
            int maxDimension,
            long maxPixels) {
        int sample = 1;
        while (exceedsLimits(width, height, sample, maxDimension, maxPixels)) {
            if (sample > Integer.MAX_VALUE / 2) {
                break;
            }
            sample *= 2;
        }
        return sample;
    }

    private static boolean exceedsLimits(
            int width,
            int height,
            int sample,
            int maxDimension,
            long maxPixels) {
        long sampledWidth = ((long) width + sample - 1L) / sample;
        long sampledHeight = ((long) height + sample - 1L) / sample;
        return Math.max(sampledWidth, sampledHeight) > maxDimension
                || sampledWidth * sampledHeight > maxPixels;
    }

    @NonNull
    private static Bitmap scaleWithinLimits(
            Bitmap bitmap,
            int maxDimension,
            long maxPixels) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        long pixels = (long) width * height;
        if (Math.max(width, height) <= maxDimension && pixels <= maxPixels) {
            return bitmap;
        }

        double dimensionScale = (double) maxDimension / Math.max(width, height);
        double pixelScale = Math.sqrt((double) maxPixels / pixels);
        double scale = Math.min(1.0d, Math.min(dimensionScale, pixelScale));
        int targetWidth = Math.max(1, (int) Math.floor(width * scale));
        int targetHeight = Math.max(1, (int) Math.floor(height * scale));

        while ((long) targetWidth * targetHeight > maxPixels) {
            if (targetWidth >= targetHeight && targetWidth > 1) {
                targetWidth--;
            } else if (targetHeight > 1) {
                targetHeight--;
            } else {
                break;
            }
        }
        return Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true);
    }

    private static void clearEditState(SharedPreferences preferences, String key) {
        try {
            preferences.edit()
                    .remove(URI_PREFIX + key)
                    .remove(JSON_PREFIX + key)
                    .commit();
        } catch (RuntimeException | OutOfMemoryError ignored) {
            // 清理失败不阻止显示原图；下次加载时会再次尝试清理。
        }
    }

    private static void recycleQuietly(@Nullable Bitmap bitmap) {
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    private static SharedPreferences editPreferences(Context context) {
        return context.getSharedPreferences(EDIT_STATE_PREFS, Context.MODE_PRIVATE);
    }

    private static String createName(String prefix, long timeMillis) {
        String timestamp = new SimpleDateFormat(
                "yyyyMMdd_HHmmss_SSS", Locale.CHINA).format(new Date(timeMillis));
        return prefix + "_" + timestamp + ".jpg";
    }

    private static String editedName(String sourceName, long now) {
        String clean = sourceName == null ? "TY" : sourceName.replaceFirst("(?i)\\.jpe?g$", "");
        clean = clean.replaceAll("[^a-zA-Z0-9_\\-]", "_");
        return createName(clean + "_EDIT", now);
    }
}
