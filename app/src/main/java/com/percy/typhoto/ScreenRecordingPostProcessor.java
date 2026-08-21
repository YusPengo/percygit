package com.percy.typhoto;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.Transformer;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 保留完整录屏画幅，并把内部音频/麦克风 WAV 混合到最终 H.264/AAC MP4。 */
@UnstableApi
final class ScreenRecordingPostProcessor {
    interface Callback {
        void onSuccess(@NonNull File output);

        void onError(@NonNull Throwable error);
    }

    private final Context context;
    private final File rawVideo;
    private final List<File> audioFiles;
    private final File output;
    private final Callback callback;
    private Transformer transformer;
    private boolean finished;

    ScreenRecordingPostProcessor(
            @NonNull Context context,
            @NonNull File rawVideo,
            @NonNull List<File> audioFiles,
            @NonNull File output,
            @NonNull Callback callback) {
        this.context = context.getApplicationContext();
        this.rawVideo = rawVideo;
        this.audioFiles = new ArrayList<>(audioFiles);
        this.output = output;
        this.callback = callback;
    }

    void start() {
        try {
            if (output.exists() && !output.delete()) {
                throw new IllegalStateException("无法准备最终录屏文件");
            }
            Composition composition = createComposition();
            transformer = new Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(new Transformer.Listener() {
                        @Override
                        public void onCompleted(
                                @NonNull Composition completedComposition,
                                @NonNull ExportResult exportResult) {
                            finishSuccess();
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
            transformer.start(composition, output.getAbsolutePath());
        } catch (Throwable error) {
            finishError(error);
        }
    }

    void cancel() {
        if (finished) {
            return;
        }
        if (transformer != null) {
            transformer.cancel();
        }
        finishError(new IllegalStateException("录屏处理已取消"));
    }

    @NonNull
    private Composition createComposition() {
        EditedMediaItem videoItem = new EditedMediaItem.Builder(
                MediaItem.fromUri(Uri.fromFile(rawVideo))).build();
        EditedMediaItemSequence videoSequence = EditedMediaItemSequence.withVideoFrom(
                Collections.singletonList(videoItem));

        long durationMs = readDurationMs(rawVideo);
        List<EditedMediaItemSequence> audioSequences = new ArrayList<>();
        for (File audioFile : audioFiles) {
            MediaItem.Builder audioBuilder = new MediaItem.Builder()
                    .setUri(Uri.fromFile(audioFile));
            if (durationMs > 0L) {
                audioBuilder.setClippingConfiguration(
                        new MediaItem.ClippingConfiguration.Builder()
                                .setEndPositionMs(durationMs)
                                .build());
            }
            EditedMediaItem audioItem = new EditedMediaItem.Builder(audioBuilder.build()).build();
            audioSequences.add(EditedMediaItemSequence.withAudioFrom(
                    Collections.singletonList(audioItem)));
        }
        if (audioSequences.isEmpty()) {
            return new Composition.Builder(videoSequence).build();
        }
        if (audioSequences.size() == 1) {
            return new Composition.Builder(videoSequence, audioSequences.get(0)).build();
        }
        return new Composition.Builder(
                videoSequence,
                audioSequences.get(0),
                audioSequences.get(1)).build();
    }

    private void finishSuccess() {
        if (finished) {
            return;
        }
        finished = true;
        deleteInputs();
        if (!output.isFile() || output.length() <= 0L) {
            callback.onError(new IllegalStateException("录屏合成后没有有效文件"));
            return;
        }
        callback.onSuccess(output);
    }

    private void finishError(@NonNull Throwable error) {
        if (finished) {
            return;
        }
        finished = true;
        deleteInputs();
        //noinspection ResultOfMethodCallIgnored
        output.delete();
        callback.onError(error);
    }

    private void deleteInputs() {
        //noinspection ResultOfMethodCallIgnored
        rawVideo.delete();
        for (File file : audioFiles) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static long readDurationMs(@NonNull File file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String raw = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            return raw == null ? 0L : Math.max(0L, Long.parseLong(raw));
        } catch (RuntimeException ignored) {
            return 0L;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // 继续清理临时文件。
            }
        }
    }

}
