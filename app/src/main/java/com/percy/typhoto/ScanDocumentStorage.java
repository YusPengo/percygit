package com.percy.typhoto;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.media.ExifInterface;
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
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ScanDocumentStorage {
    public static final String FORMAT_PDF = "pdf";
    public static final String FORMAT_PDF_BW = "pdf_bw";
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
        File output = new File(directory, safeName(title) + "." + extension(format));
        if (FORMAT_PDF.equals(format)) writePdf(output, pages, false);
        else if (FORMAT_PDF_BW.equals(format)) writePdf(output, pages, true);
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
        if (FORMAT_PDF.equals(format) || FORMAT_PDF_BW.equals(format)) {
            return "application/pdf";
        }
        if (FORMAT_DOCX.equals(format)) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if (FORMAT_TXT.equals(format)) return "text/plain";
        return "application/zip";
    }

    @NonNull
    public static String extension(@NonNull String format) {
        return FORMAT_PDF_BW.equals(format) ? FORMAT_PDF : format;
    }

    /**
     * 按拍摄时写入的 EXIF 方向将图片像素转正；黑白模式同时生成灰度页面。
     * 处理完成后 EXIF 方向归一，后续 PDF、Word 缩略图和系统相册方向保持一致。
     */
    public static void normalizeCapturedPage(@NonNull File image, boolean blackWhite)
            throws IOException {
        if (!image.isFile()) throw new IOException("扫描图片不存在");
        int orientation;
        try {
            orientation = new ExifInterface(image.getAbsolutePath()).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (RuntimeException error) {
            orientation = ExifInterface.ORIENTATION_NORMAL;
        }
        if (orientation == ExifInterface.ORIENTATION_NORMAL && !blackWhite) return;

        Bitmap source = decodeForExport(image, 3200);
        if (source == null) throw new IOException("无法读取扫描图片");
        Bitmap oriented = source;
        Bitmap outputBitmap = null;
        File staging = File.createTempFile(".page-", ".jpg", image.getParentFile());
        try {
            Matrix matrix = exifMatrix(orientation);
            if (!matrix.isIdentity()) {
                oriented = Bitmap.createBitmap(source, 0, 0,
                        source.getWidth(), source.getHeight(), matrix, true);
            }
            if (blackWhite) {
                outputBitmap = createDocumentBlackWhite(oriented);
            } else {
                outputBitmap = oriented;
            }
            try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(staging))) {
                if (!outputBitmap.compress(Bitmap.CompressFormat.JPEG, 94, stream)) {
                    throw new IOException("无法编码扫描图片");
                }
            }
            Files.move(staging.toPath(), image.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (OutOfMemoryError error) {
            throw new IOException("扫描图片分辨率过高，方向处理内存不足", error);
        } finally {
            if (staging.exists()) staging.delete();
            if (outputBitmap != null && outputBitmap != oriented && !outputBitmap.isRecycled()) {
                outputBitmap.recycle();
            }
            if (oriented != source && !oriented.isRecycled()) oriented.recycle();
            if (!source.isRecycled()) source.recycle();
        }
    }

    private static void writePdf(
            File output, List<ScanDocumentPage> pages, boolean blackWhite) throws IOException {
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
                Bitmap rendered = blackWhite ? createDocumentBlackWhite(bitmap) : bitmap;
                canvas.drawBitmap(rendered, null,
                        new RectF(left, top, left + width, top + height), paint);
                if (rendered != bitmap && !rendered.isRecycled()) rendered.recycle();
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

    private static Matrix exifMatrix(int orientation) {
        Matrix matrix = new Matrix();
        if (orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL) {
            matrix.setScale(-1f, 1f);
        } else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) {
            matrix.setRotate(180f);
        } else if (orientation == ExifInterface.ORIENTATION_FLIP_VERTICAL) {
            matrix.setRotate(180f);
            matrix.postScale(-1f, 1f);
        } else if (orientation == ExifInterface.ORIENTATION_TRANSPOSE) {
            matrix.setRotate(90f);
            matrix.postScale(-1f, 1f);
        } else if (orientation == ExifInterface.ORIENTATION_ROTATE_90) {
            matrix.setRotate(90f);
        } else if (orientation == ExifInterface.ORIENTATION_TRANSVERSE) {
            matrix.setRotate(-90f);
            matrix.postScale(-1f, 1f);
        } else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) {
            matrix.setRotate(270f);
        }
        return matrix;
    }

    /**
     * 文档扫描黑白效果：按局部亮度自适应二值化，输出只包含白色背景和黑色文字/线条。
     * 与简单降低饱和度不同，阴影和偏色纸张会被提亮为白底。
     */
    private static Bitmap createDocumentBlackWhite(Bitmap source) throws IOException {
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) throw new IOException("扫描图片尺寸无效");
        long pixelCount = (long) width * height;
        if (pixelCount > 12_000_000L) throw new IOException("扫描图片尺寸过大");
        final int tileSize = 64;
        int tileColumns = (width + tileSize - 1) / tileSize;
        int tileRows = (height + tileSize - 1) / tileSize;
        try {
            int[] pixels = new int[(int) pixelCount];
            source.getPixels(pixels, 0, width, 0, 0, width, height);
            long[] sums = new long[tileColumns * tileRows];
            int[] counts = new int[sums.length];
            for (int y = 0; y < height; y++) {
                int tileY = y / tileSize;
                int row = y * width;
                for (int x = 0; x < width; x++) {
                    int color = pixels[row + x];
                    int luminance = (((color >> 16) & 0xFF) * 77
                            + ((color >> 8) & 0xFF) * 150
                            + (color & 0xFF) * 29) >> 8;
                    int tile = tileY * tileColumns + x / tileSize;
                    sums[tile] += luminance;
                    counts[tile]++;
                }
            }
            int[] means = new int[sums.length];
            for (int tile = 0; tile < sums.length; tile++) {
                means[tile] = counts[tile] == 0 ? 255 : (int) (sums[tile] / counts[tile]);
            }
            int[] thresholds = new int[sums.length];
            for (int tileY = 0; tileY < tileRows; tileY++) {
                for (int tileX = 0; tileX < tileColumns; tileX++) {
                    int total = 0;
                    int nearby = 0;
                    for (int offsetY = -1; offsetY <= 1; offsetY++) {
                        int neighborY = tileY + offsetY;
                        if (neighborY < 0 || neighborY >= tileRows) continue;
                        for (int offsetX = -1; offsetX <= 1; offsetX++) {
                            int neighborX = tileX + offsetX;
                            if (neighborX < 0 || neighborX >= tileColumns) continue;
                            total += means[neighborY * tileColumns + neighborX];
                            nearby++;
                        }
                    }
                    int localMean = nearby == 0 ? 255 : total / nearby;
                    thresholds[tileY * tileColumns + tileX] =
                            Math.max(45, Math.min(225, localMean - 18));
                }
            }
            for (int y = 0; y < height; y++) {
                int tileY = y / tileSize;
                int row = y * width;
                for (int x = 0; x < width; x++) {
                    int color = pixels[row + x];
                    int luminance = (((color >> 16) & 0xFF) * 77
                            + ((color >> 8) & 0xFF) * 150
                            + (color & 0xFF) * 29) >> 8;
                    int threshold = thresholds[tileY * tileColumns + x / tileSize];
                    pixels[row + x] = luminance >= threshold ? Color.WHITE : Color.BLACK;
                }
            }
            Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            result.setPixels(pixels, 0, width, 0, 0, width, height);
            return result;
        } catch (OutOfMemoryError error) {
            throw new IOException("生成白底黑字扫描效果时内存不足", error);
        }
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
        String clean = name == null ? "OCR扫描" : name.trim();
        clean = clean.replaceAll("[\\\\/:*?\"<>|]", "_");
        return clean.isEmpty() ? "OCR扫描" : clean;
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
