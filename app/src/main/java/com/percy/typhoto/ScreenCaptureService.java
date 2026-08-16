package com.percy.typhoto;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.util.UnstableApi;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** MediaProjection 前台服务，同时维护底部悬浮控制栏。 */
public final class ScreenCaptureService extends Service {
    private static final String TAG = "TyScreenCapture";
    public static final String ACTION_START_SESSION =
            "com.percy.typhoto.action.START_SCREEN_CAPTURE_SESSION";
    public static final String ACTION_CAPTURE_SCREENSHOT =
            "com.percy.typhoto.action.CAPTURE_SCREENSHOT";
    public static final String ACTION_TOGGLE_RECORDING =
            "com.percy.typhoto.action.TOGGLE_SCREEN_RECORDING";
    public static final String ACTION_SHOW_OVERLAY =
            "com.percy.typhoto.action.SHOW_SCREEN_CAPTURE_OVERLAY";
    public static final String ACTION_HIDE_OVERLAY =
            "com.percy.typhoto.action.HIDE_SCREEN_CAPTURE_OVERLAY";
    public static final String ACTION_SHOW_PAGE =
            "com.percy.typhoto.action.SHOW_SCREEN_CAPTURE_PAGE";
    public static final String ACTION_SHARE_LATEST =
            "com.percy.typhoto.action.SHARE_LATEST_SCREEN_CAPTURE";
    public static final String ACTION_STOP_SESSION =
            "com.percy.typhoto.action.STOP_SCREEN_CAPTURE_SESSION";
    public static final String ACTION_STATE_CHANGED =
            "com.percy.typhoto.action.SCREEN_CAPTURE_STATE_CHANGED";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String EXTRA_INITIAL_ACTION = "initial_action";
    public static final String EXTRA_MESSAGE = "message";
    public static final String EXTRA_SUCCESS = "success";
    public static final String EXTRA_CAPTURE_INTERNAL_AUDIO = "capture_internal_audio";
    public static final String EXTRA_CAPTURE_MICROPHONE_AUDIO = "capture_microphone_audio";

    private static final String CHANNEL_ID = "ty_screen_capture";
    private static final int NOTIFICATION_ID = 4068;
    private static final int MAX_RECORDING_LONG_EDGE = 1920;

    private static volatile boolean sessionActive;
    private static volatile boolean recording;
    private static volatile boolean processing;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService fileExecutor = Executors.newSingleThreadExecutor();

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private MediaRecorder mediaRecorder;
    private File recordingFile;
    private File rawRecordingFile;
    private ScreenRecordingAudioCapture audioCapture;
    private ScreenRecordingPostProcessor recordingPostProcessor;
    private WindowManager windowManager;
    private View overlayView;
    private Button overlayRecordButton;
    private int captureWidth;
    private int captureHeight;
    private int densityDpi;
    private boolean screenshotInProgress;
    private boolean screenshotArmed;
    private boolean recordingStarting;
    private boolean cleaningUp;
    private boolean processingRecording;
    private boolean stopAfterProcessing;

    public static boolean isSessionActive() {
        return sessionActive;
    }

    public static boolean isRecording() {
        return recording;
    }

    public static boolean isProcessing() {
        return processing;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent == null ? "" : intent.getAction();
        Log.i(TAG, "service action=" + action + ", active=" + sessionActive
                + ", recording=" + recording);
        if (ACTION_START_SESSION.equals(action)) {
            startSession(intent);
        } else if (ACTION_CAPTURE_SCREENSHOT.equals(action)) {
            captureScreenshot();
        } else if (ACTION_TOGGLE_RECORDING.equals(action)) {
            toggleRecording(intent);
        } else if (ACTION_SHOW_OVERLAY.equals(action)) {
            showOverlay();
        } else if (ACTION_HIDE_OVERLAY.equals(action)) {
            hideOverlay();
        } else if (ACTION_SHOW_PAGE.equals(action)) {
            openPage(false, false);
        } else if (ACTION_SHARE_LATEST.equals(action)) {
            openPage(true, false);
        } else if (ACTION_STOP_SESSION.equals(action)) {
            stopSession();
        }
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        cleanupProjection(true);
        // 停止服务时仍允许已入队的截图/录屏登记完成，避免刚停止录屏就丢文件。
        fileExecutor.shutdown();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void startSession(@NonNull Intent source) {
        if (sessionActive) {
            showOverlay();
            performInitialAction(source);
            return;
        }
        int resultCode = source.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        Intent resultData;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            resultData = source.getParcelableExtra(EXTRA_RESULT_DATA, Intent.class);
        } else {
            resultData = source.getParcelableExtra(EXTRA_RESULT_DATA);
        }
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            broadcast(false, getString(R.string.screen_capture_projection_denied));
            stopSelf();
            return;
        }
            startProjectionForeground(false);
        try {
            updateCaptureMetrics();
            MediaProjectionManager manager = (MediaProjectionManager)
                    getSystemService(MEDIA_PROJECTION_SERVICE);
            mediaProjection = manager.getMediaProjection(resultCode, resultData);
            if (mediaProjection == null) {
                throw new IllegalStateException("系统未返回有效的录屏会话");
            }
            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    mainHandler.post(() -> {
                        if (!cleaningUp) {
                            broadcast(false,
                                    getString(R.string.screen_capture_session_stopped));
                        }
                         cleanupProjection(false);
                         if (processingRecording) {
                             stopAfterProcessing = true;
                         } else {
                             stopSelf();
                         }
                    });
                }
            }, mainHandler);
            imageReader = ImageReader.newInstance(
                    captureWidth,
                    captureHeight,
                    PixelFormat.RGBA_8888,
                    2);
            imageReader.setOnImageAvailableListener(
                    this::handleScreenFrame,
                    mainHandler);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "TyScreenCapture",
                    captureWidth,
                    captureHeight,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    mainHandler);
            sessionActive = true;
            showOverlay();
            updateNotification();
            broadcast(true, getString(R.string.screen_capture_active));
            performInitialAction(source);
        } catch (RuntimeException error) {
            broadcast(false, getString(
                    R.string.screen_capture_record_failed,
                    readableMessage(error)));
            cleanupProjection(true);
            stopSelf();
        }
    }

    private void performInitialAction(@NonNull Intent source) {
        String action = source.getStringExtra(EXTRA_INITIAL_ACTION);
        if (ACTION_CAPTURE_SCREENSHOT.equals(action)) {
            mainHandler.postDelayed(this::captureScreenshot, 450L);
        } else if (ACTION_TOGGLE_RECORDING.equals(action)) {
            Intent recordingRequest = new Intent(source);
            mainHandler.postDelayed(() -> toggleRecording(recordingRequest), 450L);
        }
    }

    private void updateCaptureMetrics() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        Rect bounds;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            bounds = windowManager.getMaximumWindowMetrics().getBounds();
        } else {
            bounds = new Rect(
                    0,
                    0,
                    getResources().getDisplayMetrics().widthPixels,
                    getResources().getDisplayMetrics().heightPixels);
        }
        captureWidth = Math.max(2, bounds.width());
        captureHeight = Math.max(2, bounds.height());
        densityDpi = Math.max(1, getResources().getDisplayMetrics().densityDpi);
        // 录屏与截图始终使用 MediaProjection 的完整显示尺寸，不再保存裁剪区域。
    }

    private void captureScreenshot() {
        Log.i(TAG, "capture request active=" + sessionActive
                + ", reader=" + (imageReader != null)
                + ", display=" + (virtualDisplay != null));
        if (!sessionActive || imageReader == null || virtualDisplay == null) {
            broadcast(false, getString(R.string.screen_capture_session_stopped));
            return;
        }
        if (recording || recordingStarting) {
            broadcast(false, "录屏期间不能同时截屏，请先停止录屏");
            return;
        }
        if (screenshotInProgress) {
            return;
        }
        screenshotInProgress = true;
        screenshotArmed = false;
        if (overlayView != null) {
            overlayView.setVisibility(View.INVISIBLE);
        }
        drainImages();
        mainHandler.postDelayed(() -> {
            if (imageReader == null || !sessionActive) {
                finishScreenshot(false);
                return;
            }
            screenshotArmed = true;
            mainHandler.postDelayed(() -> {
                if (screenshotInProgress && screenshotArmed) {
                    Log.w(TAG, "screenshot frame timeout");
                    broadcast(false, getString(
                            R.string.screen_capture_capture_failed,
                            "等待屏幕图像超时"));
                    finishScreenshot(true);
                }
            }, 2500L);
        }, 180L);
    }

    /** 持续释放 ImageReader 缓冲；只有截屏请求进入 armed 状态时才保留一帧。 */
    private void handleScreenFrame(@NonNull ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) {
                return;
            }
            if (!screenshotInProgress || !screenshotArmed) {
                return;
            }
            Log.i(TAG, "screenshot frame available");
            screenshotArmed = false;
            Image capturedImage = image;
            image = null;
            fileExecutor.execute(() -> saveScreenshot(capturedImage));
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    private void saveScreenshot(@NonNull Image image) {
        File target = null;
        Bitmap padded = null;
        Bitmap fullFrame = null;
        try {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * image.getWidth();
            int paddedWidth = image.getWidth() + Math.max(0, rowPadding / pixelStride);
            padded = Bitmap.createBitmap(
                    paddedWidth,
                    image.getHeight(),
                    Bitmap.Config.ARGB_8888);
            padded.copyPixelsFromBuffer(buffer);
            fullFrame = paddedWidth == image.getWidth()
                    ? padded
                    : Bitmap.createBitmap(
                            padded,
                            0,
                            0,
                            image.getWidth(),
                            image.getHeight());
            target = ScreenCaptureStorage.createPendingScreenshot(this);
            try (FileOutputStream output = new FileOutputStream(target)) {
                if (!fullFrame.compress(Bitmap.CompressFormat.JPEG, 95, output)) {
                    throw new IOException("JPEG 编码失败");
                }
                output.flush();
            }
            ScreenCaptureStorage.commitScreenshot(this, target);
            Log.i(TAG, "screenshot saved=" + target.getAbsolutePath());
            broadcast(true, getString(R.string.screen_capture_saved_screenshot));
        } catch (Exception error) {
            Log.e(TAG, "screenshot save failed", error);
            ScreenCaptureStorage.discard(target);
            broadcast(false, getString(
                    R.string.screen_capture_capture_failed,
                    readableMessage(error)));
        } finally {
            image.close();
            if (fullFrame != null && fullFrame != padded) {
                fullFrame.recycle();
            }
            if (padded != null) {
                padded.recycle();
            }
            mainHandler.post(() -> finishScreenshot(true));
        }
    }

    private void finishScreenshot(boolean restoreOverlay) {
        screenshotInProgress = false;
        screenshotArmed = false;
        if (restoreOverlay && overlayView != null) {
            overlayView.setVisibility(View.VISIBLE);
        }
    }

    private void drainImages() {
        if (imageReader == null) {
            return;
        }
        Image image;
        while ((image = imageReader.acquireLatestImage()) != null) {
            image.close();
        }
    }

    private void toggleRecording(@Nullable Intent request) {
        if (!sessionActive || virtualDisplay == null) {
            broadcast(false, getString(R.string.screen_capture_session_stopped));
            return;
        }
        if (recording) {
            stopRecording(true);
        } else if (recordingStarting) {
            // 编码器正在初始化，忽略重复点击，悬浮栏继续显示启动状态。
            return;
        } else {
            boolean internalAudio = request != null
                    && request.getBooleanExtra(EXTRA_CAPTURE_INTERNAL_AUDIO, false);
            boolean microphoneAudio = request != null
                    && request.getBooleanExtra(EXTRA_CAPTURE_MICROPHONE_AUDIO, false);
            startRecording(internalAudio, microphoneAudio);
        }
    }

    private void startRecording(boolean internalAudio, boolean microphoneAudio) {
        if (recording || recordingStarting || screenshotInProgress || processingRecording) {
            return;
        }
        recordingStarting = true;
        // 用户需要录制启动和录制过程中始终保留悬浮控制栏。
        // 先刷新为“停止录屏”，再在下一次主线程消息中启动编码器，避免重复启动。
        showOverlay();
        mainHandler.post(() -> beginRecording(internalAudio, microphoneAudio));
    }

    private void beginRecording(boolean internalAudio, boolean microphoneAudio) {
        if (!recordingStarting || !sessionActive || virtualDisplay == null) {
            recordingStarting = false;
            updateOverlayState();
            return;
        }
        try {
            int[] size = scaledRecordingSize(captureWidth, captureHeight);
            recordingFile = ScreenCaptureStorage.createPendingRecording(this);
            rawRecordingFile = new File(
                    getCacheDir(),
                    "ty_screen_video_" + UUID.randomUUID() + ".mp4");
            mediaRecorder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? new MediaRecorder(this)
                    : new MediaRecorder();
            mediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mediaRecorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            mediaRecorder.setVideoEncodingBitRate(Math.max(
                    4_000_000,
                    Math.min(12_000_000, size[0] * size[1] * 4)));
            mediaRecorder.setVideoFrameRate(30);
            mediaRecorder.setVideoSize(size[0], size[1]);
            mediaRecorder.setOutputFile(rawRecordingFile.getAbsolutePath());
            mediaRecorder.prepare();
            virtualDisplay.resize(size[0], size[1], densityDpi);
            virtualDisplay.setSurface(mediaRecorder.getSurface());
            mediaRecorder.start();
            if (internalAudio || microphoneAudio) {
                if (microphoneAudio) {
                    startProjectionForeground(true);
                }
                audioCapture = ScreenRecordingAudioCapture.start(
                        this,
                        mediaProjection,
                        internalAudio,
                        microphoneAudio);
            }
            recordingStarting = false;
            recording = true;
            showOverlay();
            updateNotification();
            String audioMode;
            if (internalAudio && microphoneAudio) {
                audioMode = getString(R.string.screen_capture_audio_both_label);
            } else if (internalAudio) {
                audioMode = getString(R.string.screen_capture_audio_internal_label);
            } else if (microphoneAudio) {
                audioMode = getString(R.string.screen_capture_audio_microphone_label);
            } else {
                audioMode = getString(R.string.screen_capture_audio_none_label);
            }
            List<String> failures = audioCapture == null
                    ? Collections.emptyList()
                    : audioCapture.getFailures();
            String message = getString(R.string.screen_capture_recording_status)
                    + "；音频：" + audioMode;
            if (!failures.isEmpty()) {
                message += "；部分音频不可用：" + TextUtils.join("；", failures);
            }
            broadcast(true, message);
        } catch (Exception error) {
            stopAudioCapture();
            releaseRecorder();
            restoreImageSurface();
            ScreenCaptureStorage.discard(recordingFile);
            ScreenCaptureStorage.discard(rawRecordingFile);
            recordingFile = null;
            rawRecordingFile = null;
            recordingStarting = false;
            recording = false;
            if (overlayView != null) {
                overlayView.setVisibility(View.VISIBLE);
            }
            updateOverlayState();
            broadcast(false, getString(
                    R.string.screen_capture_record_failed,
                    readableMessage(error)));
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private void stopRecording(boolean commit) {
        MediaRecorder recorder = mediaRecorder;
        File target = recordingFile;
        File rawTarget = rawRecordingFile;
        mediaRecorder = null;
        recordingFile = null;
        rawRecordingFile = null;
        boolean stopped = false;
        if (recorder != null) {
            try {
                recorder.stop();
                stopped = true;
            } catch (RuntimeException ignored) {
                // 录制时间过短或编码器异常时删除不完整文件。
            }
            try {
                recorder.reset();
            } catch (RuntimeException ignored) {
                // 继续释放。
            }
            recorder.release();
        }
        List<File> audioFiles = stopAudioCapture();
        recording = false;
        restoreImageSurface();
        if (overlayView != null) {
            overlayView.setVisibility(View.VISIBLE);
        }
        startProjectionForeground(false);
        updateOverlayState();
        updateNotification();
        if (!commit || !stopped || target == null || rawTarget == null) {
            ScreenCaptureStorage.discard(target);
            ScreenCaptureStorage.discard(rawTarget);
            discardFiles(audioFiles);
            if (commit) {
                broadcast(false, getString(
                        R.string.screen_capture_record_failed,
                        "录制时间过短或编码器停止失败"));
            }
            return;
        }
        processingRecording = true;
        processing = true;
        broadcast(true, getString(R.string.screen_capture_processing_status));
        recordingPostProcessor = new ScreenRecordingPostProcessor(
                this,
                rawTarget,
                audioFiles,
                target,
                new ScreenRecordingPostProcessor.Callback() {
                    @Override
                    public void onSuccess(@NonNull File output) {
                        recordingPostProcessor = null;
                        processingRecording = false;
                        processing = false;
                        scheduleRecordingCommit(output);
                    }

                    @Override
                    public void onError(@NonNull Throwable error) {
                        recordingPostProcessor = null;
                        processingRecording = false;
                        processing = false;
                        ScreenCaptureStorage.discard(target);
                        broadcast(false, getString(
                                R.string.screen_capture_record_failed,
                                readableMessage(error)));
                        finishDeferredStopIfNeeded();
                    }
                });
        recordingPostProcessor.start();
    }

    @NonNull
    private List<File> stopAudioCapture() {
        ScreenRecordingAudioCapture capture = audioCapture;
        audioCapture = null;
        return capture == null ? Collections.emptyList() : capture.stopAndGetFiles();
    }

    private void commitProcessedRecording(@NonNull File output) {
        try {
            ScreenCaptureStorage.commitRecording(this, output);
            logRecordingTracks(output);
            broadcast(true, getString(R.string.screen_capture_saved_recording));
        } catch (Exception error) {
            ScreenCaptureStorage.discard(output);
            broadcast(false, getString(
                    R.string.screen_capture_record_failed,
                    readableMessage(error)));
        } finally {
            mainHandler.post(this::finishDeferredStopIfNeeded);
        }
    }

    private static void logRecordingTracks(@NonNull File output) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(output.getAbsolutePath());
            for (int index = 0; index < extractor.getTrackCount(); index++) {
                MediaFormat format = extractor.getTrackFormat(index);
                String mime = format.getString(MediaFormat.KEY_MIME);
                StringBuilder details = new StringBuilder("track=")
                        .append(index)
                        .append(" mime=")
                        .append(mime);
                if (format.containsKey(MediaFormat.KEY_WIDTH)) {
                    details.append(" size=")
                            .append(format.getInteger(MediaFormat.KEY_WIDTH))
                            .append('x')
                            .append(format.getInteger(MediaFormat.KEY_HEIGHT));
                }
                if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    details.append(" channels=")
                            .append(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                }
                if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    details.append(" sampleRate=")
                            .append(format.getInteger(MediaFormat.KEY_SAMPLE_RATE));
                }
                Log.i(TAG, details.toString());
            }
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "无法读取录屏轨道信息", error);
        } finally {
            extractor.release();
        }
    }

    private void scheduleRecordingCommit(@NonNull File output) {
        if (!fileExecutor.isShutdown()) {
            fileExecutor.execute(() -> commitProcessedRecording(output));
        } else {
            Thread worker = new Thread(
                    () -> commitProcessedRecording(output),
                    "TyScreenCommit");
            worker.start();
        }
    }

    private void finishDeferredStopIfNeeded() {
        if (stopAfterProcessing && !processingRecording) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    private static void discardFiles(@NonNull List<File> files) {
        for (File file : files) {
            ScreenCaptureStorage.discard(file);
        }
    }

    private void restoreImageSurface() {
        if (virtualDisplay == null || imageReader == null) {
            return;
        }
        try {
            virtualDisplay.resize(captureWidth, captureHeight, densityDpi);
            virtualDisplay.setSurface(imageReader.getSurface());
        } catch (RuntimeException ignored) {
            // 投屏已由系统终止，onStop 会清理资源。
        }
    }

    private void releaseRecorder() {
        if (mediaRecorder == null) {
            return;
        }
        try {
            mediaRecorder.reset();
        } catch (RuntimeException ignored) {
            // 继续释放。
        }
        mediaRecorder.release();
        mediaRecorder = null;
    }

    @NonNull
    private static int[] scaledRecordingSize(int width, int height) {
        int longEdge = Math.max(width, height);
        float scale = longEdge > MAX_RECORDING_LONG_EDGE
                ? MAX_RECORDING_LONG_EDGE / (float) longEdge
                : 1f;
        int outputWidth = Math.max(2, Math.round(width * scale));
        int outputHeight = Math.max(2, Math.round(height * scale));
        outputWidth -= outputWidth % 2;
        outputHeight -= outputHeight % 2;
        return new int[]{Math.max(2, outputWidth), Math.max(2, outputHeight)};
    }

    private void showOverlay() {
        if (!sessionActive || !Settings.canDrawOverlays(this)) {
            return;
        }
        if (overlayView == null) {
            if (windowManager == null) {
                windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            }
            overlayView = LayoutInflater.from(this).inflate(
                    R.layout.overlay_screen_capture_controls,
                    null,
                    false);
            overlayRecordButton = overlayView.findViewById(R.id.button_overlay_record);
            overlayView.findViewById(R.id.button_overlay_return)
                    .setOnClickListener(view -> openPage(false, false));
            overlayView.findViewById(R.id.button_overlay_screenshot)
                    .setOnClickListener(view -> captureScreenshot());
            overlayRecordButton.setOnClickListener(view -> {
                if (recording || recordingStarting) {
                    toggleRecording(null);
                } else {
                    openPage(false, true);
                }
            });
            overlayView.findViewById(R.id.button_overlay_share)
                    .setOnClickListener(view -> openPage(true, false));
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.BOTTOM;
            params.y = Math.round(12f * getResources().getDisplayMetrics().density);
            try {
                windowManager.addView(overlayView, params);
            } catch (RuntimeException error) {
                overlayView = null;
                overlayRecordButton = null;
                broadcast(false, getString(
                        R.string.screen_capture_record_failed,
                        readableMessage(error)));
                return;
            }
        }
        overlayView.setVisibility(View.VISIBLE);
        updateOverlayState();
    }

    private void hideOverlay() {
        // 录屏启动及录制期间悬浮控制栏必须常驻；仅待机页面允许隐藏。
        if (overlayView != null && !recording && !recordingStarting) {
            overlayView.setVisibility(View.GONE);
        }
    }

    private void removeOverlay() {
        if (windowManager == null) {
            return;
        }
        if (overlayView != null) {
            try {
                windowManager.removeView(overlayView);
            } catch (RuntimeException ignored) {
                // Window 已由系统移除。
            }
        }
        overlayView = null;
        overlayRecordButton = null;
    }

    private void updateOverlayState() {
        if (overlayRecordButton != null) {
            overlayRecordButton.setText(recording || recordingStarting
                    ? R.string.screen_capture_stop_record
                    : R.string.screen_capture_record);
        }
    }

    private void openPage(boolean shareLatest, boolean requestRecording) {
        hideOverlay();
        Intent intent = new Intent(this, ScreenCaptureActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra(ScreenCaptureActivity.EXTRA_FROM_OVERLAY, true);
        intent.putExtra(ScreenCaptureActivity.EXTRA_SHARE_LATEST, shareLatest);
        intent.putExtra(ScreenCaptureActivity.EXTRA_REQUEST_RECORDING, requestRecording);
        startActivity(intent);
    }

    private void stopSession() {
        stopAfterProcessing = true;
        if (recording || mediaRecorder != null) {
            stopRecording(true);
        }
        cleanupProjection(true);
        if (!processingRecording) {
            stopSelf();
        }
    }

    private void cleanupProjection(boolean stopProjection) {
        if (cleaningUp) {
            return;
        }
        cleaningUp = true;
        if (recording || mediaRecorder != null) {
            stopRecording(true);
        }
        screenshotInProgress = false;
        recordingStarting = false;
        removeOverlay();
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.setOnImageAvailableListener(null, null);
            imageReader.close();
            imageReader = null;
        }
        MediaProjection projection = mediaProjection;
        mediaProjection = null;
        sessionActive = false;
        recording = false;
        if (projection != null && stopProjection) {
            try {
                projection.stop();
            } catch (RuntimeException ignored) {
                // 系统可能已先停止投屏。
            }
        }
        if (!processingRecording) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            broadcast(true, getString(R.string.screen_capture_ready));
        } else {
            broadcast(true, getString(R.string.screen_capture_processing_status));
        }
        cleaningUp = false;
    }

    private void startProjectionForeground(boolean includeMicrophone) {
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int serviceTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if (includeMicrophone) {
                serviceTypes |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    serviceTypes);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification() {
        NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        manager.notify(NOTIFICATION_ID, buildNotification());
    }

    @NonNull
    private Notification buildNotification() {
        PendingIntent pageIntent = PendingIntent.getService(
                this,
                1,
                new Intent(this, ScreenCaptureService.class).setAction(ACTION_SHOW_PAGE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent screenshotIntent = PendingIntent.getService(
                this,
                2,
                new Intent(this, ScreenCaptureService.class)
                        .setAction(ACTION_CAPTURE_SCREENSHOT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent recordIntent;
        if (recording) {
            recordIntent = PendingIntent.getService(
                    this,
                    3,
                    new Intent(this, ScreenCaptureService.class)
                            .setAction(ACTION_TOGGLE_RECORDING),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        } else {
            Intent requestRecording = new Intent(this, ScreenCaptureActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(ScreenCaptureActivity.EXTRA_FROM_OVERLAY, true)
                    .putExtra(ScreenCaptureActivity.EXTRA_REQUEST_RECORDING, true);
            recordIntent = PendingIntent.getActivity(
                    this,
                    3,
                    requestRecording,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        }
        PendingIntent stopIntent = PendingIntent.getService(
                this,
                4,
                new Intent(this, ScreenCaptureService.class).setAction(ACTION_STOP_SESSION),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_home_screen_capture)
                .setContentTitle(getString(R.string.screen_capture_notification_title))
                .setContentText(getString(processing
                        ? R.string.screen_capture_processing_status
                        : recording
                        ? R.string.screen_capture_notification_recording
                        : R.string.screen_capture_notification_ready))
                .setContentIntent(pageIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(0, getString(R.string.screen_capture_screenshot), screenshotIntent)
                .addAction(0, getString(recording
                        ? R.string.screen_capture_stop_record
                        : R.string.screen_capture_record), recordIntent)
                .addAction(0, getString(R.string.screen_capture_notification_stop), stopIntent)
                .build();
    }

    private void createNotificationChannel() {
        NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.screen_capture_title),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.screen_capture_notification_ready));
        manager.createNotificationChannel(channel);
    }

    private void broadcast(boolean success, @NonNull String message) {
        Intent intent = new Intent(ACTION_STATE_CHANGED);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_SUCCESS, success);
        intent.putExtra(EXTRA_MESSAGE, message);
        sendBroadcast(intent);
        if (!success && !TextUtils.isEmpty(message)) {
            mainHandler.post(() -> Toast.makeText(
                    getApplicationContext(),
                    message,
                    Toast.LENGTH_LONG).show());
        }
    }

    @NonNull
    private static String readableMessage(@NonNull Throwable error) {
        String message = error.getMessage();
        return TextUtils.isEmpty(message)
                ? error.getClass().getSimpleName()
                : message;
    }
}
