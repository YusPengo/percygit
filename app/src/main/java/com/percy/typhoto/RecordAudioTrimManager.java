package com.percy.typhoto;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.UUID;

/**
 * 将 content/FileProvider 音频裁剪并转码为 AAC/M4A。
 *
 * <p>Transformer 始终写入目标目录中的临时 MP4 容器文件，完整成功后才使用同文件系统
 * 原子移动替换目标文件。失败或取消不会改动已有目标文件。</p>
 */
@UnstableApi
public final class RecordAudioTrimManager {
    public interface Callback {
        void onProgress(int percent);

        void onCompleted(@NonNull File outputFile);

        void onCancelled();

        void onError(@NonNull Throwable error);
    }

    private static final long PROGRESS_INTERVAL_MS = 250L;

    private final Context context;
    private final Uri sourceUri;
    private final long trimStartMs;
    private final long trimEndMs;
    private final File targetFile;
    private final Callback callback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Transformer transformer;
    private File temporaryFile;
    private boolean finished;

    private final Runnable progressPoll = new Runnable() {
        @Override
        public void run() {
            if (finished || transformer == null) {
                return;
            }
            try {
                ProgressHolder progress = new ProgressHolder();
                int state = transformer.getProgress(progress);
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    callback.onProgress(clampProgress(progress.progress));
                }
                mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS);
            } catch (RuntimeException error) {
                finishError(error);
            }
        }
    };

    private RecordAudioTrimManager(
            @NonNull Context context,
            @NonNull Uri sourceUri,
            long trimStartMs,
            long trimEndMs,
            @NonNull File targetFile,
            @NonNull Callback callback) {
        this.context = context.getApplicationContext();
        this.sourceUri = sourceUri;
        this.trimStartMs = trimStartMs;
        this.trimEndMs = trimEndMs;
        this.targetFile = targetFile.getAbsoluteFile();
        this.callback = callback;
    }

    /**
     * 开始裁剪。所有回调均在主线程执行。
     */
    @NonNull
    public static RecordAudioTrimManager start(
            @NonNull Context context,
            @NonNull Uri sourceUri,
            long trimStartMs,
            long trimEndMs,
            @NonNull File targetFile,
            @NonNull Callback callback) {
        RecordAudioTrimManager manager = new RecordAudioTrimManager(
                context,
                sourceUri,
                trimStartMs,
                trimEndMs,
                targetFile,
                callback);
        manager.mainHandler.post(manager::startInternal);
        return manager;
    }

    /**
     * 取消尚未完成的转码。取消后会删除临时文件，但不会删除或覆盖原目标文件。
     */
    public void cancel() {
        if (Looper.myLooper() == mainHandler.getLooper()) {
            cancelInternal();
        } else {
            mainHandler.post(this::cancelInternal);
        }
    }

    private void cancelInternal() {
        if (finished) {
            return;
        }
        finished = true;
        mainHandler.removeCallbacks(progressPoll);
        cancelTransformerSafely();
        deleteTemporary();
        callback.onCancelled();
    }

    private void startInternal() {
        if (finished) {
            return;
        }
        try {
            validateRequest();
            prepareTemporaryFile();

            MediaItem clippedSource = new MediaItem.Builder()
                    .setUri(sourceUri)
                    .setClippingConfiguration(
                            new MediaItem.ClippingConfiguration.Builder()
                                    .setStartPositionMs(trimStartMs)
                                    .setEndPositionMs(trimEndMs)
                                    .build())
                    .build();
            EditedMediaItem audioItem = new EditedMediaItem.Builder(clippedSource).build();
            EditedMediaItemSequence audioSequence =
                    EditedMediaItemSequence.withAudioFrom(
                            Collections.singletonList(audioItem));
            Composition composition = new Composition.Builder(audioSequence).build();

            transformer = new Transformer.Builder(context)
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
            transformer.start(composition, temporaryFile.getAbsolutePath());
            callback.onProgress(0);
            mainHandler.post(progressPoll);
        } catch (Throwable error) {
            finishError(error);
        }
    }

    private void validateRequest() throws IOException {
        if (sourceUri.toString().trim().isEmpty()) {
            throw new IOException("音频来源地址为空");
        }
        if (trimStartMs < 0L || trimEndMs <= trimStartMs) {
            throw new IOException("音频裁剪起止时间无效");
        }
        File parent = targetFile.getParentFile();
        if (parent == null) {
            throw new IOException("目标文件没有有效目录");
        }
        if ((!parent.exists() && !parent.mkdirs()) || !parent.isDirectory()) {
            throw new IOException("无法创建音频目标目录");
        }
        if (targetFile.isDirectory()) {
            throw new IOException("音频目标地址是目录");
        }
    }

    private void prepareTemporaryFile() throws IOException {
        File parent = targetFile.getParentFile();
        if (parent == null) {
            throw new IOException("目标文件没有有效目录");
        }
        String safeBase = targetFile.getName().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (safeBase.isEmpty()) {
            safeBase = "audio";
        }
        temporaryFile = new File(
                parent,
                "." + safeBase + "." + UUID.randomUUID() + ".tmp.mp4");
        if (temporaryFile.exists()) {
            throw new IOException("无法准备唯一的音频临时文件");
        }
    }

    private void publishTemporary() {
        if (finished) {
            return;
        }
        mainHandler.removeCallbacks(progressPoll);
        if (temporaryFile == null || !temporaryFile.isFile() || temporaryFile.length() <= 0L) {
            finishError(new IOException("音频转码没有生成有效文件"));
            return;
        }
        try {
            Files.move(
                    temporaryFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            temporaryFile = null;
            finished = true;
            transformer = null;
            callback.onProgress(100);
            callback.onCompleted(targetFile);
        } catch (AtomicMoveNotSupportedException error) {
            finishError(new IOException("目标目录不支持音频文件原子替换", error));
        } catch (IOException | RuntimeException error) {
            finishError(error);
        }
    }

    private void finishError(@NonNull Throwable error) {
        if (finished) {
            return;
        }
        finished = true;
        mainHandler.removeCallbacks(progressPoll);
        cancelTransformerSafely();
        deleteTemporary();
        callback.onError(error);
    }

    private void cancelTransformerSafely() {
        Transformer activeTransformer = transformer;
        transformer = null;
        if (activeTransformer == null) {
            return;
        }
        try {
            activeTransformer.cancel();
        } catch (RuntimeException ignored) {
            // 仍继续清理临时文件，并交付原始取消或错误结果。
        }
    }

    private void deleteTemporary() {
        if (temporaryFile != null && temporaryFile.exists()) {
            // 临时转码文件不属于用户交付数据；失败或取消时直接清理。
            //noinspection ResultOfMethodCallIgnored
            temporaryFile.delete();
        }
        temporaryFile = null;
    }

    private static int clampProgress(int progress) {
        return Math.max(0, Math.min(99, progress));
    }
}
