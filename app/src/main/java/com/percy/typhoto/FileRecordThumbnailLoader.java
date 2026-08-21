package com.percy.typhoto;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfRenderer;
import android.media.ThumbnailUtils;
import android.os.ParcelFileDescriptor;
import android.util.Size;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/** 为文件记录列表生成固定尺寸缩略图；失败时由列表显示文件类型占位文字。 */
final class FileRecordThumbnailLoader {
    private static final int BLUE = Color.rgb(21, 94, 239);
    private static final int TEXT = Color.rgb(16, 24, 40);
    private static final int SECONDARY = Color.rgb(71, 84, 103);
    private static final int GRID = Color.rgb(208, 213, 221);

    private FileRecordThumbnailLoader() {
    }

    @Nullable
    static Bitmap load(
            @NonNull Context context,
            @NonNull FileRecordEntry entry,
            int width,
            int height) {
        File file = new File(entry.getFilePath());
        if (!file.isFile()) {
            return documentPreview(entry, width, height);
        }
        try {
            if (entry.isPhoto()) {
                return loadImage(file, width, height);
            }
            if (entry.isVideo()) {
                return ThumbnailUtils.createVideoThumbnail(
                        file, new Size(width, height), null);
            }
            if (FileRecordEntry.FORMAT_PDF.equals(entry.getFormat())) {
                Bitmap pdf = loadPdf(file, width, height);
                return pdf == null ? documentPreview(entry, width, height) : pdf;
            }
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
            // 单条缩略图失败不影响列表；下方统一生成轻量文件类型预览。
        }
        return documentPreview(entry, width, height);
    }

    @NonNull
    private static Bitmap loadImage(File file, int width, int height) throws IOException {
        ImageDecoder.Source source = ImageDecoder.createSource(file);
        return ImageDecoder.decodeBitmap(source, (decoder, info, ignored) -> {
            int sourceWidth = Math.max(1, info.getSize().getWidth());
            int sourceHeight = Math.max(1, info.getSize().getHeight());
            float scale = Math.min(
                    1f,
                    Math.max(width / (float) sourceWidth, height / (float) sourceHeight));
            decoder.setTargetSize(
                    Math.max(1, Math.round(sourceWidth * scale)),
                    Math.max(1, Math.round(sourceHeight * scale)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setMemorySizePolicy(ImageDecoder.MEMORY_POLICY_LOW_RAM);
        });
    }

    @Nullable
    private static Bitmap loadPdf(File file, int width, int height) throws IOException {
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(
                file, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(descriptor)) {
            if (renderer.getPageCount() == 0) {
                return null;
            }
            try (PdfRenderer.Page page = renderer.openPage(0)) {
                Bitmap bitmap = Bitmap.createBitmap(
                        Math.max(1, width), Math.max(1, height), Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.WHITE);
                float scale = Math.min(
                        width / (float) Math.max(1, page.getWidth()),
                        height / (float) Math.max(1, page.getHeight()));
                int renderWidth = Math.max(1, Math.round(page.getWidth() * scale));
                int renderHeight = Math.max(1, Math.round(page.getHeight() * scale));
                int left = Math.max(0, (width - renderWidth) / 2);
                int top = Math.max(0, (height - renderHeight) / 2);
                page.render(
                        bitmap,
                        new android.graphics.Rect(left, top, left + renderWidth, top + renderHeight),
                        null,
                        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return bitmap;
            }
        }
    }

    @NonNull
    private static Bitmap documentPreview(FileRecordEntry entry, int width, int height) {
        Bitmap bitmap = Bitmap.createBitmap(
                Math.max(1, width), Math.max(1, height), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStrokeWidth(Math.max(1f, width / 120f));
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(GRID);
        canvas.drawRoundRect(
                new RectF(2f, 2f, width - 2f, height - 2f),
                width * 0.05f,
                width * 0.05f,
                paint);

        if (FileRecordEntry.FORMAT_XLSX.equals(entry.getFormat())) {
            drawSpreadsheet(canvas, paint, width, height, entry.getEditableText());
        } else if (entry.isAudio()) {
            drawWaveform(canvas, paint, width, height);
        } else {
            drawDocument(canvas, paint, width, height, entry);
        }
        return bitmap;
    }

    private static void drawSpreadsheet(
            Canvas canvas, Paint paint, int width, int height, String content) {
        paint.setColor(BLUE);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRect(0f, 0f, width, height * 0.2f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(GRID);
        float top = height * 0.2f;
        int columns = 4;
        int rows = 5;
        for (int column = 0; column <= columns; column++) {
            float x = column * width / (float) columns;
            canvas.drawLine(x, top, x, height, paint);
        }
        for (int row = 0; row <= rows; row++) {
            float y = top + row * (height - top) / rows;
            canvas.drawLine(0f, y, width, y, paint);
        }
        String firstCell = firstMeaningfulLine(content);
        if (!firstCell.isEmpty()) {
            drawText(canvas, firstCell, width * 0.04f, top + height * 0.12f,
                    Math.max(8f, width * 0.07f), SECONDARY, false, width * 0.44f);
        }
    }

    private static void drawWaveform(Canvas canvas, Paint paint, int width, int height) {
        paint.setColor(BLUE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2f, width * 0.025f));
        float center = height / 2f;
        float step = width / 13f;
        for (int index = 1; index < 12; index++) {
            float amplitude = height * (0.12f + (index % 4) * 0.055f);
            float x = index * step;
            canvas.drawLine(x, center - amplitude, x, center + amplitude, paint);
        }
        drawText(canvas, "语音", width * 0.05f, height * 0.9f,
                Math.max(9f, width * 0.08f), SECONDARY, true, width * 0.9f);
    }

    private static void drawDocument(
            Canvas canvas, Paint paint, int width, int height, FileRecordEntry entry) {
        String extension = extension(entry.getName());
        drawText(canvas, extension, width * 0.06f, height * 0.2f,
                Math.max(10f, width * 0.1f), BLUE, true, width * 0.88f);
        String text = firstMeaningfulLine(DocumentRichText.plainText(entry.getEditableText()));
        if (text.isEmpty()) {
            text = entry.getName();
        }
        float y = height * 0.38f;
        for (int line = 0; line < 4; line++) {
            if (line == 0) {
                drawText(canvas, text, width * 0.06f, y,
                        Math.max(8f, width * 0.065f), TEXT, false, width * 0.86f);
            } else {
                paint.setColor(GRID);
                paint.setStyle(Paint.Style.FILL);
                float lineWidth = width * (0.82f - line * 0.1f);
                canvas.drawRoundRect(
                        new RectF(width * 0.06f, y - height * 0.018f,
                                width * 0.06f + lineWidth, y + height * 0.018f),
                        3f, 3f, paint);
            }
            y += height * 0.15f;
        }
    }

    private static void drawText(
            Canvas canvas,
            String text,
            float x,
            float baseline,
            float textSize,
            int color,
            boolean bold,
            float maxWidth) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setTextSize(textSize);
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        String safe = text == null ? "" : text.replace('\n', ' ').trim();
        while (safe.length() > 1 && paint.measureText(safe) > maxWidth) {
            safe = safe.substring(0, safe.length() - 1);
        }
        canvas.drawText(safe, x, baseline, paint);
    }

    private static String firstMeaningfulLine(String content) {
        if (content == null) {
            return "";
        }
        for (String line : content.split("[\\r\\n\\t]+")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return trimmed;
            }
        }
        return "";
    }

    private static String extension(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < name.length()) {
            return name.substring(dot + 1).toUpperCase(Locale.ROOT);
        }
        return "FILE";
    }
}
