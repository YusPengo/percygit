package com.percy.typhoto;

import android.Manifest;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Range;
import android.util.Size;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.PopupMenu;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.CameraInfoUnavailableException;
import androidx.camera.core.ExposureState;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ViewPort;
import androidx.camera.core.ZoomState;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FallbackStrategy;
import androidx.camera.video.MediaStoreOutputOptions;
import androidx.camera.video.PendingRecording;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.media3.common.util.UnstableApi;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CameraActivity extends AppCompatActivity {
    public static final String EXTRA_INITIAL_CAPTURE_MODE =
            "com.percy.typhoto.extra.INITIAL_CAPTURE_MODE";
    public static final String EXTRA_RETURN_CAPTURE_RESULT =
            "com.percy.typhoto.extra.RETURN_CAPTURE_RESULT";
    public static final String EXTRA_CAPTURED_URI =
            "com.percy.typhoto.extra.CAPTURED_URI";
    public static final String INITIAL_MODE_PHOTO = "photo";
    public static final String INITIAL_MODE_VIDEO = "video";

    private static final String VIDEO_PATH = "Movies/Ty/Original/";
    private static final long TIMER_REFRESH_MS = 250L;
    private static final String STATE_CAPTURE_MODE = "capture_mode";
    private static final String STATE_LENS_FACING = "lens_facing";
    private static final String STATE_PORTRAIT_FRAME = "portrait_frame";
    private static final String STATE_EXPOSURE_INDEX = "exposure_index";
    private static final String STATE_ZOOM_RATIO = "zoom_ratio";
    private static final String STATE_TORCH_ENABLED = "torch_enabled";

    private enum CaptureMode {
        PHOTO,
        VIDEO
    }

    private PreviewView previewView;
    private View cameraRoot;
    private View previewContainer;
    private CaptureViewfinderLayout viewfinderLayout;
    private TextView statusView;
    private TextView recordingTimerView;
    private TextView recentEmptyView;
    private VerticalScaleSliderView exposureSlider;
    private VerticalScaleSliderView zoomSlider;
    private AppCompatButton captureButton;
    private AppCompatButton recordButton;
    private AppCompatButton photoModeButton;
    private AppCompatButton videoModeButton;
    private AppCompatButton backButton;
    private AppCompatButton resultsButton;
    private AppCompatButton lensSwitchButton;
    private AppCompatButton orientationSwitchButton;
    private AppCompatButton flashButton;
    private TextView recentModeButton;
    private CameraRecentRecordAdapter recentRecordAdapter;
    private ExecutorService cameraExecutor;
    private ImageCapture imageCapture;
    private VideoCapture<Recorder> videoCapture;
    private ProcessCameraProvider cameraProvider;
    private Camera activeCamera;
    private Recording activeRecording;
    private ActivityResultLauncher<String> cameraPermissionLauncher;
    private ActivityResultLauncher<String> audioPermissionLauncher;
    private boolean requestedCameraPermission;
    private boolean stoppingRecording;
    private boolean recordingHasAudio;
    private long recordingStartElapsedMs;
    private CaptureMode captureMode = CaptureMode.PHOTO;
    private int lensFacing = CameraSelector.LENS_FACING_BACK;
    private boolean portraitFrame;
    private boolean torchEnabled;
    private boolean flashAvailable;
    private boolean exposureAvailable;
    private boolean zoomAvailable;
    private int requestedExposureIndex;
    private float requestedZoomRatio = 1f;
    private long pendingVideoEditId = -1L;
    private EditorDialog activeEditor;
    private final List<FileRecordEntry> pendingBatchSave = new ArrayList<>();
    private ActivityResultLauncher<Intent> videoEditorLauncher;
    private ActivityResultLauncher<Uri> batchDirectoryLauncher;
    private Runnable afterRecordingFinalized;
    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (activeRecording == null || stoppingRecording) {
                return;
            }
            updateRecordingTimer();
            timerHandler.postDelayed(this, TIMER_REFRESH_MS);
        }
    };

    @Override
    @UnstableApi
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        captureMode = resolveInitialCaptureMode(savedInstanceState);
        lensFacing = savedInstanceState == null
                ? CameraSelector.LENS_FACING_BACK
                : savedInstanceState.getInt(
                        STATE_LENS_FACING, CameraSelector.LENS_FACING_BACK);
        portraitFrame = savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_PORTRAIT_FRAME, false);
        requestedExposureIndex = savedInstanceState == null
                ? 0 : savedInstanceState.getInt(STATE_EXPOSURE_INDEX, 0);
        requestedZoomRatio = savedInstanceState == null
                ? 1f : savedInstanceState.getFloat(STATE_ZOOM_RATIO, 1f);
        torchEnabled = savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_TORCH_ENABLED, false);
        setContentView(R.layout.activity_camera);
        cameraRoot = findViewById(R.id.camera_root);
        UiInsets.applySafeDrawing(cameraRoot);

        previewView = findViewById(R.id.camera_preview);
        previewContainer = findViewById(R.id.preview_container);
        viewfinderLayout = findViewById(R.id.camera_viewfinder);
        statusView = findViewById(R.id.camera_status);
        recordingTimerView = findViewById(R.id.camera_recording_timer);
        recentEmptyView = findViewById(R.id.camera_recent_empty);
        exposureSlider = findViewById(R.id.camera_exposure_slider);
        zoomSlider = findViewById(R.id.camera_zoom_slider);
        captureButton = findViewById(R.id.button_camera_capture);
        recordButton = findViewById(R.id.button_camera_record);
        photoModeButton = findViewById(R.id.button_camera_photo_mode);
        videoModeButton = findViewById(R.id.button_camera_video_mode);
        backButton = findViewById(R.id.button_camera_back);
        resultsButton = findViewById(R.id.button_camera_results);
        lensSwitchButton = findViewById(R.id.button_camera_lens_switch);
        orientationSwitchButton = findViewById(R.id.button_camera_orientation_switch);
        flashButton = findViewById(R.id.button_camera_flash);
        recentModeButton = findViewById(R.id.button_camera_recent_mode);
        RecyclerView recentRecordsView = findViewById(R.id.camera_recent_records);
        cameraExecutor = Executors.newSingleThreadExecutor();
        viewfinderLayout.setPortraitMode(portraitFrame);
        recentRecordAdapter = new CameraRecentRecordAdapter(
                this,
                new CameraRecentRecordAdapter.Listener() {
                    @Override
                    public void onOpenRecord(@NonNull FileRecordEntry entry) {
                        openFileRecords();
                    }

                    @Override
                    public void onOpenEditor(@NonNull FileRecordEntry entry) {
                        runAfterRecordingStops(() -> openRecordEditor(entry));
                    }

                    @Override
                    public void onSelectionChanged(
                            boolean selectionMode,
                            int selectedCount) {
                        updateRecentModeButton(selectionMode, selectedCount);
                    }
                });
        recentRecordsView.setLayoutManager(new LinearLayoutManager(this));
        recentRecordsView.setAdapter(recentRecordAdapter);
        recentRecordsView.setHasFixedSize(true);
        cameraRoot.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft
                    || bottom - top != oldBottom - oldTop) {
                view.post(this::updatePreviewPanelHeight);
            }
        });
        cameraRoot.post(this::updatePreviewPanelHeight);

        cameraPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    requestedCameraPermission = true;
                    if (granted) {
                        hideStatus();
                        startCamera();
                    } else {
                        showPermissionBlocked();
                    }
                });
        videoEditorLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                this::handleVideoEditorResult);
        batchDirectoryLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocumentTree(),
                this::saveSelectedRecordsToDirectory);
        audioPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    if (!isFinishing()
                            && !isDestroyed()
                            && captureMode == CaptureMode.VIDEO
                            && activeRecording == null) {
                        startVideoRecording(granted);
                    }
                });

        backButton.setOnClickListener(view -> runAfterRecordingStops(this::returnToMainPage));
        resultsButton.setOnClickListener(view -> runAfterRecordingStops(() ->
                openFileRecords()));
        photoModeButton.setOnClickListener(view -> switchCaptureMode(CaptureMode.PHOTO));
        videoModeButton.setOnClickListener(view -> switchCaptureMode(CaptureMode.VIDEO));
        lensSwitchButton.setOnClickListener(view ->
                runAfterRecordingStops(this::toggleLensFacing));
        orientationSwitchButton.setOnClickListener(view ->
                runAfterRecordingStops(this::toggleFrameOrientation));
        flashButton.setOnClickListener(view -> toggleFlash());
        recentModeButton.setOnClickListener(view -> showRecentModeMenu());
        configureAdjustmentSliders();
        captureButton.setOnClickListener(view -> {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) {
                requestCameraPermission();
            } else {
                takePhoto();
            }
        });
        recordButton.setOnClickListener(view -> {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) {
                requestCameraPermission();
            } else if (activeRecording != null) {
                stopVideoRecording();
            } else {
                requestAudioPermissionAndRecord();
            }
        });

        LabelRenameHelper.attach(this, backButton, "camera_back", 12);
        LabelRenameHelper.attach(this, captureButton, "camera_capture", 8);
        LabelRenameHelper.attach(this, recordButton, "camera_record", 8);
        LabelRenameHelper.attach(this, photoModeButton, "camera_photo_mode", 8);
        LabelRenameHelper.attach(this, videoModeButton, "camera_video_mode", 8);
        LabelRenameHelper.attach(this, resultsButton, "camera_results", 12);
        updateModeUi();
        updatePreviewSwitchUi();
        updateFlashUi();
        refreshRecentRecords();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            requestCameraPermission();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(
                STATE_CAPTURE_MODE,
                captureMode == CaptureMode.VIDEO ? INITIAL_MODE_VIDEO : INITIAL_MODE_PHOTO);
        outState.putInt(STATE_LENS_FACING, lensFacing);
        outState.putBoolean(STATE_PORTRAIT_FRAME, portraitFrame);
        outState.putInt(STATE_EXPOSURE_INDEX, requestedExposureIndex);
        outState.putFloat(STATE_ZOOM_RATIO, requestedZoomRatio);
        outState.putBoolean(STATE_TORCH_ENABLED, torchEnabled);
    }

    private CaptureMode resolveInitialCaptureMode(Bundle savedInstanceState) {
        String mode = savedInstanceState == null
                ? getIntent().getStringExtra(EXTRA_INITIAL_CAPTURE_MODE)
                : savedInstanceState.getString(STATE_CAPTURE_MODE, INITIAL_MODE_PHOTO);
        return INITIAL_MODE_VIDEO.equals(mode) ? CaptureMode.VIDEO : CaptureMode.PHOTO;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshRecentRecords();
        if (requestedCameraPermission
                && !isCurrentUseCaseReady()
                && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            hideStatus();
            startCamera();
        }
    }

    private void requestCameraPermission() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.camera_permission_title)
                    .setMessage(R.string.camera_permission_message)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.grant_permission,
                            (dialog, which) ->
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA))
                    .show();
        } else if (requestedCameraPermission) {
            showPermissionSettingsDialog();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    private void showPermissionBlocked() {
        statusView.setText(R.string.permission_denied);
        statusView.setVisibility(View.VISIBLE);
        setCaptureActionEnabled(true);
    }

    private void showPermissionSettingsDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.camera_permission_title)
                .setMessage(R.string.permission_settings_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.open_settings, (dialog, which) -> {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    intent.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(intent);
                })
                .show();
    }

    private void startCamera() {
        if (previewView.getWidth() <= 0 || previewView.getHeight() <= 0) {
            previewView.post(this::startCamera);
            return;
        }
        setCaptureActionEnabled(false);
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                cameraProvider = future.get();
                bindCameraUseCases();
            } catch (Exception error) {
                statusView.setText(R.string.camera_unavailable);
                statusView.setVisibility(View.VISIBLE);
                setCaptureActionEnabled(false);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bindCameraUseCases() throws CameraInfoUnavailableException {
        if (cameraProvider == null) {
            return;
        }
        Preview preview = new Preview.Builder().build();
        preview.setSurfaceProvider(previewView.getSurfaceProvider());

        CameraSelector requestedSelector = selectorFor(lensFacing);
        CameraSelector fallbackSelector = selectorFor(oppositeLensFacing(lensFacing));
        CameraSelector cameraSelector;
        if (cameraProvider.hasCamera(requestedSelector)) {
            cameraSelector = requestedSelector;
        } else if (cameraProvider.hasCamera(fallbackSelector)) {
            lensFacing = oppositeLensFacing(lensFacing);
            cameraSelector = fallbackSelector;
        } else {
            throw new IllegalStateException("设备未提供可用相机");
        }
        updatePreviewSwitchUi();

        cameraProvider.unbindAll();
        activeCamera = null;
        imageCapture = null;
        videoCapture = null;
        ViewPort viewPort = previewView.getViewPort();
        UseCaseGroup.Builder useCaseGroup = new UseCaseGroup.Builder()
                .addUseCase(preview);

        if (captureMode == CaptureMode.PHOTO) {
            Size targetResolution = portraitFrame
                    ? new Size(1080, 1920)
                    : new Size(1920, 1080);
            ImageCapture.Builder captureBuilder = new ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setTargetResolution(targetResolution);
            if (previewView.getDisplay() != null) {
                captureBuilder.setTargetRotation(previewView.getDisplay().getRotation());
            }
            imageCapture = captureBuilder.build();
            useCaseGroup.addUseCase(imageCapture);
            if (viewPort != null) {
                useCaseGroup.setViewPort(viewPort);
            }
            activeCamera = cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    useCaseGroup.build());
        } else {
            Recorder recorder = new Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(
                            Quality.FHD,
                            FallbackStrategy.higherQualityOrLowerThan(Quality.FHD)))
                    .build();
            videoCapture = VideoCapture.withOutput(recorder);
            if (previewView.getDisplay() != null) {
                videoCapture.setTargetRotation(previewView.getDisplay().getRotation());
            }
            useCaseGroup.addUseCase(videoCapture);
            if (viewPort != null) {
                useCaseGroup.setViewPort(viewPort);
            }
            activeCamera = cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    useCaseGroup.build());
        }
        configureBoundCameraControls();
        setAllCameraControlsEnabled(true);
        hideStatus();
    }

    private void takePhoto() {
        ImageCapture activeCapture = imageCapture;
        if (activeCapture == null) {
            Toast.makeText(this, R.string.camera_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        setAllCameraControlsEnabled(false);
        statusView.setText(R.string.capturing);
        statusView.setVisibility(View.VISIBLE);

        activeCapture.takePicture(
                PhotoRepository.createCaptureOutputOptions(this),
                cameraExecutor,
                new ImageCapture.OnImageSavedCallback() {
                    @Override
                    public void onImageSaved(@NonNull ImageCapture.OutputFileResults output) {
                        Uri outputUri = output.getSavedUri();
                        runOnUiThread(() -> handleCapturedPhoto(outputUri));
                    }

                    @Override
                    public void onError(@NonNull ImageCaptureException error) {
                        runOnUiThread(() -> {
                            setAllCameraControlsEnabled(true);
                            hideStatus();
                            String detail = TextUtils.isEmpty(error.getMessage())
                                    ? error.getClass().getSimpleName() : error.getMessage();
                            Toast.makeText(
                                    CameraActivity.this,
                                    getString(R.string.capture_failed, detail),
                                    Toast.LENGTH_LONG).show();
                        });
                    }
                });
    }

    private void handleCapturedPhoto(Uri outputUri) {
        if (outputUri == null) {
            setAllCameraControlsEnabled(true);
            hideStatus();
            Toast.makeText(this, R.string.capture_record_missing_uri, Toast.LENGTH_LONG).show();
            return;
        }
        if (returnsCaptureResult()) {
            Intent result = new Intent();
            result.setData(outputUri);
            result.putExtra(EXTRA_CAPTURED_URI, outputUri.toString());
            result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            setResult(RESULT_OK, result);
            Toast.makeText(this, R.string.capture_success, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        registerCapturedMedia(outputUri, null);
    }

    private void requestAudioPermissionAndRecord() {
        if (videoCapture == null) {
            Toast.makeText(this, R.string.camera_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            startVideoRecording(true);
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
        }
    }

    private void startVideoRecording(boolean enableAudio) {
        VideoCapture<Recorder> activeVideoCapture = videoCapture;
        if (activeVideoCapture == null
                || activeRecording != null
                || captureMode != CaptureMode.VIDEO) {
            return;
        }

        ContentValues values = new ContentValues();
        long now = System.currentTimeMillis();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, createVideoName(now));
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.DATE_TAKEN, now);
        values.put(MediaStore.Video.Media.RELATIVE_PATH, VIDEO_PATH);
        MediaStoreOutputOptions outputOptions = new MediaStoreOutputOptions.Builder(
                getContentResolver(),
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                .setContentValues(values)
                .build();

        try {
            PendingRecording pendingRecording = activeVideoCapture.getOutput()
                    .prepareRecording(this, outputOptions);
            if (enableAudio) {
                pendingRecording = pendingRecording.withAudioEnabled();
            }
            recordingHasAudio = enableAudio;
            activeRecording = pendingRecording.start(
                    ContextCompat.getMainExecutor(this),
                    this::handleVideoRecordEvent);
            recordingStartElapsedMs = SystemClock.elapsedRealtime();
            stoppingRecording = false;
            setRecordingUi(true);
            startRecordingTimer();
        } catch (SecurityException error) {
            if (enableAudio) {
                Toast.makeText(
                        this,
                        R.string.audio_permission_denied_silent,
                        Toast.LENGTH_SHORT).show();
                startVideoRecording(false);
            } else {
                showVideoRecordFailure(error);
            }
        } catch (RuntimeException error) {
            showVideoRecordFailure(error);
        }
    }

    private void handleVideoRecordEvent(VideoRecordEvent event) {
        if (event instanceof VideoRecordEvent.Start) {
            Toast.makeText(
                    this,
                    recordingHasAudio
                            ? R.string.recording_started
                            : R.string.recording_started_silent,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (!(event instanceof VideoRecordEvent.Finalize)) {
            return;
        }

        VideoRecordEvent.Finalize finalEvent = (VideoRecordEvent.Finalize) event;
        activeRecording = null;
        stoppingRecording = false;
        stopRecordingTimer();
        setRecordingUi(false);
        hideStatus();

        Runnable next = afterRecordingFinalized;
        afterRecordingFinalized = null;
        if (finalEvent.hasError()) {
            Throwable cause = finalEvent.getCause();
            String detail = cause == null || TextUtils.isEmpty(cause.getMessage())
                    ? "CameraX 错误代码 " + finalEvent.getError()
                    : cause.getMessage();
            Toast.makeText(
                    this,
                    getString(R.string.video_record_failed, detail),
                    Toast.LENGTH_LONG).show();
            if (next != null && !isDestroyed()) {
                next.run();
            }
            return;
        }

        Uri outputUri = finalEvent.getOutputResults().getOutputUri();
        if (returnsCaptureResult()) {
            Toast.makeText(this, R.string.video_saved, Toast.LENGTH_SHORT).show();
            if (outputUri != null) {
                Intent result = new Intent();
                result.setData(outputUri);
                result.putExtra(EXTRA_CAPTURED_URI, outputUri.toString());
                result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                setResult(RESULT_OK, result);
            }
            if (next != null && !isDestroyed()) {
                next.run();
            } else if (!isDestroyed()) {
                finish();
            }
            return;
        }
        registerCapturedMedia(outputUri, next);
    }

    private void registerCapturedMedia(Uri outputUri, Runnable completion) {
        if (outputUri == null) {
            setAllCameraControlsEnabled(true);
            hideStatus();
            Toast.makeText(this, R.string.capture_record_missing_uri, Toast.LENGTH_LONG).show();
            if (completion != null && !isDestroyed()) {
                completion.run();
            }
            return;
        }
        setAllCameraControlsEnabled(false);
        statusView.setText(R.string.capture_record_saving);
        statusView.setVisibility(View.VISIBLE);
        cameraExecutor.execute(() -> {
            Throwable failure = null;
            try {
                RecordStorage.importRecord(CameraActivity.this, outputUri, 0L);
            } catch (Throwable error) {
                failure = error;
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                setAllCameraControlsEnabled(true);
                hideStatus();
                if (finalFailure == null) {
                    refreshRecentRecords();
                    Toast.makeText(
                            this,
                            R.string.capture_record_saved,
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.capture_record_save_failed,
                                    readableError(finalFailure)),
                            Toast.LENGTH_LONG).show();
                }
                if (completion != null) {
                    completion.run();
                }
            });
        });
    }

    private boolean returnsCaptureResult() {
        return getIntent().getBooleanExtra(EXTRA_RETURN_CAPTURE_RESULT, false);
    }

    private void openFileRecords() {
        if (returnsCaptureResult()) {
            finish();
            return;
        }
        startActivity(new Intent(this, FileRecordActivity.class));
    }

    private void showRecentModeMenu() {
        if (recentRecordAdapter == null) {
            return;
        }
        final int showAll = 1;
        final int showPhotos = 2;
        final int showVideos = 3;
        final int newestFirst = 4;
        final int enterSelection = 5;
        final int selectVisible = 6;
        final int batchShare = 7;
        final int clearSelection = 8;
        final int exitSelection = 9;

        PopupMenu popup = new PopupMenu(this, recentModeButton);
        popup.getMenu().add(1, showAll, 1, R.string.camera_recent_filter_all)
                .setCheckable(true)
                .setChecked(recentRecordAdapter.getFilter()
                        == CameraRecentRecordAdapter.RecordFilter.ALL);
        popup.getMenu().add(1, showPhotos, 2, R.string.camera_recent_filter_photo)
                .setCheckable(true)
                .setChecked(recentRecordAdapter.getFilter()
                        == CameraRecentRecordAdapter.RecordFilter.PHOTO);
        popup.getMenu().add(1, showVideos, 3, R.string.camera_recent_filter_video)
                .setCheckable(true)
                .setChecked(recentRecordAdapter.getFilter()
                        == CameraRecentRecordAdapter.RecordFilter.VIDEO);
        popup.getMenu().setGroupCheckable(1, true, true);
        popup.getMenu().add(2, newestFirst, 4, R.string.camera_recent_sort_newest);
        popup.getMenu().add(2, enterSelection, 5, R.string.camera_recent_enter_selection);
        popup.getMenu().add(2, selectVisible, 6, R.string.camera_recent_select_visible);
        popup.getMenu().add(
                2,
                batchShare,
                7,
                getString(
                        R.string.camera_recent_batch_share,
                        recentRecordAdapter.getSelectedCount()));
        popup.getMenu().add(2, clearSelection, 8, R.string.camera_recent_clear_selection);
        if (recentRecordAdapter.isSelectionMode()) {
            popup.getMenu().add(2, exitSelection, 9, R.string.camera_recent_exit_selection);
        }
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == showAll) {
                recentRecordAdapter.setFilter(CameraRecentRecordAdapter.RecordFilter.ALL);
            } else if (id == showPhotos) {
                recentRecordAdapter.setFilter(CameraRecentRecordAdapter.RecordFilter.PHOTO);
            } else if (id == showVideos) {
                recentRecordAdapter.setFilter(CameraRecentRecordAdapter.RecordFilter.VIDEO);
            } else if (id == newestFirst) {
                recentRecordAdapter.sortNewestFirst();
            } else if (id == enterSelection) {
                recentRecordAdapter.enterSelectionMode();
            } else if (id == selectVisible) {
                recentRecordAdapter.selectAllVisible();
            } else if (id == batchShare) {
                showBatchSharePanel();
            } else if (id == clearSelection) {
                recentRecordAdapter.clearSelection(false);
            } else if (id == exitSelection) {
                recentRecordAdapter.clearSelection(true);
            }
            updateRecentEmptyState();
            return true;
        });
        popup.show();
    }

    private void updateRecentModeButton(boolean selectionMode, int selectedCount) {
        if (recentModeButton == null) {
            return;
        }
        recentModeButton.setText(selectedCount > 0
                ? getString(R.string.camera_recent_mode_count, selectedCount)
                : getString(R.string.camera_recent_mode));
        recentModeButton.setContentDescription(selectionMode
                ? getString(R.string.camera_recent_selection_description, selectedCount)
                : getString(R.string.camera_recent_mode));
    }

    private void updateRecentEmptyState() {
        if (recentEmptyView == null || recentRecordAdapter == null) {
            return;
        }
        recentEmptyView.setVisibility(recentRecordAdapter.getItemCount() == 0
                ? View.VISIBLE : View.GONE);
    }

    private void showBatchSharePanel() {
        List<FileRecordEntry> selected = recentRecordAdapter == null
                ? Collections.emptyList()
                : recentRecordAdapter.getSelectedRecords();
        if (selected.isEmpty()) {
            Toast.makeText(
                    this,
                    R.string.camera_recent_select_before_share,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        RecordExportPanel.showBatch(this, selected, entries -> {
            pendingBatchSave.clear();
            pendingBatchSave.addAll(entries);
            batchDirectoryLauncher.launch(null);
        });
    }

    private void saveSelectedRecordsToDirectory(Uri treeUri) {
        if (treeUri == null) {
            pendingBatchSave.clear();
            return;
        }
        List<FileRecordEntry> records = new ArrayList<>(pendingBatchSave);
        pendingBatchSave.clear();
        if (records.isEmpty()) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // 某些文档提供方只授予当前会话写权限，仍可继续尝试复制。
        }
        statusView.setText(R.string.camera_batch_saving);
        statusView.setVisibility(View.VISIBLE);
        cameraExecutor.execute(() -> {
            int saved = 0;
            List<String> failures = new ArrayList<>();
            for (FileRecordEntry entry : records) {
                try {
                    copyRecordToDirectory(entry, treeUri);
                    saved++;
                } catch (Exception error) {
                    failures.add(entry.getName());
                }
            }
            int savedCount = saved;
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                hideStatus();
                if (savedCount > 0) {
                    Toast.makeText(
                            this,
                            getString(R.string.camera_batch_saved, savedCount),
                            Toast.LENGTH_SHORT).show();
                }
                if (!failures.isEmpty()) {
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.camera_batch_save_failed,
                                    TextUtils.join("、", failures)),
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void copyRecordToDirectory(
            FileRecordEntry entry,
            Uri treeUri) throws IOException {
        String treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri directory = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                treeDocumentId);
        String mimeType = entry.getMimeType();
        if (TextUtils.isEmpty(mimeType) || !mimeType.contains("/")) {
            mimeType = entry.isPhoto() ? "image/jpeg"
                    : entry.isVideo() ? "video/mp4" : "application/octet-stream";
        }
        Uri destination = DocumentsContract.createDocument(
                getContentResolver(),
                directory,
                mimeType,
                entry.getName());
        if (destination == null) {
            throw new IOException("无法创建目标文件");
        }
        Uri source = RecordStorage.contentUri(this, entry);
        try (InputStream input = getContentResolver().openInputStream(source);
             OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
            if (input == null || output == null) {
                throw new IOException("无法打开文件流");
            }
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                output.write(buffer, 0, count);
            }
            output.flush();
        }
    }

    @UnstableApi
    private void openRecordEditor(FileRecordEntry entry) {
        if (entry.isPhoto()) {
            openPhotoEditor(entry);
        } else if (entry.isVideo()) {
            openVideoEditor(entry);
        }
    }

    private void openPhotoEditor(FileRecordEntry entry) {
        try {
            Uri contentUri = RecordStorage.contentUri(this, entry);
            PhotoItem photo = new PhotoItem(
                    contentUri,
                    contentUri,
                    entry.getName(),
                    entry.getModifiedAt(),
                    entry.getMimeType());
            activeEditor = new EditorDialog(
                    this,
                    photo,
                    null,
                    savedUri -> importEditedPhoto(savedUri, entry.getCategoryId()));
            activeEditor.setOnDismissListener(dialog -> {
                activeEditor = null;
                refreshRecentRecords();
            });
            activeEditor.show();
        } catch (Exception error) {
            Toast.makeText(
                    this,
                    readableError(error),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void importEditedPhoto(Uri savedUri, long categoryId) {
        if (savedUri == null || cameraExecutor == null || cameraExecutor.isShutdown()) {
            return;
        }
        cameraExecutor.execute(() -> {
            Throwable failure = null;
            try {
                RecordStorage.importRecord(this, savedUri, Math.max(0L, categoryId));
            } catch (Throwable error) {
                failure = error;
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                if (finalFailure != null) {
                    Toast.makeText(
                            this,
                            readableError(finalFailure),
                            Toast.LENGTH_LONG).show();
                }
                refreshRecentRecords();
            });
        });
    }

    @UnstableApi
    private void openVideoEditor(FileRecordEntry entry) {
        try {
            Uri contentUri = RecordStorage.contentUri(this, entry);
            pendingVideoEditId = entry.getId();
            Intent intent = new Intent(this, VideoEditorActivity.class);
            intent.putExtra(VideoEditorActivity.EXTRA_MEDIA_URI, contentUri.toString());
            intent.putExtra(VideoEditorActivity.EXTRA_MEDIA_NAME, entry.getName());
            intent.putExtra(
                    VideoEditorActivity.EXTRA_MEDIA_DURATION_MS,
                    entry.getDurationMs());
            intent.putExtra(
                    VideoEditorActivity.EXTRA_MEDIA_MIME_TYPE,
                    entry.getMimeType());
            intent.putExtra(
                    VideoEditorActivity.EXTRA_CALLER_RECORD_ID,
                    entry.getId());
            intent.setClipData(ClipData.newRawUri("Ty record video", contentUri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            videoEditorLauncher.launch(intent);
        } catch (Exception error) {
            Toast.makeText(
                    this,
                    readableError(error),
                    Toast.LENGTH_LONG).show();
        }
    }

    @UnstableApi
    private void handleVideoEditorResult(
            androidx.activity.result.ActivityResult result) {
        long recordId = pendingVideoEditId;
        pendingVideoEditId = -1L;
        if (result.getResultCode() != RESULT_OK || result.getData() == null) {
            refreshRecentRecords();
            return;
        }
        long returnedId = result.getData().getLongExtra(
                VideoEditorActivity.EXTRA_CALLER_RECORD_ID,
                -1L);
        if (returnedId > 0L) {
            recordId = returnedId;
        }
        Uri outputUri = result.getData().getData();
        if (outputUri == null) {
            String value = result.getData().getStringExtra(
                    VideoEditorActivity.EXTRA_OUTPUT_URI);
            if (!TextUtils.isEmpty(value)) {
                outputUri = Uri.parse(value);
            }
        }
        if (recordId <= 0L || outputUri == null) {
            Toast.makeText(
                    this,
                    R.string.file_records_video_edit_failed,
                    Toast.LENGTH_LONG).show();
            return;
        }
        FileRecordEntry original = FileRecordDatabase.getInstance(this).getRecord(recordId);
        if (original == null) {
            refreshRecentRecords();
            return;
        }
        Uri finalOutputUri = outputUri;
        cameraExecutor.execute(() -> {
            Throwable failure = null;
            try {
                RecordStorage.replaceMediaFromUri(
                        this,
                        original,
                        finalOutputUri,
                        "video/mp4");
            } catch (Throwable error) {
                failure = error;
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                if (finalFailure != null) {
                    Toast.makeText(
                            this,
                            readableError(finalFailure),
                            Toast.LENGTH_LONG).show();
                }
                refreshRecentRecords();
            });
        });
    }

    private void returnToMainPage() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private void stopVideoRecording() {
        Recording recording = activeRecording;
        if (recording == null || stoppingRecording) {
            return;
        }
        stoppingRecording = true;
        timerHandler.removeCallbacks(timerTick);
        setRecordingUi(false);
        setAllCameraControlsEnabled(false);
        statusView.setText(R.string.saving_video);
        statusView.setVisibility(View.VISIBLE);
        try {
            recording.stop();
        } catch (RuntimeException error) {
            activeRecording = null;
            stoppingRecording = false;
            stopRecordingTimer();
            setAllCameraControlsEnabled(true);
            hideStatus();
            showVideoRecordFailure(error);
            Runnable next = afterRecordingFinalized;
            afterRecordingFinalized = null;
            if (next != null && !isDestroyed()) {
                next.run();
            }
        }
    }

    private void runAfterRecordingStops(Runnable action) {
        if (activeRecording == null) {
            action.run();
            return;
        }
        if (afterRecordingFinalized == null) {
            afterRecordingFinalized = action;
        }
        stopVideoRecording();
    }

    private void switchCaptureMode(CaptureMode requestedMode) {
        if (captureMode == requestedMode) {
            return;
        }
        runAfterRecordingStops(() -> applyCaptureMode(requestedMode));
    }

    private void toggleLensFacing() {
        int nextFacing = oppositeLensFacing(lensFacing);
        if (cameraProvider != null) {
            try {
                if (!cameraProvider.hasCamera(selectorFor(nextFacing))) {
                    Toast.makeText(
                            this,
                            R.string.camera_lens_unavailable,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
            } catch (CameraInfoUnavailableException error) {
                Toast.makeText(
                        this,
                        R.string.camera_unavailable,
                        Toast.LENGTH_SHORT).show();
                return;
            }
        }
        lensFacing = nextFacing;
        updatePreviewSwitchUi();
        rebindAfterPreviewChange(false);
    }

    private void toggleFrameOrientation() {
        portraitFrame = !portraitFrame;
        viewfinderLayout.setPortraitMode(portraitFrame);
        updatePreviewPanelHeight();
        updatePreviewSwitchUi();
        rebindAfterPreviewChange(true);
    }

    private void configureAdjustmentSliders() {
        exposureSlider.setLabel(getString(R.string.camera_exposure_short));
        exposureSlider.setValueFormatter(value -> {
            int index = Math.round(value);
            return index > 0 ? "+" + index : Integer.toString(index);
        });
        exposureSlider.setOnValueChangedListener((value, fromUser) -> {
            if (!fromUser || activeCamera == null || !exposureAvailable) {
                return;
            }
            requestedExposureIndex = Math.round(value);
            try {
                activeCamera.getCameraControl().setExposureCompensationIndex(
                        requestedExposureIndex);
            } catch (RuntimeException error) {
                Toast.makeText(
                        this,
                        R.string.camera_exposure_failed,
                        Toast.LENGTH_SHORT).show();
            }
        });

        zoomSlider.setLabel(getString(R.string.camera_zoom_short));
        zoomSlider.setValueFormatter(value ->
                String.format(Locale.CHINA, "%.1fx", value));
        zoomSlider.setOnValueChangedListener((value, fromUser) -> {
            if (!fromUser || activeCamera == null || !zoomAvailable) {
                return;
            }
            requestedZoomRatio = value;
            try {
                activeCamera.getCameraControl().setZoomRatio(requestedZoomRatio);
            } catch (RuntimeException error) {
                Toast.makeText(
                        this,
                        R.string.camera_zoom_failed,
                        Toast.LENGTH_SHORT).show();
            }
        });
        exposureSlider.setEnabled(false);
        zoomSlider.setEnabled(false);
        flashButton.setEnabled(false);
    }

    private void configureBoundCameraControls() {
        Camera camera = activeCamera;
        if (camera == null) {
            exposureAvailable = false;
            zoomAvailable = false;
            flashAvailable = false;
            updateCameraAdjustmentEnabled(false);
            return;
        }

        ExposureState exposureState = camera.getCameraInfo().getExposureState();
        Range<Integer> exposureRange = exposureState.getExposureCompensationRange();
        int exposureMin = exposureRange.getLower();
        int exposureMax = exposureRange.getUpper();
        exposureAvailable = exposureState.isExposureCompensationSupported()
                && exposureMax > exposureMin;
        requestedExposureIndex = Math.max(
                exposureMin,
                Math.min(exposureMax, requestedExposureIndex));
        if (exposureAvailable) {
            exposureSlider.setRange(
                    exposureMin,
                    exposureMax,
                    requestedExposureIndex);
            camera.getCameraControl().setExposureCompensationIndex(
                    requestedExposureIndex);
        } else {
            exposureSlider.setRange(exposureMin, exposureMax, exposureMin);
        }

        ZoomState zoomState = camera.getCameraInfo().getZoomState().getValue();
        float zoomMin = zoomState == null ? 1f : zoomState.getMinZoomRatio();
        float zoomMax = zoomState == null ? 1f : zoomState.getMaxZoomRatio();
        zoomAvailable = zoomMax > zoomMin + 0.001f;
        requestedZoomRatio = Math.max(
                zoomMin,
                Math.min(zoomMax, requestedZoomRatio));
        if (zoomAvailable) {
            zoomSlider.setRange(zoomMin, zoomMax, requestedZoomRatio);
            camera.getCameraControl().setZoomRatio(requestedZoomRatio);
        } else {
            zoomSlider.setRange(zoomMin, zoomMax, zoomMin);
        }

        flashAvailable = camera.getCameraInfo().hasFlashUnit();
        if (!flashAvailable) {
            torchEnabled = false;
        }
        applyFlashState();
        updateCameraAdjustmentEnabled(true);
    }

    private void toggleFlash() {
        if (activeCamera == null || !flashAvailable) {
            Toast.makeText(
                    this,
                    R.string.camera_flash_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        torchEnabled = !torchEnabled;
        applyFlashState();
    }

    private void applyFlashState() {
        Camera camera = activeCamera;
        if (camera != null && flashAvailable) {
            try {
                camera.getCameraControl().enableTorch(torchEnabled);
            } catch (RuntimeException error) {
                torchEnabled = false;
            }
        }
        if (imageCapture != null) {
            imageCapture.setFlashMode(torchEnabled
                    ? ImageCapture.FLASH_MODE_ON
                    : ImageCapture.FLASH_MODE_OFF);
        }
        updateFlashUi();
    }

    private void updateFlashUi() {
        if (flashButton == null) {
            return;
        }
        flashButton.setBackgroundResource(torchEnabled
                ? R.drawable.bg_camera_flash_on
                : R.drawable.bg_camera_flash_off);
        flashButton.setContentDescription(getString(torchEnabled
                ? R.string.camera_flash_turn_off
                : R.string.camera_flash_turn_on));
        flashButton.setAlpha(flashAvailable ? 1f : 0.45f);
    }

    private void updateCameraAdjustmentEnabled(boolean controlsEnabled) {
        exposureSlider.setEnabled(controlsEnabled && exposureAvailable);
        zoomSlider.setEnabled(controlsEnabled && zoomAvailable);
        flashButton.setEnabled(controlsEnabled && flashAvailable);
        updateFlashUi();
    }

    /**
     * 横屏时让黑色预览外层紧贴 16:9 取景框并把控制区上移；竖屏时增加预览高度。
     * 固定为控制区预留至少 300dp，保证拍照/录像和主操作始终位于屏幕内。
     */
    private void updatePreviewPanelHeight() {
        if (cameraRoot == null || previewContainer == null) {
            return;
        }
        int rootWidth = cameraRoot.getWidth()
                - cameraRoot.getPaddingLeft()
                - cameraRoot.getPaddingRight();
        int rootHeight = cameraRoot.getHeight()
                - cameraRoot.getPaddingTop()
                - cameraRoot.getPaddingBottom();
        if (rootWidth <= 0 || rootHeight <= 0) {
            return;
        }

        int minimumControlsHeight = dp(330);
        int maximumPreviewHeight = Math.max(
                dp(180), rootHeight - minimumControlsHeight);
        int desiredHeight;
        if (portraitFrame) {
            desiredHeight = Math.min(
                    dp(470),
                    Math.round(rootHeight * 0.55f));
        } else {
            int innerWidth = Math.max(
                    1,
                    rootWidth
                            - previewContainer.getPaddingLeft()
                            - previewContainer.getPaddingRight());
            int greenFrameHeight = Math.round(innerWidth * 9f / 16f);
            desiredHeight = greenFrameHeight
                    + previewContainer.getPaddingTop()
                    + previewContainer.getPaddingBottom()
                    + dp(24);
        }
        int minimumPreviewHeight = dp(portraitFrame ? 340 : 220);
        int targetHeight = Math.min(
                maximumPreviewHeight,
                Math.max(minimumPreviewHeight, desiredHeight));

        ViewGroup.LayoutParams rawParams = previewContainer.getLayoutParams();
        if (!(rawParams instanceof LinearLayout.LayoutParams)) {
            return;
        }
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) rawParams;
        if (params.height == targetHeight && params.weight == 0f) {
            return;
        }
        params.height = targetHeight;
        params.weight = 0f;
        previewContainer.setLayoutParams(params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void rebindAfterPreviewChange(boolean waitForLayout) {
        setAllCameraControlsEnabled(false);
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            setAllCameraControlsEnabled(true);
            return;
        }
        Runnable rebind = () -> {
            if (cameraProvider == null) {
                startCamera();
                return;
            }
            try {
                bindCameraUseCases();
            } catch (Exception error) {
                statusView.setText(R.string.camera_unavailable);
                statusView.setVisibility(View.VISIBLE);
                setAllCameraControlsEnabled(false);
            }
        };
        if (waitForLayout) {
            viewfinderLayout.post(rebind);
        } else {
            rebind.run();
        }
    }

    private void updatePreviewSwitchUi() {
        if (lensSwitchButton == null || orientationSwitchButton == null) {
            return;
        }
        lensSwitchButton.setText(lensFacing == CameraSelector.LENS_FACING_BACK
                ? R.string.camera_switch_front
                : R.string.camera_switch_back);
        orientationSwitchButton.setText(portraitFrame
                ? R.string.camera_frame_portrait
                : R.string.camera_frame_landscape);
    }

    private static int oppositeLensFacing(int facing) {
        return facing == CameraSelector.LENS_FACING_FRONT
                ? CameraSelector.LENS_FACING_BACK
                : CameraSelector.LENS_FACING_FRONT;
    }

    @NonNull
    private static CameraSelector selectorFor(int facing) {
        return facing == CameraSelector.LENS_FACING_FRONT
                ? CameraSelector.DEFAULT_FRONT_CAMERA
                : CameraSelector.DEFAULT_BACK_CAMERA;
    }

    private void applyCaptureMode(CaptureMode requestedMode) {
        captureMode = requestedMode;
        updateModeUi();
        setCaptureActionEnabled(false);
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            setCaptureActionEnabled(true);
            return;
        }
        if (cameraProvider == null) {
            startCamera();
            return;
        }
        try {
            bindCameraUseCases();
        } catch (Exception error) {
            statusView.setText(R.string.camera_unavailable);
            statusView.setVisibility(View.VISIBLE);
            setCaptureActionEnabled(false);
        }
    }

    private void updateModeUi() {
        boolean photoMode = captureMode == CaptureMode.PHOTO;
        captureButton.setVisibility(photoMode ? View.VISIBLE : View.GONE);
        recordButton.setVisibility(photoMode ? View.GONE : View.VISIBLE);
        photoModeButton.setAlpha(photoMode ? 1.0f : 0.55f);
        videoModeButton.setAlpha(photoMode ? 0.55f : 1.0f);
    }

    private void setCaptureActionEnabled(boolean enabled) {
        captureButton.setEnabled(enabled && captureMode == CaptureMode.PHOTO);
        recordButton.setEnabled(enabled && captureMode == CaptureMode.VIDEO);
    }

    private void setAllCameraControlsEnabled(boolean enabled) {
        setCaptureActionEnabled(enabled);
        photoModeButton.setEnabled(enabled);
        videoModeButton.setEnabled(enabled);
        backButton.setEnabled(enabled);
        resultsButton.setEnabled(enabled);
        lensSwitchButton.setEnabled(enabled);
        orientationSwitchButton.setEnabled(enabled);
        updateCameraAdjustmentEnabled(enabled);
    }

    private void setRecordingUi(boolean recording) {
        recordButton.setAlpha(recording ? 0.65f : 1.0f);
        photoModeButton.setEnabled(!recording);
        videoModeButton.setEnabled(!recording);
        backButton.setEnabled(true);
        resultsButton.setEnabled(true);
        recordButton.setEnabled(true);
        lensSwitchButton.setEnabled(!recording);
        orientationSwitchButton.setEnabled(!recording);
        updateCameraAdjustmentEnabled(true);
    }

    private void startRecordingTimer() {
        timerHandler.removeCallbacks(timerTick);
        recordingTimerView.setText(R.string.recording_timer_default);
        recordingTimerView.setVisibility(View.VISIBLE);
        timerHandler.post(timerTick);
    }

    private void updateRecordingTimer() {
        long elapsedSeconds = Math.max(
                0L,
                (SystemClock.elapsedRealtime() - recordingStartElapsedMs) / 1_000L);
        long hours = elapsedSeconds / 3_600L;
        long minutes = (elapsedSeconds % 3_600L) / 60L;
        long seconds = elapsedSeconds % 60L;
        String formatted = hours > 0L
                ? String.format(Locale.CHINA, "%02d:%02d:%02d", hours, minutes, seconds)
                : String.format(Locale.CHINA, "%02d:%02d", minutes, seconds);
        recordingTimerView.setText(formatted);
    }

    private void stopRecordingTimer() {
        timerHandler.removeCallbacks(timerTick);
        recordingTimerView.setVisibility(View.GONE);
        recordingTimerView.setText(R.string.recording_timer_default);
    }

    private boolean isCurrentUseCaseReady() {
        return captureMode == CaptureMode.PHOTO
                ? imageCapture != null
                : videoCapture != null;
    }

    private void showVideoRecordFailure(Throwable error) {
        String detail = TextUtils.isEmpty(error.getMessage())
                ? error.getClass().getSimpleName()
                : error.getMessage();
        Toast.makeText(
                this,
                getString(R.string.video_record_failed, detail),
                Toast.LENGTH_LONG).show();
    }

    private static String readableError(Throwable error) {
        return TextUtils.isEmpty(error.getMessage())
                ? error.getClass().getSimpleName()
                : error.getMessage();
    }

    private static String createVideoName(long timeMillis) {
        String timestamp = new SimpleDateFormat(
                "yyyyMMdd_HHmmss_SSS",
                Locale.CHINA).format(new Date(timeMillis));
        return "TY_" + timestamp + ".mp4";
    }

    private void refreshRecentRecords() {
        if (cameraExecutor == null
                || cameraExecutor.isShutdown()
                || recentRecordAdapter == null) {
            return;
        }
        cameraExecutor.execute(() -> {
            List<FileRecordEntry> records = new ArrayList<>();
            List<RecordCategory> categories = new ArrayList<>();
            try {
                FileRecordDatabase database = FileRecordDatabase.getInstance(this);
                records.addAll(database.queryRecords(FileRecordEntry.KIND_PHOTO, 0L));
                records.addAll(database.queryRecords(FileRecordEntry.KIND_VIDEO, 0L));
                categories.addAll(database.queryCategories());
            } catch (RuntimeException ignored) {
                // 单次列表读取失败不影响拍照和录像；下次回到页面时会重新加载。
            }
            runOnUiThread(() -> {
                if (isDestroyed() || recentRecordAdapter == null) {
                    return;
                }
                recentRecordAdapter.submit(records, categories);
                updateRecentEmptyState();
            });
        });
    }

    private void hideStatus() {
        statusView.setVisibility(View.GONE);
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != EditorDialog.REQUEST_BACKGROUND_MUSIC
                || resultCode != RESULT_OK
                || data == null
                || data.getData() == null
                || activeEditor == null
                || !activeEditor.isShowing()) {
            return;
        }
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // 当前编辑会话仍可使用临时读取权限。
        }
        activeEditor.onBackgroundMusicPicked(uri);
    }

    @Override
    protected void onStop() {
        if (activeRecording != null && !stoppingRecording) {
            stopVideoRecording();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        timerHandler.removeCallbacks(timerTick);
        Recording recording = activeRecording;
        activeRecording = null;
        if (recording != null) {
            try {
                recording.close();
            } catch (RuntimeException ignored) {
                // 生命周期结束时尽力终止录像，Finalize 回调会处理 MediaStore 状态。
            }
        }
        if (cameraProvider != null) {
            cameraProvider.unbindAll();
        }
        activeCamera = null;
        if (activeEditor != null && activeEditor.isShowing()) {
            activeEditor.dismiss();
        }
        activeEditor = null;
        if (recentRecordAdapter != null) {
            recentRecordAdapter.release();
            recentRecordAdapter = null;
        }
        cameraExecutor.shutdown();
        super.onDestroy();
    }
}
