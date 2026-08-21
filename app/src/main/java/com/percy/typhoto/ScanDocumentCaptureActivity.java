package com.percy.typhoto;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.OrientationEventListener;
import android.view.Surface;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ViewPort;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 单拍或连续拍摄文档页面，并在每次拍摄后离线执行中文 OCR。 */
public final class ScanDocumentCaptureActivity extends AppCompatActivity {
    public static final String EXTRA_FILE_ID = "scan_document_file_id";
    public static final String EXTRA_CAPTURE_MODE = "scan_document_capture_mode";
    public static final String EXTRA_COLOR_MODE = "scan_document_color_mode";
    public static final String EXTRA_ADDED_PAGES = "scan_document_added_pages";
    public static final String MODE_SINGLE = "single";
    public static final String MODE_CONTINUOUS = "continuous";
    public static final String COLOR_ORIGINAL = "original";
    public static final String COLOR_BLACK_WHITE = "black_white";

    private final ExecutorService cameraExecutor = Executors.newSingleThreadExecutor();
    private final ActivityResultLauncher<String> cameraPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) startCamera();
                else {
                    Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show();
                    finish();
                }
            });

    private ScanDatabase database;
    private TextRecognizer recognizer;
    private PreviewView previewView;
    private TextView statusView;
    private TextView countView;
    private ImageCapture imageCapture;
    private Camera camera;
    private OrientationEventListener orientationListener;
    private long fileId;
    private int pageCount;
    private int addedPageCount;
    private int targetRotation = Surface.ROTATION_0;
    private String captureMode = MODE_CONTINUOUS;
    private String colorMode = COLOR_ORIGINAL;
    private boolean processing;
    private boolean torchEnabled;
    private boolean destroyed;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scan_document_capture);
        UiInsets.applySafeDrawing(findViewById(R.id.scan_document_capture_root));

        fileId = getIntent().getLongExtra(EXTRA_FILE_ID, -1L);
        captureMode = MODE_SINGLE.equals(getIntent().getStringExtra(EXTRA_CAPTURE_MODE))
                ? MODE_SINGLE : MODE_CONTINUOUS;
        colorMode = COLOR_BLACK_WHITE.equals(getIntent().getStringExtra(EXTRA_COLOR_MODE))
                ? COLOR_BLACK_WHITE : COLOR_ORIGINAL;
        database = new ScanDatabase(this);
        ScanRecordFile record = database.getFile(fileId);
        if (record == null || !record.isOcrDocument()) {
            finish();
            return;
        }
        recognizer = TextRecognition.getClient(
                new ChineseTextRecognizerOptions.Builder().build());
        previewView = findViewById(R.id.scan_document_preview);
        statusView = findViewById(R.id.scan_document_capture_status);
        countView = findViewById(R.id.scan_document_capture_count);
        pageCount = database.queryDocumentPages(fileId).size();
        updateCount();
        updateModeLabels();

        findViewById(R.id.scan_document_capture_back).setOnClickListener(view -> finishWithResult());
        findViewById(R.id.scan_document_capture_done).setOnClickListener(view -> finishWithResult());
        findViewById(R.id.scan_document_capture_torch).setOnClickListener(view -> toggleTorch());
        findViewById(R.id.scan_document_capture_button).setOnClickListener(view -> capturePage());
        findViewById(R.id.scan_document_capture_mode).setOnClickListener(view -> {
            captureMode = MODE_SINGLE.equals(captureMode) ? MODE_CONTINUOUS : MODE_SINGLE;
            updateModeLabels();
        });
        findViewById(R.id.scan_document_color_mode).setOnClickListener(view -> {
            colorMode = COLOR_BLACK_WHITE.equals(colorMode) ? COLOR_ORIGINAL : COLOR_BLACK_WHITE;
            updateModeLabels();
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { finishWithResult(); }
        });
        startOrientationTracking();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA);
        }
    }

    private void startCamera() {
        if (previewView.getWidth() <= 0 || previewView.getHeight() <= 0) {
            previewView.post(this::startCamera);
            return;
        }
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());
                imageCapture = new ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .setTargetRotation(targetRotation)
                        .build();
                CameraSelector selector = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                        ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA;
                provider.unbindAll();
                UseCaseGroup.Builder group = new UseCaseGroup.Builder()
                        .addUseCase(preview)
                        .addUseCase(imageCapture);
                ViewPort viewPort = previewView.getViewPort();
                if (viewPort != null) group.setViewPort(viewPort);
                camera = provider.bindToLifecycle(this, selector, group.build());
                findViewById(R.id.scan_document_capture_button).setEnabled(true);
            } catch (Throwable error) {
                Toast.makeText(this, R.string.camera_unavailable, Toast.LENGTH_LONG).show();
                findViewById(R.id.scan_document_capture_button).setEnabled(false);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void capturePage() {
        if (processing || imageCapture == null) return;
        imageCapture.setTargetRotation(targetRotation);
        processing = true;
        setCaptureEnabled(false);
        int nextPage = pageCount + 1;
        statusView.setText(getString(R.string.scan_document_capture_processing, nextPage));
        final File output;
        try {
            output = ScanDocumentStorage.newPageFile(this, fileId);
        } catch (IOException error) {
            finishCaptureWithError(error);
            return;
        }
        ImageCapture.OutputFileOptions options = new ImageCapture.OutputFileOptions.Builder(output).build();
        imageCapture.takePicture(options, cameraExecutor, new ImageCapture.OnImageSavedCallback() {
            @Override
            public void onImageSaved(@NonNull ImageCapture.OutputFileResults result) {
                try {
                    ScanDocumentStorage.normalizeCapturedPage(
                            output, COLOR_BLACK_WHITE.equals(colorMode));
                    recognizeAndSave(output, nextPage);
                } catch (Throwable error) {
                    output.delete();
                    runOnUiThread(() -> finishCaptureWithError(error));
                }
            }

            @Override
            public void onError(@NonNull ImageCaptureException error) {
                output.delete();
                runOnUiThread(() -> finishCaptureWithError(error));
            }
        });
    }

    private void recognizeAndSave(File imageFile, int pageNumber) {
        final InputImage image;
        try {
            image = InputImage.fromFilePath(this, Uri.fromFile(imageFile));
        } catch (IOException error) {
            runOnUiThread(() -> saveRecognizedPage(imageFile, "", pageNumber));
            return;
        }
        recognizer.process(image)
                .addOnSuccessListener(ContextCompat.getMainExecutor(this), result ->
                        saveRecognizedPage(imageFile, result.getText(), pageNumber))
                .addOnFailureListener(ContextCompat.getMainExecutor(this), error ->
                        saveRecognizedPage(imageFile, "", pageNumber));
    }

    private void saveRecognizedPage(File imageFile, String text, int pageNumber) {
        if (destroyed) {
            imageFile.delete();
            return;
        }
        try {
            database.addDocumentPage(fileId, imageFile.getAbsolutePath(), text);
            pageCount++;
            addedPageCount++;
            updateCount();
            statusView.setText(getString(R.string.scan_document_capture_success, pageNumber));
        } catch (Throwable error) {
            imageFile.delete();
            statusView.setText(getString(R.string.scan_document_capture_failed, message(error)));
        } finally {
            processing = false;
            setCaptureEnabled(true);
            if (MODE_SINGLE.equals(captureMode) && addedPageCount > 0) {
                finishWithResult();
            }
        }
    }

    private void finishWithResult() {
        if (processing) {
            Toast.makeText(this, R.string.scan_document_processing_wait, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent result = new Intent();
        result.putExtra(EXTRA_ADDED_PAGES, addedPageCount);
        result.putExtra(EXTRA_CAPTURE_MODE, captureMode);
        result.putExtra(EXTRA_COLOR_MODE, colorMode);
        setResult(addedPageCount > 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        finish();
    }

    private void updateModeLabels() {
        TextView mode = findViewById(R.id.scan_document_capture_mode);
        TextView color = findViewById(R.id.scan_document_color_mode);
        mode.setText(getString(R.string.scan_document_capture_mode_value,
                getString(MODE_SINGLE.equals(captureMode)
                        ? R.string.scan_document_capture_mode_single
                        : R.string.scan_document_capture_mode_continuous)));
        color.setText(getString(R.string.scan_document_color_mode_value,
                getString(COLOR_BLACK_WHITE.equals(colorMode)
                        ? R.string.scan_document_color_bw
                        : R.string.scan_document_color_original)));
    }

    private void startOrientationTracking() {
        orientationListener = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int orientation) {
                if (orientation == ORIENTATION_UNKNOWN) return;
                if (orientation >= 45 && orientation < 135) {
                    targetRotation = Surface.ROTATION_270;
                } else if (orientation >= 135 && orientation < 225) {
                    targetRotation = Surface.ROTATION_180;
                } else if (orientation >= 225 && orientation < 315) {
                    targetRotation = Surface.ROTATION_90;
                } else {
                    targetRotation = Surface.ROTATION_0;
                }
                if (imageCapture != null) imageCapture.setTargetRotation(targetRotation);
            }
        };
        if (orientationListener.canDetectOrientation()) orientationListener.enable();
    }

    private void finishCaptureWithError(Throwable error) {
        statusView.setText(getString(R.string.scan_document_capture_failed, message(error)));
        processing = false;
        setCaptureEnabled(true);
    }

    private void toggleTorch() {
        if (camera == null || !camera.getCameraInfo().hasFlashUnit()) return;
        torchEnabled = !torchEnabled;
        camera.getCameraControl().enableTorch(torchEnabled);
        View button = findViewById(R.id.scan_document_capture_torch);
        button.setAlpha(torchEnabled ? 1f : 0.65f);
    }

    private void setCaptureEnabled(boolean enabled) {
        findViewById(R.id.scan_document_capture_button).setEnabled(enabled);
    }

    private void updateCount() {
        countView.setText(getString(R.string.scan_document_capture_count, pageCount));
    }

    private static String message(Throwable error) {
        String value = error == null ? null : error.getMessage();
        return value == null || value.trim().isEmpty() ? "未知错误" : value.trim();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (orientationListener != null) orientationListener.disable();
        cameraExecutor.shutdownNow();
        if (recognizer != null) recognizer.close();
        if (database != null) database.close();
        super.onDestroy();
    }
}
