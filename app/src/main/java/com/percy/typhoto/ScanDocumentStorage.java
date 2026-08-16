package com.percy.typhoto;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;

import androidx.annotation.NonNull;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ScanDocumentStorage {
    public static final String FORMAT_PDF = "pdf";
    public static final String FORMAT_DOCX = "docx";
    public static final String FORMAT_TXT = "txt";
    public static final String FORMAT_ZIP = "zip";

    private static final int BUFFER = 32 * 1024;
    private static final long MAX_IMPORTED_IMAGE = 40L * 1024 * 1024;

    private ScanDocumentStorage() {
    }

    @NonNull
    public static File newPageFile(@NonNull Context context, long fileId) throws IOException {
        File directory = documentDirectory(context, fileId);
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IOException("无法创建OCR文档目录");
        }
        return new File(directory, String.format(
                Locale.US, "page_%d_%03d.jpg", System.currentTimeMillis(),
                Math.abs((int) (System.nanoTime() % 1000))));
    }

    @NonNull
    public static File importImage(@NonNull Context context, long fileId, @NonNull Uri uri)
            throws IOException {
        File target = newPageFile(context, fileId);
        try (InputStream input = new BufferedInputStream(
                requireInput(context, uri));
             OutputStream output = new BufferedOutputStream(new FileOutputStream(target))) {
            copyLimited(input, output, MAX_IMPORTED_IMAGE);
        } catch (IOException error) {
            if (target.exists()) target.delete();
            throw error;
        }
        return target;
    }

    public static void deleteDocument(@NonNull Context context, long fileId) {
        deleteTree(documentDirectory(context, fileId));
    }

    public static void deletePage(ScanDocumentPage page) {
        if (page == null || page.imagePath == null) return;
        File image = new File(page.imagePath);
        if (image.isFile()) image.delete();
    }

    @NonNull
    public static File createExport(
            @NonNull Context context,
            @NonNull String title,
            @NonNull String format,
            @NonNull List<ScanDocumentPage> pages) throws IOException {
        if (pages.isEmpty()) throw new IOException("文档中没有页面");
        File directory = new File(context.getCacheDir(), "scan_exports");
        if (!directory.exists() && !directory.mkdirs()) throw new IOException("无法创建导出目录");
        clearOldExports(directory);
        File output = new File(directory, safeName(title) + "." + format);
        if (FORMAT_PDF.equals(format)) writePdf(output, pages);
        else if (FORMAT_DOCX.equals(format)) {
            SimpleDocumentCodec.write(output, SimpleDocumentCodec.FORMAT_DOCX,
                    title, buildOcrText(pages));
        } else if (FORMAT_TXT.equals(format)) writeText(output, buildOcrText(pages));
        else if (FORMAT_ZIP.equals(format)) writeZip(output, pages);
        else throw new IOException("不支持的导出格式");
        return output;
    }

    @NonNull
    public static String buildOcrText(@NonNull List<ScanDocumentPage> pages) {
        StringBuilder result = new StringBuilder();
        for (int index = 0; index < pages.size(); index++) {
            if (index > 0) result.append("\n\n");
            result.append("===== 第 ").append(index + 1).append(" 页 =====\n");
            String text = pages.get(index).ocrText == null ? "" : pages.get(index).ocrText.trim();
            result.append(text.isEmpty() ? "（本页未识别到文字）" : text);
        }
        return result.toString();
    }

    @NonNull
    public static String mimeType(@NonNull String format) {
        if (FORMAT_PDF.equals(format)) return "application/pdf";
        if (FORMAT_DOCX.equals(format)) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if (FORMAT_TXT.equals(format)) return "text/plain";
        return "application/zip";
    }

    private static void writePdf(File output, List<ScanDocumentPage> pages) throws IOException {
        PdfDocument document = new PdfDocument();
        try {
            int pageNumber = 0;
            for (ScanDocumentPage source : pages) {
                Bitmap bitmap = decodeForExport(new File(source.imagePath), 2400);
                if (bitmap == null) continue;
                pageNumber++;
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(
                        1240, 1754, pageNumber).create();
                PdfDocument.Page page = document.startPage(info);
                Canvas canvas = page.getCanvas();
                canvas.drawColor(Color.WHITE);
                float margin = 28f;
                float maxWidth = 1240 - margin * 2;
                float maxHeight = 1754 - margin * 2 - 30;
                float scale = Math.min(maxWidth / bitmap.getWidth(), maxHeight / bitmap.getHeight());
                float width = bitmap.getWidth() * scale;
                float height = bitmap.getHeight() * scale;
                float left = (1240 - width) / 2f;
                float top = (1754 - 30 - height) / 2f;
                Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                canvas.drawBitmap(bitmap, null, new RectF(left, top, left + width, top + height), paint);
                paint.setColor(0xFF475467);
                paint.setTextSize(18f);
                paint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(String.valueOf(pageNumber), 610, 1735, paint);
                document.finishPage(page);
                bitmap.recycle();
            }
            if (pageNumber == 0) throw new IOException("没有可读取的文档图片");
            try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(output))) {
                document.writeTo(stream);
            }
        } finally {
            document.close();
        }
    }

    private static void writeText(File output, String text) throws IOException {
        try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(output))) {
            stream.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void writeZip(File output, List<ScanDocumentPage> pages) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(output)))) {
            byte[] buffer = new byte[BUFFER];
            for (int index = 0; index < pages.size(); index++) {
                File image = new File(pages.get(index).imagePath);
                if (!image.isFile()) continue;
                zip.putNextEntry(new ZipEntry(String.format(Locale.US, "page_%03d.jpg", index + 1)));
                try (InputStream input = new BufferedInputStream(new FileInputStream(image))) {
                    int read;
                    while ((read = input.read(buffer)) >= 0) zip.write(buffer, 0, read);
                }
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("OCR.txt"));
            zip.write(buildOcrText(pages).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private static Bitmap decodeForExport(File file, int maxDimension) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int largest = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (largest / sample > maxDimension) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    private static InputStream requireInput(Context context, Uri uri) throws IOException {
        InputStream input = context.getContentResolver().openInputStream(uri);
        if (input == null) throw new IOException("无法读取所选图片");
        return input;
    }

    private static void copyLimited(InputStream input, OutputStream output, long limit)
            throws IOException {
        byte[] buffer = new byte[BUFFER];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) >= 0) {
            total += read;
            if (total > limit) throw new IOException("单张图片超过40MB限制");
            output.write(buffer, 0, read);
        }
    }

    private static File documentDirectory(Context context, long fileId) {
        return new File(new File(context.getFilesDir(), "scan_documents"), String.valueOf(fileId));
    }

    private static String safeName(String name) {
        String clean = name == null ? "OCR扫描文档" : name.trim();
        clean = clean.replaceAll("[\\\\/:*?\"<>|]", "_");
        return clean.isEmpty() ? "OCR扫描文档" : clean;
    }

    private static void clearOldExports(File directory) {
        File[] files = directory.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        for (File file : files) if (file.lastModified() < cutoff) file.delete();
    }

    private static void deleteTree(File target) {
        if (target == null || !target.exists()) return;
        File[] children = target.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        target.delete();
    }
}
