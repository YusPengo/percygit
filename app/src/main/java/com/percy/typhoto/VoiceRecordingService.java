package com.percy.typhoto;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaMetadataRetriever;
import android.media.MediaRecorder;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArraySet;

/** Owns microphone recording so it can continue while the recording page is backgrounded. */
public final class VoiceRecordingService extends Service {
    public static final String ACTION_START =
            "com.percy.typhoto.action.START_VOICE_RECORDING";
    public static final String ACTION_STOP_AND_SAVE =
            "com.percy.typhoto.action.STOP_AND_SAVE_VOICE_RECORDING";
    public static final String ACTION_DISCARD =
            "com.percy.typhoto.action.DISCARD_VOICE_RECORDING";
    public static final String EXTRA_CATEGORY_ID = "voice_recording_category_id";

    private static final String AUDIO_DIRECTORY = "file_records/audio";
    private static final String AUDIO_MIME_TYPE = "audio/mp4";
    private static final String NOTIFICATION_CHANNEL = "ty_voice_recording";
    private static final int NOTIFICATION_ID = 2107;

    public enum State {
        IDLE,
        PREPARING,
        RECORDING,
        STOPPING,
        SAVED,
        ERROR
    }

    public interface Listener {
        void onStateChanged(@NonNull Snapshot snapshot);
    }

    public static final class Snapshot {
        public final State state;
        public final long startedElapsedMs;
        public final long categoryId;
        public final long savedRecordId;
        public final String errorMessage;
        public final long revision;

        private Snapshot(
                State state,
                long startedElapsedMs,
                long categoryId,
                long savedRecordId,
                String errorMessage,
                long revision) {
            this.state = state;
            this.startedElapsedMs = startedElapsedMs;
            this.categoryId = categoryId;
            this.savedRecordId = savedRecordId;
            this.errorMessage = errorMessage;
            this.revision = revision;
        }
    }

    public final class LocalBinder extends Binder {
        @NonNull
        VoiceRecordingService getService() {
            return VoiceRecordingService.this;
        }
    }

    private final LocalBinder binder = new LocalBinder();
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private State state = State.IDLE;
    private MediaRecorder recorder;
    private File outputFile;
    private PowerManager.WakeLock wakeLock;
    private long startedElapsedMs;
    private long categoryId;
    private long savedRecordId = -1L;
    private String errorMessage = "";
    private long revision;
    private boolean foreground;

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_START.equals(action)) {
            startRecording(Math.max(0L, intent.getLongExtra(EXTRA_CATEGORY_ID, 0L)));
        } else if (ACTION_STOP_AND_SAVE.equals(action)) {
            stopAndSave();
        } else if (ACTION_DISCARD.equals(action)) {
            discard();
        }
        return START_NOT_STICKY;
    }

    public void addListener(@NonNull Listener listener) {
        listeners.add(listener);
        listener.onStateChanged(snapshot());
    }

    public void removeListener(@NonNull Listener listener) {
        listeners.remove(listener);
    }

    @NonNull
    public Snapshot snapshot() {
        return new Snapshot(
                state,
                startedElapsedMs,
                categoryId,
                savedRecordId,
                errorMessage,
                revision);
    }

    @SuppressWarnings("deprecation")
    private void startRecording(long requestedCategoryId) {
        if (state == State.PREPARING
                || state == State.RECORDING
                || state == State.STOPPING) {
            return;
        }
        state = State.PREPARING;
        categoryId = requestedCategoryId;
        savedRecordId = -1L;
        errorMessage = "";
        publishState();
        startForegroundNotification();

        MediaRecorder candidate = null;
        File candidateFile = null;
        try {
            acquireWakeLock();
            candidateFile = createUniqueOutputFile();
            candidate = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? new MediaRecorder(this)
                    : new MediaRecorder();
            candidate.setAudioSource(MediaRecorder.AudioSource.MIC);
            candidate.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            candidate.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            candidate.setAudioSamplingRate(44_100);
            candidate.setAudioEncodingBitRate(128_000);
            candidate.setOutputFile(candidateFile.getAbsolutePath());
            candidate.setOnErrorListener((unused, what, extra) ->
                    failAndCleanup("录音运行错误：" + what + "/" + extra));
            candidate.prepare();
            candidate.start();
            recorder = candidate;
            outputFile = candidateFile;
            startedElapsedMs = SystemClock.elapsedRealtime();
            state = State.RECORDING;
            updateNotification();
            publishState();
        } catch (Exception | LinkageError error) {
            safeRelease(candidate);
            deleteFile(candidateFile);
            failAndCleanup(readableError(error));
        }
    }

    public void stopAndSave() {
        if (state != State.RECORDING || recorder == null || outputFile == null) {
            return;
        }
        state = State.STOPPING;
        publishState();
        MediaRecorder completedRecorder = recorder;
        File completedFile = outputFile;
        recorder = null;
        outputFile = null;
        long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - startedElapsedMs);
        try {
            completedRecorder.setOnErrorListener(null);
            completedRecorder.stop();
            safeRelease(completedRecorder);
            if (!completedFile.isFile() || completedFile.length() <= 0L) {
                throw new IllegalStateException("录音文件为空");
            }
            long durationMs = readDurationMs(completedFile, elapsed);
            long recordId = FileRecordDatabase.getInstance(this).insertRecord(
                    completedFile.getName(),
                    FileRecordEntry.KIND_AUDIO,
                    FileRecordEntry.FORMAT_AUDIO,
                    AUDIO_MIME_TYPE,
                    completedFile.getAbsolutePath(),
                    categoryId,
                    durationMs,
                    null);
            if (recordId <= 0L) {
                throw new IllegalStateException("数据库未返回有效记录编号");
            }
            savedRecordId = recordId;
            state = State.SAVED;
            errorMessage = "";
            releaseWakeLock();
            stopForegroundNotification();
            publishState();
            stopSelf();
        } catch (RuntimeException error) {
            safeRelease(completedRecorder);
            deleteFile(completedFile);
            failAndCleanup(readableError(error));
        }
    }

    public void discard() {
        if (state == State.IDLE || state == State.SAVED) {
            stopSelf();
            return;
        }
        MediaRecorder active = recorder;
        File activeFile = outputFile;
        recorder = null;
        outputFile = null;
        safeRelease(active);
        deleteFile(activeFile);
        releaseWakeLock();
        stopForegroundNotification();
        state = State.IDLE;
        startedElapsedMs = 0L;
        errorMessage = "";
        publishState();
        stopSelf();
    }

    private void failAndCleanup(String message) {
        MediaRecorder active = recorder;
        File activeFile = outputFile;
        recorder = null;
        outputFile = null;
        safeRelease(active);
        deleteFile(activeFile);
        releaseWakeLock();
        stopForegroundNotification();
        errorMessage = TextUtils.isEmpty(message) ? "未知错误" : message;
        state = State.ERROR;
        publishState();
        stopSelf();
    }

    private void publishState() {
        revision++;
        Snapshot snapshot = snapshot();
        for (Listener listener : listeners) {
            listener.onStateChanged(snapshot);
        }
    }

    private void startForegroundNotification() {
        createNotificationChannel();
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        foreground = true;
    }

    private void updateNotification() {
        if (foreground) {
            NotificationManager manager =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            manager.notify(NOTIFICATION_ID, buildNotification());
        }
    }

    private void stopForegroundNotification() {
        if (!foreground) {
            return;
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        foreground = false;
    }

    private void createNotificationChannel() {
        NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel channel = new NotificationChannel(
                NOTIFICATION_CHANNEL,
                getString(R.string.voice_record_notification_channel),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.voice_record_notification_channel_desc));
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, VoiceRecorderActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stopIntent = new Intent(this, VoiceRecordingService.class)
                .setAction(ACTION_STOP_AND_SAVE);
        PendingIntent stopPendingIntent = PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, NOTIFICATION_CHANNEL)
                .setSmallIcon(R.drawable.ic_home_records)
                .setContentTitle(getString(R.string.voice_record_notification_title))
                .setContentText(getString(
                        state == State.STOPPING
                                ? R.string.voice_record_notification_saving
                                : R.string.voice_record_notification_text))
                .setContentIntent(contentIntent)
                .setOngoing(state == State.PREPARING || state == State.RECORDING)
                .addAction(
                        R.drawable.ic_home_records,
                        getString(R.string.voice_record_notification_stop),
                        stopPendingIntent)
                .build();
    }

    private void acquireWakeLock() {
        PowerManager manager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = manager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                getPackageName() + ":voice-recording");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
    }

    @NonNull
    private File createUniqueOutputFile() {
        File directory = new File(getFilesDir(), AUDIO_DIRECTORY);
        if ((!directory.exists() && !directory.mkdirs()) || !directory.isDirectory()) {
            throw new IllegalStateException("无法创建语音记录目录");
        }
        String timestamp = new SimpleDateFormat(
                "yyyyMMdd_HHmmss_SSS", Locale.CHINA).format(new Date());
        for (int attempt = 0; attempt < 10; attempt++) {
            String suffix = UUID.randomUUID().toString()
                    .replace("-", "")
                    .substring(0, 8);
            File candidate = new File(
                    directory,
                    "TY_VOICE_" + timestamp + "_" + suffix + ".m4a");
            if (!candidate.exists()) {
                return candidate;
            }
        }
        throw new IllegalStateException("无法生成唯一语音文件名");
    }

    private static long readDurationMs(File file, long fallback) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String value = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (!TextUtils.isEmpty(value)) {
                return Math.max(0L, Long.parseLong(value));
            }
        } catch (RuntimeException ignored) {
            // Keep the monotonic-clock fallback.
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // The fallback remains valid.
            }
        }
        return Math.max(0L, fallback);
    }

    private static void safeRelease(@Nullable MediaRecorder value) {
        if (value == null) {
            return;
        }
        try {
            value.reset();
        } catch (RuntimeException ignored) {
        }
        try {
            value.release();
        } catch (RuntimeException ignored) {
        }
    }

    private static void deleteFile(@Nullable File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static String readableError(Throwable error) {
        return TextUtils.isEmpty(error.getMessage())
                ? error.getClass().getSimpleName()
                : error.getMessage();
    }

    @Override
    public void onDestroy() {
        if (recorder != null || outputFile != null) {
            discard();
        }
        releaseWakeLock();
        super.onDestroy();
    }
}
