package com.percy.typhoto;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.MediaStore;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;

import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ScanCodeGenerator {
    private ScanCodeGenerator() { }

    public static Bitmap generate(String content, BarcodeFormat format, int width, int height) throws Exception {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.MARGIN, 2);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        BitMatrix matrix = new MultiFormatWriter().encode(content, format, width, height, hints);
        int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++) {
            int offset = y * width;
            for (int x = 0; x < width; x++) pixels[offset + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
        return bitmap;
    }

    public static Uri saveCode(Context context, String content, boolean qr) throws Exception {
        Bitmap bitmap = generate(content, qr ? BarcodeFormat.QR_CODE : BarcodeFormat.CODE_128,
                qr ? 900 : 1200, qr ? 900 : 500);
        String prefix = qr ? "TY_QR_" : "TY_BARCODE_";
        return savePng(context, bitmap, "Pictures/Ty/ScanCodes",
                prefix + timestamp() + ".png");
    }

    public static Uri saveRecordSummary(Context context, ScanRecordFile file, List<ScanEntry> entries) throws IOException {
        int width = 1400;
        int rowHeight = 104;
        int height = Math.min(7000, 220 + Math.max(1, entries.size()) * rowHeight);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.rgb(16, 24, 40));
        paint.setTextSize(52);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        canvas.drawText(file.name, 56, 78, paint);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(30);
        canvas.drawText(String.format(Locale.CHINA, "条码数 %d  总件数 %d  生成时间 %s",
                file.barcodeCount, file.totalQuantity,
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date())), 56, 136, paint);
        paint.setColor(Color.rgb(21, 94, 239));
        paint.setTextSize(28);
        int y = 205;
        int index = 1;
        for (ScanEntry entry : entries) {
            if (y + rowHeight > height) break;
            canvas.drawText(index + ".", 56, y, paint);
            paint.setColor(Color.rgb(16, 24, 40));
            paint.setTextSize(34);
            String content = entry.content.length() > 42 ? entry.content.substring(0, 42) + "…" : entry.content;
            canvas.drawText(content, 110, y, paint);
            paint.setTextSize(28);
            canvas.drawText("× " + entry.quantity, 1190, y, paint);
            paint.setColor(Color.rgb(71, 84, 103));
            paint.setTextSize(24);
            canvas.drawText(entry.format + "  " + new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA)
                    .format(new Date(entry.updatedAt)), 110, y + 40, paint);
            paint.setColor(Color.rgb(208, 213, 221));
            canvas.drawRect(56, y + 66, width - 56, y + 68, paint);
            paint.setColor(Color.rgb(21, 94, 239));
            paint.setTextSize(28);
            y += rowHeight;
            index++;
        }
        return savePng(context, bitmap, "Pictures/Ty/ScanRecords", "TY_SCAN_" + timestamp() + ".png");
    }

    private static Uri savePng(Context context, Bitmap bitmap, String relativePath, String fileName) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, relativePath);
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        ContentResolver resolver = context.getContentResolver();
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("MediaStore 无法创建文件");
        try (OutputStream output = resolver.openOutputStream(uri, "w")) {
            if (output == null || !bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                throw new IOException("PNG 写入失败");
            }
        } catch (IOException error) {
            resolver.delete(uri, null, null);
            throw error;
        } finally {
            bitmap.recycle();
        }
        ContentValues ready = new ContentValues();
        ready.put(MediaStore.Images.Media.IS_PENDING, 0);
        resolver.update(uri, ready, null, null);
        return uri;
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.CHINA).format(new Date());
    }
}
