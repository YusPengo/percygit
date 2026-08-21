package com.percy.typhoto;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.CanvasOverlay;
import androidx.media3.effect.Crop;
import androidx.media3.effect.OverlayEffect;
import androidx.media3.effect.ScaleAndRotateTransformation;
import androidx.media3.effect.TextureOverlay;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 使用 Media3 Transformer 将时间段标注烧录进 MP4，并可混入循环背景音乐。
 * 所有导出先写应用缓存，成功后才发布到 MediaStore，失败不会留下半成品。
 */
@UnstableApi
public final class VideoExportManager {
    public interface Callback {
        void onProgress(int percent);

        void onCompleted(@NonNull Uri uri);

        void onError(@NonNull Throwable error);
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Callback callback;
    private final String outputName;
    private Transformer transformer;
    private File temporaryFile;
    private boolean finished;

    private final Runnable progressPoll = new Runnable() {
        @Override
        public void run() {
            if (finished || transformer == null) {
                return;
            }
            ProgressHolder holder = new ProgressHolder();
            int state = transformer.getProgress(holder);
            if (state != Transformer.PROGRESS_STATE_NOT_STARTED) {
                callback.onProgress(Math.max(0, Math.min(99, holder.progress)));
            }
            mainHandler.postDelayed(this, 250L);
        }
    };

    private VideoExportManager(
            @NonNull Context context,
            @NonNull String outputName,
            @NonNull Callback callback) {
        this.context = context.getApplicationContext();
        this.outputName = outputName;
        this.callback = callback;
    }

    @NonNull
    public static VideoExportManager exportVideo(
            @NonNull Context context,
            @NonNull Uri sourceUri,
            @NonNull String sourceName,
            @NonNull String annotationsJson,
            @Nullable Uri backgroundMusic,
            int rotationDegrees,
            long trimStartMs,
            long trimEndMs,
            float cropLeft,
            float cropTop,
            float cropRight,
            float cropBottom,
            @NonNull Callback callback) {
        VideoExportManager manager = new VideoExportManager(context, sourceName, callback);
        manager.startVideo(
                sourceUri,
                annotationsJson,
                backgroundMusic,
                rotationDegrees,
                trimStartMs,
                trimEndMs,
                cropLeft,
                cropTop,
                cropRight,
                cropBottom);
        return manager;
    }

    @NonNull
    public static VideoExportManager exportPhotoWithMusic(
            @NonNull Context context,
            @NonNull Uri flattenedPhotoUri,
            @NonNull String sourceName,
            @NonNull Uri backgroundMusic,
            long durationMs,
            @NonNull Callback callback) {
        VideoExportManager manager = new VideoExportManager(context, sourceName, callback);
        manager.startPhoto(flattenedPhotoUri, backgroundMusic, durationMs);
        return manager;
    }

    public void cancel() {
        if (finished) {
            return;
        }
        finished = true;
        mainHandler.removeCallbacks(progressPoll);
        if (transformer != null) {
            transformer.cancel();
        }
        deleteTemporary();
        ioExecutor.shutdownNow();
    }

    private void startVideo(
            Uri sourceUri,
            String annotationsJson,
            @Nullable Uri backgroundMusic,
            int rotationDegrees,
            long trimStartMs,
            long trimEndMs,
            float cropLeft,
            float cropTop,
            float cropRight,
            float cropBottom) {
        long safeTrimStartMs = Math.max(0L, trimStartMs);
        long safeTrimEndMs = Math.max(safeTrimStartMs + 1L, trimEndMs);
        TimedCanvasOverlay overlay = new TimedCanvasOverlay(
                annotationsJson, safeTrimStartMs);
        OverlayEffect overlayEffect = new OverlayEffect(
                Collections.<TextureOverlay>singletonList(overlay));
        List<Effect> videoEffects = new ArrayList<>();
        videoEffects.add(overlayEffect);
        float[] crop = normalizeCrop(cropLeft, cropTop, cropRight, cropBottom);
        if (!isFullCrop(crop)) {
            // Media3 Crop 使用 OpenGL 归一化坐标：
            // x 从 -1（左）到 1（右），y 从 -1（下）到 1（上）。
            // 预览裁剪框与视频画面一起旋转，所以先按源画面裁剪，再执行旋转。
            float leftNdc = crop[0] * 2f - 1f;
            float rightNdc = crop[2] * 2f - 1f;
            float bottomNdc = 1f - crop[3] * 2f;
            float topNdc = 1f - crop[1] * 2f;
            videoEffects.add(new Crop(
                    leftNdc,
                    rightNdc,
                    bottomNdc,
                    topNdc));
        }
        int normalizedRotation = normalizeRotation(rotationDegrees);
        if (normalizedRotation != 0) {
            // Android View 的正角度为顺时针；Media3 的正角度为逆时针。
            // 使用等价的逆时针角度，保证预览方向和最终文件一致。
            int media3CounterClockwiseRotation = (360 - normalizedRotation) % 360;
            videoEffects.add(new ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees(media3CounterClockwiseRotation)
                    .build());
        }
        Effects effects = new Effects(
                Collections.emptyList(),
                videoEffects);
        MediaItem sourceItem = new MediaItem.Builder()
                .setUri(sourceUri)
                .setClippingConfiguration(
                        new MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(safeTrimStartMs)
                                .setEndPositionMs(safeTrimEndMs)
                                .build())
                .build();
        EditedMediaItem videoItem = new EditedMediaItem.Builder(
                sourceItem)
                .setEffects(effects)
                .build();
        EditedMediaItemSequence mainSequence =
                EditedMediaItemSequence.withAudioAndVideoFrom(
                        Collections.singletonList(videoItem));
        Composition composition;
        if (backgroundMusic == null) {
            composition = new Composition.Builder(mainSequence).build();
        } else {
            composition = new Composition.Builder(
                    mainSequence, loopingMusicSequence(backgroundMusic)).build();
        }
        startTransformer(composition);
    }

    private void startPhoto(Uri photoUri, Uri backgroundMusic, long durationMs) {
        long safeDurationMs = Math.max(
                PhotoMusicStore.MIN_DURATION_MS,
                Math.min(PhotoMusicStore.MAX_DURATION_MS, durationMs));
        MediaItem mediaItem = new MediaItem.Builder()
                .setUri(photoUri)
                .setImageDurationMs(safeDurationMs)
                .build();
        EditedMediaItem photoItem = new EditedMediaItem.Builder(mediaItem)
                .setFrameRate(30)
                .build();
        EditedMediaItemSequence photoSequence =
                EditedMediaItemSequence.withVideoFrom(
                        Collections.singletonList(photoItem));
        Composition composition = new Composition.Builder(
                photoSequence, loopingMusicSequence(backgroundMusic)).build();
        startTransformer(composition);
    }

    private static EditedMediaItemSequence loopingMusicSequence(Uri musicUri) {
        EditedMediaItem musicItem = new EditedMediaItem.Builder(
                MediaItem.fromUri(musicUri)).build();
        return EditedMediaItemSequence.withAudioFrom(
                        Collections.singletonList(musicItem))
                .buildUpon()
                .setIsLooping(true)
                .build();
    }

    private void startTransformer(Composition composition) {
        temporaryFile = new File(
                context.getCacheDir(),
                "ty_export_" + UUID.randomUUID() + ".mp4");
        if (temporaryFile.exists() && !temporaryFile.delete()) {
            finishError(new IllegalStateException("无法准备视频导出缓存"));
            return;
        }
        transformer = new Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(new Transformer.Listener() {
                    @Override
                    public void onCompleted(
                            @NonNull Composition completedComposition,
                            @NonNull ExportResult exportResult) {
                        publishTemporary();
                    }

                    @Override
                    public void onError(
                            @NonNull Composition failedComposition,
                            @NonNull ExportResult exportResult,
                            @NonNull ExportException exportException) {
                        finishError(exportException);
                    }
                })
                .build();
        try {
            transformer.start(composition, temporaryFile.getAbsolutePath());
            callback.onProgress(0);
            mainHandler.post(progressPoll);
        } catch (RuntimeException error) {
            finishError(error);
        }
    }

    private void publishTemporary() {
        mainHandler.removeCallbacks(progressPoll);
        callback.onProgress(100);
        ioExecutor.execute(() -> {
            try {
                Uri output = VideoExportRepository.publishMp4(
                        context, temporaryFile, outputName);
                mainHandler.post(() -> finishSuccess(output));
            } catch (Throwable error) {
                mainHandler.post(() -> finishError(error));
            }
        });
    }

    private void finishSuccess(Uri output) {
        if (finished) {
            return;
        }
        finished = true;
        mainHandler.removeCallbacks(progressPoll);
        deleteTemporary();
        ioExecutor.shutdown();
        callback.onCompleted(output);
    }

    private void finishError(Throwable error) {
        if (finished) {
            return;
        }
        finished = true;
        mainHandler.removeCallbacks(progressPoll);
        deleteTemporary();
        ioExecutor.shutdownNow();
        callback.onError(error);
    }

    private void deleteTemporary() {
        if (temporaryFile != null && temporaryFile.exists()) {
            // 缓存文件没有用户数据价值，失败时直接删除。
            //noinspection ResultOfMethodCallIgnored
            temporaryFile.delete();
        }
    }

    private static int normalizeRotation(int rotationDegrees) {
        int normalized = rotationDegrees % 360;
        if (normalized < 0) {
            normalized += 360;
        }
        return (normalized / 90) * 90;
    }

    private static float[] normalizeCrop(
            float left,
            float top,
            float right,
            float bottom) {
        if (!Float.isFinite(left)
                || !Float.isFinite(top)
                || !Float.isFinite(right)
                || !Float.isFinite(bottom)) {
            return new float[]{0f, 0f, 1f, 1f};
        }
        float safeLeft = Math.max(0f, Math.min(0.98f, left));
        float safeTop = Math.max(0f, Math.min(0.98f, top));
        float safeRight = Math.max(
                safeLeft + 0.02f, Math.min(1f, right));
        float safeBottom = Math.max(
                safeTop + 0.02f, Math.min(1f, bottom));
        return new float[]{safeLeft, safeTop, safeRight, safeBottom};
    }

    private static boolean isFullCrop(float[] crop) {
        return crop[0] < 0.0005f
                && crop[1] < 0.0005f
                && crop[2] > 0.9995f
                && crop[3] > 0.9995f;
    }

    /** 从标注工程 JSON 创建随帧时间变化的透明叠加层。 */
    private static final class TimedCanvasOverlay extends CanvasOverlay {
        private final List<DrawItem> items;
        private final float sourceWidth;
        private final float sourceHeight;
        private final long sourceTimeOffsetMs;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        TimedCanvasOverlay(String json, long sourceTimeOffsetMs) {
            super(true);
            ParsedProject project = parseProject(json);
            items = project.items;
            sourceWidth = Math.max(1f, project.width);
            sourceHeight = Math.max(1f, project.height);
            this.sourceTimeOffsetMs = Math.max(0L, sourceTimeOffsetMs);
        }

        @Override
        public void onDraw(@NonNull Canvas canvas, long presentationTimeUs) {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
            long timeMs = sourceTimeOffsetMs + presentationTimeUs / 1_000L;
            float scaleX = canvas.getWidth() / sourceWidth;
            float scaleY = canvas.getHeight() / sourceHeight;
            float strokeScale = (scaleX + scaleY) * 0.5f;
            for (DrawItem item : items) {
                if (timeMs >= item.startMs && timeMs < item.endMs) {
                    item.draw(canvas, paint, scaleX, scaleY, strokeScale);
                }
            }
        }
    }

    private static ParsedProject parseProject(String json) {
        List<DrawItem> result = new ArrayList<>();
        float width = 1f;
        float height = 1f;
        try {
            JSONObject root = new JSONObject(json);
            width = (float) root.optDouble(
                    "imageWidth", root.optDouble("canvasWidth", 1d));
            height = (float) root.optDouble(
                    "imageHeight", root.optDouble("canvasHeight", 1d));
            JSONArray array = root.optJSONArray("items");
            if (array != null) {
                for (int index = 0; index < array.length(); index++) {
                    JSONObject item = array.optJSONObject(index);
                    if (item == null) {
                        continue;
                    }
                    DrawItem parsed = DrawItem.from(item);
                    if (parsed != null) {
                        result.add(parsed);
                    }
                }
            }
        } catch (JSONException ignored) {
            // 损坏的工程仍允许输出原视频，只是不叠加标注。
        }
        return new ParsedProject(width, height, result);
    }

    private static final class ParsedProject {
        final float width;
        final float height;
        final List<DrawItem> items;

        ParsedProject(float width, float height, List<DrawItem> items) {
            this.width = width;
            this.height = height;
            this.items = items;
        }
    }

    private static final class DrawItem {
        static final int RECTANGLE = 1;
        static final int ARROW = 2;
        static final int TEXT = 3;
        static final int MOSAIC = 4;

        int type;
        int color;
        float stroke;
        float x1;
        float y1;
        float x2;
        float y2;
        float textSize;
        String text;
        long startMs;
        long endMs;

        @Nullable
        static DrawItem from(JSONObject object) {
            DrawItem item = new DrawItem();
            String type = object.optString("type", "");
            if ("rectangle".equals(type)) {
                item.type = RECTANGLE;
            } else if ("arrow".equals(type)) {
                item.type = ARROW;
            } else if ("text".equals(type)) {
                item.type = TEXT;
            } else if ("mosaic".equals(type)) {
                item.type = MOSAIC;
            } else {
                return null;
            }
            item.color = object.optInt("color", Color.RED);
            item.stroke = (float) object.optDouble("stroke", 8d);
            item.startMs = Math.max(0L, object.optLong("startMs", 0L));
            item.endMs = object.optLong("endMs", Long.MAX_VALUE);
            if (item.endMs <= item.startMs) {
                return null;
            }
            if (item.type == TEXT) {
                item.x1 = value(object, "x");
                item.y1 = value(object, "y");
                item.text = object.optString("text", "");
            item.textSize = (float) object.optDouble("textSize", 48d);
                if (item.text.isEmpty()) {
                    return null;
                }
            } else {
                item.x1 = value(object, "x1");
                item.y1 = value(object, "y1");
                item.x2 = value(object, "x2");
                item.y2 = value(object, "y2");
                if (item.type == MOSAIC) {
                    item.textSize = (float) object.optDouble(
                            "blockSize", object.optDouble("mosaicSize", 24d));
                }
            }
            return item;
        }

        void draw(
                Canvas canvas,
                Paint paint,
                float scaleX,
                float scaleY,
                float strokeScale) {
            paint.setColor(color);
            if (type == TEXT) {
                paint.setStyle(Paint.Style.FILL);
                paint.setTextSize(textSize * strokeScale);
                paint.setTypeface(android.graphics.Typeface.create(
                        android.graphics.Typeface.DEFAULT,
                        android.graphics.Typeface.BOLD));
                canvas.drawText(text, x1 * scaleX, y1 * scaleY, paint);
                return;
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(Math.max(1f, stroke * strokeScale));
            float sx = x1 * scaleX;
            float sy = y1 * scaleY;
            float ex = x2 * scaleX;
            float ey = y2 * scaleY;
            if (type == MOSAIC) {
                drawMosaic(canvas, paint, sx, sy, ex, ey, textSize * strokeScale);
                return;
            }
            if (type == RECTANGLE) {
                canvas.drawRect(
                        Math.min(sx, ex), Math.min(sy, ey),
                        Math.max(sx, ex), Math.max(sy, ey), paint);
                return;
            }
            canvas.drawLine(sx, sy, ex, ey, paint);
            float angle = (float) Math.atan2(ey - sy, ex - sx);
            float distance = (float) Math.hypot(ex - sx, ey - sy);
            float length = Math.max(
                    paint.getStrokeWidth() * 5f,
                    Math.min(distance * 0.28f, paint.getStrokeWidth() * 12f));
            float wing = (float) Math.toRadians(28d);
            Path head = new Path();
            head.moveTo(
                    ex - length * (float) Math.cos(angle - wing),
                    ey - length * (float) Math.sin(angle - wing));
            head.lineTo(ex, ey);
            head.lineTo(
                    ex - length * (float) Math.cos(angle + wing),
                    ey - length * (float) Math.sin(angle + wing));
            canvas.drawPath(head, paint);
        }

        private static void drawMosaic(
                Canvas canvas,
                Paint paint,
                float x1,
                float y1,
                float x2,
                float y2,
                float requestedBlockSize) {
            float left = Math.min(x1, x2);
            float top = Math.min(y1, y2);
            float right = Math.max(x1, x2);
            float bottom = Math.max(y1, y2);
            if (right - left < 1f || bottom - top < 1f) {
                return;
            }
            float block = Math.max(8f, Math.min(48f, requestedBlockSize));
            int columns = Math.max(1, (int) Math.ceil((right - left) / block));
            int rows = Math.max(1, (int) Math.ceil((bottom - top) / block));
            int maxCells = 3_600;
            if ((long) columns * rows > maxCells) {
                block *= (float) Math.sqrt(((double) columns * rows) / maxCells);
            }
            int[] tones = {
                    Color.rgb(72, 72, 72),
                    Color.rgb(112, 112, 112),
                    Color.rgb(154, 154, 154),
                    Color.rgb(96, 96, 96)
            };
            paint.setStyle(Paint.Style.FILL);
            int rowIndex = 0;
            for (float y = top; y < bottom; y += block, rowIndex++) {
                int columnIndex = 0;
                for (float x = left; x < right; x += block, columnIndex++) {
                    paint.setColor(tones[(rowIndex * 3 + columnIndex * 5) % tones.length]);
                    canvas.drawRect(
                            x,
                            y,
                            Math.min(right, x + block + 0.5f),
                            Math.min(bottom, y + block + 0.5f),
                            paint);
                }
            }
        }

        private static float value(JSONObject object, String key) {
            return (float) object.optDouble(key, 0d);
        }
    }
}
