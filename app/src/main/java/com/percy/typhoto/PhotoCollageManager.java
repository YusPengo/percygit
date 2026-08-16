package com.percy.typhoto;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 将 2 至 9 张图片按可编辑的视窗布局合成为单张 JPEG。 */
public final class PhotoCollageManager {
    public static final int MIN_PHOTO_COUNT = 2;
    public static final int MAX_PHOTO_COUNT = 9;

    private static final int MAX_OUTPUT_DIMENSION = 2_048;

    private PhotoCollageManager() {
    }

    /**
     * 保留旧调用方式，默认生成方形网格。
     */
    @NonNull
    public static Uri createCollage(
            @NonNull Context context,
            @NonNull List<Uri> sourceUris) throws IOException {
        List<CompositionLayoutConfig.ItemTransform> transforms =
                new ArrayList<>(sourceUris.size());
        for (int index = 0; index < sourceUris.size(); index++) {
            transforms.add(new CompositionLayoutConfig.ItemTransform(1f, 0f, 0f));
        }
        return createCollage(
                context,
                sourceUris,
                new CompositionLayoutConfig(
                        CompositionLayoutConfig.Mode.GRID,
                        transforms));
    }

    /**
     * 按编辑页确定的模板、顺序及各视窗的缩放和平移生成 JPEG。
     */
    @NonNull
    public static Uri createCollage(
            @NonNull Context context,
            @NonNull List<Uri> sourceUris,
            @NonNull CompositionLayoutConfig layoutConfig) throws IOException {
        int count = sourceUris.size();
        if (count < MIN_PHOTO_COUNT || count > MAX_PHOTO_COUNT) {
            throw new IllegalArgumentException("拼图必须选择 2 至 9 张图片");
        }

        int outputWidth = Math.min(
                MAX_OUTPUT_DIMENSION,
                CompositionLayoutConfig.outputWidth(layoutConfig.getMode(), false));
        int outputHeight = Math.min(
                MAX_OUTPUT_DIMENSION,
                CompositionLayoutConfig.outputHeight(layoutConfig.getMode(), false));
        int gutter = CompositionLayoutConfig.photoGutterPixels(context);

        Bitmap collage = null;
        try {
            collage = Bitmap.createBitmap(
                    outputWidth, outputHeight, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(collage);
            canvas.drawColor(Color.WHITE);
            Paint bitmapPaint = new Paint(
                    Paint.ANTI_ALIAS_FLAG
                            | Paint.DITHER_FLAG
                            | Paint.FILTER_BITMAP_FLAG);

            for (int index = 0; index < count; index++) {
                Uri source = sourceUris.get(index);
                if (source == null) {
                    throw new IOException("图片地址无效");
                }

                RectF destination = CompositionLayoutConfig.cellRect(
                        index,
                        count,
                        layoutConfig.getMode(),
                        0f,
                        0f,
                        outputWidth,
                        outputHeight);
                destination.inset(gutter, gutter);

                Bitmap decoded = null;
                try {
                    decoded = PhotoRepository.loadEditableBitmap(
                            context,
                            source,
                            Math.min(
                                    1_536,
                                    Math.max(
                                            640,
                                            Math.round(Math.max(
                                                    destination.width(),
                                                    destination.height()) * 2f))));
                    drawTransformedCrop(
                            canvas,
                            decoded,
                            destination,
                            bitmapPaint,
                            layoutConfig.getTransform(index));
                } finally {
                    if (decoded != null && !decoded.isRecycled()) {
                        decoded.recycle();
                    }
                }
            }

            return PhotoRepository.saveEditedBitmap(
                    context, collage, "TY_COLLAGE.jpg");
        } catch (OutOfMemoryError error) {
            throw new IOException("设备内存不足，无法生成拼图", error);
        } catch (RuntimeException error) {
            throw new IOException("拼图生成失败", error);
        } finally {
            if (collage != null && !collage.isRecycled()) {
                collage.recycle();
            }
        }
    }

    private static void drawTransformedCrop(
            Canvas canvas,
            Bitmap bitmap,
            RectF destination,
            Paint paint,
            CompositionLayoutConfig.ItemTransform transform) throws IOException {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (width <= 0 || height <= 0
                || destination.width() <= 0f || destination.height() <= 0f) {
            throw new IOException("图片尺寸无效");
        }

        RectF sourceBounds = CompositionLayoutConfig.sourceCrop(
                width,
                height,
                destination.width(),
                destination.height(),
                transform);
        int left = Math.max(0, (int) Math.floor(sourceBounds.left));
        int top = Math.max(0, (int) Math.floor(sourceBounds.top));
        int right = Math.min(width, (int) Math.ceil(sourceBounds.right));
        int bottom = Math.min(height, (int) Math.ceil(sourceBounds.bottom));
        if (right <= left || bottom <= top) {
            throw new IOException("图片裁切范围无效");
        }
        canvas.drawBitmap(
                bitmap,
                new Rect(left, top, right, bottom),
                destination,
                paint);
    }
}
