package com.percy.typhoto;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Process;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 将应用内播放音频和麦克风语音分别保存为 PCM WAV，停止录屏后由 Media3 混合进 MP4。
 * 两路保持独立，避免设备仅支持其中一路时使整个录屏失败。
 */
final class ScreenRecordingAudioCapture {
    private static final int SAMPLE_RATE = 44_100;
    private final List<PcmSource> sources = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();

    private ScreenRecordingAudioCapture() {
    }

    @NonNull
    static ScreenRecordingAudioCapture start(
            @NonNull Context context,
            @NonNull MediaProjection projection,
            boolean captureInternal,
            boolean captureMicrophone) throws IOException {
        ScreenRecordingAudioCapture capture = new ScreenRecordingAudioCapture();
        if (captureInternal) {
            try {
                capture.sources.add(PcmSource.startPlayback(context, projection));
            } catch (Exception error) {
                capture.failures.add("内部音频：" + readable(error));
            }
        }
        if (captureMicrophone) {
            try {
                capture.sources.add(PcmSource.startMicrophone(context));
            } catch (Exception error) {
                capture.failures.add("外部语音：" + readable(error));
            }
        }
        if ((captureInternal || captureMicrophone) && capture.sources.isEmpty()) {
            throw new IOException("所选音频源均无法启动：" + String.join("；", capture.failures));
        }
        return capture;
    }

    @NonNull
    List<File> stopAndGetFiles() {
        List<File> results = new ArrayList<>();
        for (PcmSource source : sources) {
            File result = source.stopAndFinish();
            if (result != null && result.isFile() && result.length() > 44L) {
                results.add(result);
            }
        }
        sources.clear();
        return results;
    }

    @NonNull
    List<String> getFailures() {
        return Collections.unmodifiableList(failures);
    }

    private static final class PcmSource {
        private final AudioRecord recorder;
        private final File file;
        private final int channelCount;
        private final int bufferSize;
        private volatile boolean running = true;
        private Thread worker;

        private PcmSource(
                @NonNull AudioRecord recorder,
                @NonNull File file,
                int channelCount,
                int bufferSize) {
            this.recorder = recorder;
            this.file = file;
            this.channelCount = channelCount;
            this.bufferSize = bufferSize;
        }

        @NonNull
        static PcmSource startPlayback(
                @NonNull Context context,
                @NonNull MediaProjection projection) throws IOException {
            requireAudioPermission(context);
            int channels = 2;
            int channelMask = AudioFormat.CHANNEL_IN_STEREO;
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(channelMask)
                    .build();
            AudioPlaybackCaptureConfiguration configuration =
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build();
            int buffer = checkedBuffer(channelMask);
            AudioRecord recorder;
            try {
                recorder = new AudioRecord.Builder()
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(buffer)
                        .setAudioPlaybackCaptureConfig(configuration)
                        .build();
            } catch (SecurityException error) {
                throw new IOException("系统拒绝内部音频采集权限", error);
            }
            return startSource(context, recorder, channels, buffer, "internal");
        }

        @NonNull
        static PcmSource startMicrophone(@NonNull Context context) throws IOException {
            requireAudioPermission(context);
            int channels = 1;
            int channelMask = AudioFormat.CHANNEL_IN_MONO;
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(channelMask)
                    .build();
            int buffer = checkedBuffer(channelMask);
            AudioRecord recorder;
            try {
                recorder = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.MIC)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(buffer)
                        .build();
            } catch (SecurityException error) {
                throw new IOException("系统拒绝麦克风采集权限", error);
            }
            return startSource(context, recorder, channels, buffer, "microphone");
        }

        private static void requireAudioPermission(@NonNull Context context)
                throws IOException {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw new IOException("系统未授予录音权限");
            }
        }

        @NonNull
        private static PcmSource startSource(
                @NonNull Context context,
                @NonNull AudioRecord recorder,
                int channels,
                int buffer,
                @NonNull String label) throws IOException {
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                recorder.release();
                throw new IOException("音频采集器初始化失败");
            }
            File file = new File(
                    context.getCacheDir(),
                    "ty_screen_audio_" + label + "_" + UUID.randomUUID() + ".wav");
            PcmSource source = new PcmSource(recorder, file, channels, buffer);
            source.start();
            return source;
        }

        private static int checkedBuffer(int channelMask) throws IOException {
            int minimum = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (minimum <= 0) {
                throw new IOException("设备不支持 44.1 kHz PCM 录音");
            }
            return Math.max(16_384, minimum * 2);
        }

        private void start() throws IOException {
            try (FileOutputStream output = new FileOutputStream(file)) {
                output.write(new byte[44]);
            }
            try {
                recorder.startRecording();
            } catch (RuntimeException error) {
                recorder.release();
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                throw new IOException("无法开始音频采集", error);
            }
            if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                recorder.release();
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                throw new IOException("音频采集器未进入录音状态");
            }
            worker = new Thread(this::captureLoop, "TyScreenAudio");
            worker.start();
        }

        private void captureLoop() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            byte[] buffer = new byte[bufferSize];
            try (BufferedOutputStream output = new BufferedOutputStream(
                    new FileOutputStream(file, true),
                    bufferSize * 2)) {
                while (running) {
                    int read = recorder.read(buffer, 0, buffer.length, AudioRecord.READ_BLOCKING);
                    if (read > 0) {
                        output.write(buffer, 0, read);
                    } else if (read == AudioRecord.ERROR_DEAD_OBJECT
                            || read == AudioRecord.ERROR_INVALID_OPERATION) {
                        break;
                    }
                }
                output.flush();
            } catch (IOException ignored) {
                // stopAndFinish 会丢弃无法形成有效 WAV 的文件。
            }
        }

        File stopAndFinish() {
            running = false;
            try {
                recorder.stop();
            } catch (RuntimeException ignored) {
                // 采集器可能已由系统停止。
            }
            if (worker != null) {
                try {
                    worker.join(2_000L);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                }
                if (worker.isAlive()) {
                    worker.interrupt();
                }
            }
            recorder.release();
            try {
                writeWaveHeader(file, channelCount);
                return file;
            } catch (IOException error) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                return null;
            }
        }

        private static void writeWaveHeader(@NonNull File file, int channels)
                throws IOException {
            long dataSize = Math.max(0L, file.length() - 44L);
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.seek(0L);
                output.writeBytes("RIFF");
                writeLittleEndianInt(output, 36L + dataSize);
                output.writeBytes("WAVE");
                output.writeBytes("fmt ");
                writeLittleEndianInt(output, 16L);
                writeLittleEndianShort(output, 1);
                writeLittleEndianShort(output, channels);
                writeLittleEndianInt(output, SAMPLE_RATE);
                int byteRate = SAMPLE_RATE * channels * 2;
                writeLittleEndianInt(output, byteRate);
                writeLittleEndianShort(output, channels * 2);
                writeLittleEndianShort(output, 16);
                output.writeBytes("data");
                writeLittleEndianInt(output, dataSize);
            }
        }

        private static void writeLittleEndianShort(RandomAccessFile output, long value)
                throws IOException {
            output.write((int) value & 0xff);
            output.write((int) (value >> 8) & 0xff);
        }

        private static void writeLittleEndianInt(RandomAccessFile output, long value)
                throws IOException {
            output.write((int) value & 0xff);
            output.write((int) (value >> 8) & 0xff);
            output.write((int) (value >> 16) & 0xff);
            output.write((int) (value >> 24) & 0xff);
        }
    }

    @NonNull
    private static String readable(@NonNull Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName()
                : message;
    }
}
