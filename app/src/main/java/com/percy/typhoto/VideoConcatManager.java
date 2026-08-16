package com.percy.typhoto;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.Crop;
import androidx.media3.effect.Presentation;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 顺序拼接多个视频，并支持逐片段视窗裁切以及横屏、竖屏、方形输出。
 *
 * <p>编辑页明确按“顺序拼接”展示，不把该能力误表述为多个视频同时播放。</p>
 */
@UnstableApi
public final class VideoConcatManager {
    private static final String TAG = "TyVideoConcat";

    public interface Callback {
        void onProgress(int percent);

        void onCompleted(@NonNull Uri outputUri);

        void onError(@NonNull Throwable error);
    }

    private final Context context;
    private final Callback callback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService publishExecutor = Executors.newSingleThreadExecutor();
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

    private VideoConcatManager(
            @NonNull Context context,
            @NonNull Callback callback) {
        this.context = context.getApplicationContext();
        this.callback = callback;
    }

    /**
     * 保留原接口：按选择顺序直接拼接，使用源视频画面比例。
     */
    @NonNull
    public static VideoConcatManager start(
            @NonNull Context context,
            @NonNull List<Uri> sourceUris,
            @NonNull Callback callback) {
        return startInternal(context, sourceUris, null, callback);
    }

    /**
     * 按编辑页的片段顺序、输出方向以及每个片段的视窗位置进行真实转码。
     */
    @NonNull
    public static VideoConcatManager startEditedSequence(
            @NonNull Context context,
            @NonNull List<Uri> sourceUris,
            @NonNull CompositionLayoutConfig layoutConfig,
            @NonNull Callback callback) {
        return startInternal(context, sourceUris, layoutConfig, callback);
    }

    @NonNull
    private static VideoConcatManager startInternal(
            @NonNull Context context,
            @NonNull List<Uri> sourceUris,
            @Nullable CompositionLayoutConfig layoutConfig,
            @NonNull Callback callback) {
        if (sourceUris.size() < 2) {
            throw new IllegalArgumentException("至少需要两个视频");
        }
        if (layoutConfig != null
                && layoutConfig.getItemTransforms().size() != sourceUris.size()) {
            throw new IllegalArgumentException("视频视窗参数数量不匹配");
        }
        VideoConcatManager manager = new VideoConcatManager(context, callback);
        manager.startTransform(sourceUris, layoutConfig);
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
        publishExecutor.shutdownNow();
    }

    private void startTransform(
            List<Uri> sourceUris,
            @Nullable CompositionLayoutConfig layoutConfig) {
        List<EditedMediaItem> items = new ArrayList<>(sourceUris.size());
        for (int index = 0; index < sourceUris.size(); index++) {
            Uri uri = sourceUris.get(index);
            if (uri == null) {
                finishError(new IllegalArgumentException("视频地址无效"));
                return;
            }
            EditedMediaItem.Builder builder =
                    new EditedMediaItem.Builder(MediaItem.fromUri(uri));
            if (layoutConfig != null) {
                try {
                    Effect crop = createCropEffect(
                            uri,
                            layoutConfig.getMode(),
                            layoutConfig.getTransform(index));
                    builder.setEffects(new Effects(
                            Collections.emptyList(),
                            Collections.singletonList(crop)));
                } catch (RuntimeException error) {
                    finishError(error);
                    return;
                }
            }
            items.add(builder.build());
        }

        EditedMediaItemSequence sequence =
                EditedMediaItemSequence.withAudioAndVideoFrom(items);
        Composition.Builder compositionBuilder = new Composition.Builder(sequence);
        if (layoutConfig != null) {
            int outputWidth = CompositionLayoutConfig.outputWidth(
                    layoutConfig.getMode(), true);
            int outputHeight = CompositionLayoutConfig.outputHeight(
                    layoutConfig.getMode(), true);
            compositionBuilder.setEffects(new Effects(
                    Collections.emptyList(),
                    Collections.singletonList(
                            Presentation.createForWidthAndHeight(
                                    outputWidth,
                                    outputHeight,
                                    Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))));
        }
        Composition composition = compositionBuilder.build();

        temporaryFile = new File(
                context.getCacheDir(),
                "ty_concat_" + UUID.randomUUID() + ".mp4");
        if (temporaryFile.exists() && !temporaryFile.delete()) {
            finishError(new IllegalStateException("无法准备视频拼接缓存"));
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

    @NonNull
    private Effect createCropEffect(
            @NonNull Uri uri,
            @NonNull CompositionLayoutConfig.Mode mode,
            @NonNull CompositionLayoutConfig.ItemTransform transform) {
        int[] dimensions = readDisplayDimensions(uri);
        int outputWidth = CompositionLayoutConfig.outputWidth(mode, true);
        int outputHeight = CompositionLayoutConfig.outputHeight(mode, true);
        android.graphics.RectF crop = CompositionLayoutConfig.sourceCrop(
                dimensions[0],
                dimensions[1],
                outputWidth,
                outputHeight,
                transform);
        float left = crop.left / dimensions[0] * 2f - 1f;
        float right = crop.right / dimensions[0] * 2f - 1f;
        float top = 1f - crop.top / dimensions[1] * 2f;
        float bottom = 1f - crop.bottom / dimensions[1] * 2f;
        return new Crop(
                clamp(left, -1f, 1f),
                clamp(right, -1f, 1f),
                clamp(bottom, -1f, 1f),
                clamp(top, -1f, 1f));
    }

    @NonNull
    private int[] readDisplayDimensions(@NonNull Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            int width = parsePositive(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int height = parsePositive(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rotation = parseInt(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (rotation == 90 || rotation == 270) {
                int swap = width;
                width = height;
                height = swap;
            }
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException(
                        "视频尺寸元数据无效，拼接已停止");
            }
            return new int[]{width, height};
        } catch (RuntimeException error) {
            Log.e(TAG, "无法读取视频尺寸，停止拼接以避免丢失视窗参数", error);
            throw new IllegalArgumentException(
                    "无法读取视频尺寸，未应用视窗参数，拼接已停止",
                    error);
        } finally {
            try {
                retriever.release();
            } catch (java.io.IOException | RuntimeException ignored) {
                // 读取器清理失败不影响后续 Transformer 尝试解码。
            }
        }
    }

    private void publishTemporary() {
        mainHandler.removeCallbacks(progressPoll);
        callback.onProgress(100);
        publishExecutor.execute(() -> {
            try {
                Uri output = VideoExportRepository.publishMp4(
                        context, temporaryFile, "TY_CONCAT.mp4");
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
        publishExecutor.shutdown();
        callback.onCompleted(output);
    }

    private void finishError(Throwable error) {
        if (finished) {
            return;
        }
        Log.e(TAG, "视频拼接失败", error);
        finished = true;
        mainHandler.removeCallbacks(progressPoll);
        deleteTemporary();
        publishExecutor.shutdownNow();
        callback.onError(error);
    }

    private void deleteTemporary() {
        if (temporaryFile != null && temporaryFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            temporaryFile.delete();
        }
    }

    private static int parsePositive(@Nullable String value) {
        int parsed = parseInt(value);
        return Math.max(0, parsed);
    }

    private static int parseInt(@Nullable String value) {
        if (value == null) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
