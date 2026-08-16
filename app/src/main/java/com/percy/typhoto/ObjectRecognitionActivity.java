package com.percy.typhoto;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.PopupMenu;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ViewPort;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.label.ImageLabel;
import com.google.mlkit.vision.label.ImageLabeler;
import com.google.mlkit.vision.label.ImageLabeling;
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions;
import com.google.mlkit.vision.objects.DetectedObject;
import com.google.mlkit.vision.objects.ObjectDetection;
import com.google.mlkit.vision.objects.ObjectDetector;
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ObjectRecognitionActivity extends AppCompatActivity
        implements ObjectRecordAdapter.Actions {
    private static final float IMAGE_MATCH_ACCEPTANCE = 0.70f;
    private static final int KNOWLEDGE_QUERY_TIMEOUT_MS = 6_000;
    private static final int MODE_SHOW_ALL = 10_001;
    private static final int MODE_TIME_NEWEST = 10_002;
    private static final int MODE_TIME_OLDEST = 10_003;
    private static final int MODE_ENTER_SELECTION = 10_004;
    private static final int MODE_SELECT_VISIBLE = 10_005;
    private static final int MODE_BATCH_SHARE = 10_006;
    private static final int MODE_BATCH_DELETE = 10_007;
    private static final int MODE_CLEAR_SELECTION = 10_008;
    private static final int MODE_EXIT_SELECTION = 10_009;
    private static final int MODE_CATEGORY_BASE = 20_000;

    private PreviewView previewView;
    private ObjectRecognitionOverlayView overlayView;
    private TextView previewNameView;
    private TextView currentResultView;
    private TextView onlineStatusView;
    private TextView emptyView;
    private TextView recordsSubtitleView;
    private AppCompatButton identifyButton;
    private AppCompatButton nameButton;
    private AppCompatButton saveButton;
    private AppCompatButton modeButton;
    private ObjectRecordAdapter adapter;
    private ObjectRecordDatabase database;
    private ObjectDetector objectDetector;
    private ImageLabeler imageLabeler;
    private ProcessCameraProvider cameraProvider;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private boolean recognizing;
    private boolean saving;
    private boolean cameraReady;
    private boolean selectionMode;
    private boolean newestFirst = true;
    @Nullable private String categoryFilter;
    private final List<ObjectRecord> allRecords = new ArrayList<>();
    private final List<ObjectRecord> visibleRecords = new ArrayList<>();
    private final Set<Long> selectedRecordIds = new LinkedHashSet<>();
    @Nullable private PendingRecognition pendingRecognition;

    private final ActivityResultLauncher<String> cameraPermission =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        if (granted) startCamera();
                        else {
                            Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG)
                                    .show();
                            cameraReady = false;
                            updateActionButtons();
                        }
                    });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_object_recognition);
        UiInsets.applySafeDrawing(findViewById(R.id.object_root));

        previewView = findViewById(R.id.object_preview);
        overlayView = findViewById(R.id.object_overlay);
        previewNameView = findViewById(R.id.object_preview_name);
        currentResultView = findViewById(R.id.object_current_result);
        onlineStatusView = findViewById(R.id.object_online_status);
        emptyView = findViewById(R.id.object_records_empty);
        recordsSubtitleView = findViewById(R.id.object_records_subtitle);
        identifyButton = findViewById(R.id.object_identify);
        nameButton = findViewById(R.id.object_name);
        saveButton = findViewById(R.id.object_save);
        modeButton = findViewById(R.id.object_mode);
        RecyclerView list = findViewById(R.id.object_record_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ObjectRecordAdapter(this);
        list.setAdapter(adapter);

        database = new ObjectRecordDatabase(this);
        objectDetector = ObjectDetection.getClient(
                new ObjectDetectorOptions.Builder()
                        .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                        .enableMultipleObjects()
                        .enableClassification()
                        .build());
        imageLabeler = ImageLabeling.getClient(
                new ImageLabelerOptions.Builder()
                        .setConfidenceThreshold(0.35f)
                        .build());

        findViewById(R.id.object_back).setOnClickListener(view -> finish());
        identifyButton.setOnClickListener(view -> identifyCurrentFrame());
        nameButton.setOnClickListener(view -> nameCurrentFrame());
        saveButton.setOnClickListener(view -> savePendingRecognition());
        modeButton.setOnClickListener(view -> showModeMenu());
        updateActionButtons();
        refreshRecords();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (database != null) refreshRecords();
    }

    private void startCamera() {
        if (previewView.getWidth() <= 0 || previewView.getHeight() <= 0) {
            previewView.post(this::startCamera);
            return;
        }
        ListenableFuture<ProcessCameraProvider> future =
                ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                cameraProvider = future.get();
                CameraSelector selector = cameraProvider.hasCamera(
                        CameraSelector.DEFAULT_BACK_CAMERA)
                        ? CameraSelector.DEFAULT_BACK_CAMERA
                        : CameraSelector.DEFAULT_FRONT_CAMERA;
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());
                UseCaseGroup.Builder group = new UseCaseGroup.Builder().addUseCase(preview);
                ViewPort viewPort = previewView.getViewPort();
                if (viewPort != null) group.setViewPort(viewPort);
                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(this, selector, group.build());
                cameraReady = true;
                updateActionButtons();
            } catch (Throwable error) {
                cameraReady = false;
                updateActionButtons();
                Toast.makeText(this, R.string.object_camera_unavailable, Toast.LENGTH_LONG)
                        .show();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void identifyCurrentFrame() {
        if (recognizing || saving) return;
        Bitmap bitmap = previewView.getBitmap();
        if (bitmap == null || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
            Toast.makeText(this, R.string.object_preview_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        discardPendingRecognition(true);
        recognizing = true;
        overlayView.clearDetection();
        onlineStatusView.setVisibility(View.GONE);
        updateActionButtons();
        currentResultView.setText(R.string.object_identifying);
        InputImage input = InputImage.fromBitmap(bitmap, 0);
        objectDetector.process(input).addOnCompleteListener(objectTask -> {
            List<DetectedObject> objects = objectTask.isSuccessful()
                    && objectTask.getResult() != null
                    ? objectTask.getResult() : Collections.emptyList();
            DetectedObject primary = selectPrimary(objects, bitmap.getWidth(), bitmap.getHeight());
            Bitmap labelBitmap = cropForLabeling(bitmap, primary);
            InputImage labelInput = InputImage.fromBitmap(labelBitmap, 0);
            imageLabeler.process(labelInput)
                    .addOnSuccessListener(labels -> completeRecognition(bitmap, labelBitmap,
                            primary, labels))
                    .addOnFailureListener(error -> completeRecognition(bitmap, labelBitmap,
                            primary, Collections.emptyList()));
        });
    }

    private void completeRecognition(
            @NonNull Bitmap source,
            @NonNull Bitmap labelBitmap,
            @Nullable DetectedObject primary,
            @NonNull List<ImageLabel> labels) {
        if (labelBitmap != source && !labelBitmap.isRecycled()) labelBitmap.recycle();
        String rawLabel = bestRawLabel(labels, primary);
        float confidence = bestConfidence(labels, primary);
        String offlineName = TextUtils.isEmpty(rawLabel)
                ? getString(R.string.object_name_unknown)
                : ObjectLabelTranslator.translate(rawLabel);
        String offlineCategory = ObjectLabelTranslator.inferCategory(rawLabel, offlineName);
        if (primary == null) overlayView.showCentralDetection();
        else overlayView.setDetection(
                primary.getBoundingBox(), source.getWidth(), source.getHeight());
        currentResultView.setText(R.string.object_current_pending);
        startOnlineFallback(
                source,
                offlineName,
                rawLabel,
                offlineCategory,
                labelsSummary(labels, primary),
                confidence);
    }

    private void startOnlineFallback(
            @NonNull Bitmap source,
            @NonNull String offlineName,
            @NonNull String rawLabel,
            @NonNull String offlineCategory,
            @NonNull String labels,
            float confidence) {
        postOnlineStatus(R.string.object_online_preparing);
        ioExecutor.execute(() -> {
            String onlineName = "";
            Throwable queryError = null;
            try {
                postOnlineStatus(R.string.object_online_connecting);
                if (!TextUtils.isEmpty(rawLabel)) {
                    onlineName = queryChineseTerminologyName(rawLabel);
                }
                postOnlineStatus(R.string.object_online_processing);
            } catch (Throwable error) {
                queryError = error;
            }

            String finalOnlineName = onlineName;
            Throwable finalQueryError = queryError;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (!source.isRecycled()) source.recycle();
                    return;
                }
                String resolvedName = TextUtils.isEmpty(finalOnlineName)
                        ? offlineName
                        : ObjectLabelTranslator.translate(finalOnlineName);
                String resolvedCategory = TextUtils.isEmpty(finalOnlineName)
                        ? offlineCategory
                        : ObjectLabelTranslator.inferCategory(
                                rawLabel + " " + finalOnlineName,
                                resolvedName);
                if (!TextUtils.isEmpty(finalOnlineName)) {
                    currentResultView.setText(getString(
                            R.string.object_current_online, resolvedName));
                    onlineStatusView.setText(getString(
                            R.string.object_online_completed, resolvedName));
                } else if (finalQueryError != null) {
                    currentResultView.setText(getString(
                            R.string.object_current_result,
                            resolvedName,
                            Math.round(Math.max(0f, Math.min(1f, confidence)) * 100f)));
                    onlineStatusView.setText(getString(
                            R.string.object_online_failed,
                            readableNetworkError(finalQueryError)));
                } else {
                    currentResultView.setText(getString(
                            R.string.object_current_result,
                            resolvedName,
                            Math.round(Math.max(0f, Math.min(1f, confidence)) * 100f)));
                    onlineStatusView.setText(getString(
                            R.string.object_online_no_match, resolvedName));
                }
                onlineStatusView.setVisibility(View.VISIBLE);
                String finalLabels = TextUtils.isEmpty(finalOnlineName)
                        ? labels
                        : labels + (TextUtils.isEmpty(labels) ? "" : "; ")
                                + "online=" + finalOnlineName;
                stageRecognitionAndAskToSave(
                        source,
                        resolvedName,
                        resolvedCategory,
                        finalLabels,
                        confidence);
            });
        });
    }

    private void postOnlineStatus(int stringResource) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            onlineStatusView.setText(stringResource);
            onlineStatusView.setVisibility(View.VISIBLE);
        });
    }

    @NonNull
    private static String queryChineseTerminologyName(@NonNull String query) throws Exception {
        String normalized = query.trim();
        if (normalized.isEmpty()) return "";
        String encoded = URLEncoder.encode(
                normalized,
                StandardCharsets.UTF_8.name());
        URL url = new URL(
                "https://api.mymemory.translated.net/get?q="
                        + encoded + "&langpair=en%7Czh-CN");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(KNOWLEDGE_QUERY_TIMEOUT_MS);
        connection.setReadTimeout(KNOWLEDGE_QUERY_TIMEOUT_MS);
        connection.setRequestProperty(
                "User-Agent",
                "TyPhoto/8.0 (Android object-name lookup)");
        connection.setRequestProperty("Accept", "application/json");
        try {
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("知识库响应码 " + code);
            }
            StringBuilder json = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(
                            connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null && json.length() < 65_536) {
                    json.append(line);
                }
            }
            JSONObject response = new JSONObject(json.toString());
            JSONObject data = response.optJSONObject("responseData");
            String translated = data == null
                    ? ""
                    : normalizeCommonTraditionalChinese(
                            data.optString("translatedText", "").trim());
            return translated.equalsIgnoreCase(normalized) || !containsHanCharacter(translated)
                    ? ""
                    : translated;
        } finally {
            connection.disconnect();
        }
    }

    private static boolean containsHanCharacter(@NonNull String value) {
        for (int index = 0; index < value.length(); index++) {
            Character.UnicodeScript script = Character.UnicodeScript.of(value.charAt(index));
            if (script == Character.UnicodeScript.HAN) return true;
        }
        return false;
    }

    @NonNull
    private static String normalizeCommonTraditionalChinese(@NonNull String value) {
        return value
                .replace('運', '运').replace('動', '动').replace('體', '体')
                .replace('電', '电').replace('視', '视').replace('腦', '脑')
                .replace('機', '机').replace('車', '车').replace('門', '门')
                .replace('書', '书').replace('貓', '猫').replace('燈', '灯')
                .replace('櫃', '柜').replace('臺', '台').replace('灣', '湾')
                .replace('樂', '乐').replace('線', '线').replace('畫', '画')
                .replace('圖', '图').replace('內', '内').replace('處', '处')
                .replace('廣', '广').replace('東', '东').replace('國', '国')
                .replace('語', '语').replace('聲', '声').replace('稱', '称')
                .replace('錄', '录').replace('檔', '档').replace('類', '类')
                .replace('別', '别').replace('識', '识');
    }

    private void nameCurrentFrame() {
        if (recognizing || saving || !cameraReady) return;
        Bitmap bitmap = previewView.getBitmap();
        if (bitmap == null || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
            Toast.makeText(this, R.string.object_preview_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setHint(R.string.object_name_capture_hint);
        input.setPadding(48, 0, 48, 0);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.object_name_capture_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, (ignored, which) -> recycle(bitmap))
                .setPositiveButton(R.string.save, null)
                .create();
        dialog.setOnCancelListener(ignored -> recycle(bitmap));
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) {
                    Toast.makeText(this, R.string.object_name_empty, Toast.LENGTH_SHORT).show();
                    return;
                }
                String category = ObjectLabelTranslator.inferCategory(name, name);
                replacePendingRecognition(new PendingRecognition(
                        bitmap,
                        name,
                        category,
                        "manual=" + name,
                        1f));
                overlayView.showCentralDetection();
                currentResultView.setText(getString(R.string.object_current_named, name));
                onlineStatusView.setVisibility(View.GONE);
                showPreviewName(name);
                dialog.dismiss();
            });
            input.requestFocus();
        });
        dialog.show();
    }

    private void stageRecognitionAndAskToSave(
            @NonNull Bitmap bitmap,
            @NonNull String name,
            @NonNull String category,
            @NonNull String labels,
            float confidence) {
        replacePendingRecognition(new PendingRecognition(
                bitmap, name, category, labels, confidence));
        showPreviewName(name);
        finishRecognizing();
        new AlertDialog.Builder(this)
                .setTitle(R.string.object_save_confirm_first_title)
                .setMessage(getString(R.string.object_save_confirm_first_message, name))
                .setNegativeButton(R.string.object_save_no,
                        (dialog, which) -> compareWithSavedImagesAndAskAgain())
                .setPositiveButton(R.string.object_save_yes,
                        (dialog, which) -> savePendingRecognition())
                .setOnCancelListener(dialog -> discardPendingRecognition(true))
                .show();
    }

    private void compareWithSavedImagesAndAskAgain() {
        PendingRecognition candidate = pendingRecognition;
        if (candidate == null || candidate.bitmap.isRecycled()) {
            discardPendingRecognition(true);
            return;
        }
        recognizing = true;
        updateActionButtons();
        currentResultView.setText(R.string.object_comparison_starting);
        onlineStatusView.setText(R.string.object_comparison_preparing);
        onlineStatusView.setVisibility(View.VISIBLE);
        ioExecutor.execute(() -> {
            List<ObjectRecord> records = database.queryRecords();
            ImageMatchResult result = findBestImageMatch(candidate.bitmap, records);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || pendingRecognition != candidate) return;
                showSecondSaveConfirmation(candidate, result, records.size());
            });
        });
    }

    @NonNull
    private ImageMatchResult findBestImageMatch(
            @NonNull Bitmap source, @NonNull List<ObjectRecord> records) {
        ImageSignature sourceSignature = createImageSignature(source);
        ObjectRecord bestRecord = null;
        float bestScore = 0f;
        int compared = 0;
        for (ObjectRecord record : records) {
            File file = new File(record.imagePath);
            if (!file.isFile()) continue;
            Bitmap stored = loadPreviewBitmap(file.getAbsolutePath(), 512, 512);
            if (stored == null) continue;
            try {
                ImageSignature storedSignature = createImageSignature(stored);
                float score = imageSimilarity(sourceSignature, storedSignature);
                if (score > bestScore) {
                    bestScore = score;
                    bestRecord = record;
                }
            } finally {
                recycle(stored);
            }
            compared++;
            postComparisonProgress(compared, records.size());
        }
        return new ImageMatchResult(bestRecord, bestScore, compared);
    }

    private void postComparisonProgress(int compared, int total) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            onlineStatusView.setText(getString(
                    R.string.object_comparison_progress, compared, total));
            onlineStatusView.setVisibility(View.VISIBLE);
        });
    }

    private void showSecondSaveConfirmation(
            @NonNull PendingRecognition original,
            @NonNull ImageMatchResult match,
            int totalRecords) {
        PendingRecognition resolved = original;
        String message;
        if (match.record != null && match.score >= IMAGE_MATCH_ACCEPTANCE) {
            String matchLabels = original.labels
                    + (TextUtils.isEmpty(original.labels) ? "" : "; ")
                    + "localMatch=" + match.record.id
                    + "; similarity=" + String.format(Locale.ROOT, "%.4f", match.score);
            resolved = new PendingRecognition(
                    original.bitmap,
                    match.record.name,
                    match.record.category,
                    matchLabels,
                    Math.max(original.confidence, match.score));
            replacePendingRecognition(resolved);
            showPreviewName(resolved.name);
            currentResultView.setText(getString(
                    R.string.object_current_local_match,
                    resolved.name,
                    Math.round(match.score * 100f)));
            onlineStatusView.setText(getString(
                    R.string.object_comparison_matched,
                    match.compared,
                    match.record.name,
                    Math.round(match.score * 100f)));
            message = getString(
                    R.string.object_save_confirm_second_match_message,
                    resolved.name,
                    Math.round(match.score * 100f));
        } else {
            currentResultView.setText(getString(
                    R.string.object_current_no_local_match, original.name));
            if (totalRecords == 0) {
                onlineStatusView.setText(R.string.object_comparison_no_records);
                message = getString(
                        R.string.object_save_confirm_second_empty_message, original.name);
            } else {
                onlineStatusView.setText(getString(
                        R.string.object_comparison_no_match, match.compared));
                message = getString(
                        R.string.object_save_confirm_second_no_match_message, original.name);
            }
        }
        finishRecognizing();
        new AlertDialog.Builder(this)
                .setTitle(R.string.object_save_confirm_second_title)
                .setMessage(message)
                .setNegativeButton(R.string.object_save_no,
                        (dialog, which) -> discardPendingRecognition(true))
                .setPositiveButton(R.string.object_save_yes,
                        (dialog, which) -> savePendingRecognition())
                .setOnCancelListener(dialog -> discardPendingRecognition(true))
                .show();
    }

    @NonNull
    private static ImageSignature createImageSignature(@NonNull Bitmap bitmap) {
        Bitmap hashBitmap = Bitmap.createScaledBitmap(bitmap, 9, 8, true);
        long differenceHash = 0L;
        int bit = 0;
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                if (luminance(hashBitmap.getPixel(x, y))
                        < luminance(hashBitmap.getPixel(x + 1, y))) {
                    differenceHash |= 1L << bit;
                }
                bit++;
            }
        }
        if (hashBitmap != bitmap) recycle(hashBitmap);

        Bitmap histogramBitmap = Bitmap.createScaledBitmap(bitmap, 32, 32, true);
        float[] histogram = new float[16];
        for (int y = 0; y < histogramBitmap.getHeight(); y++) {
            for (int x = 0; x < histogramBitmap.getWidth(); x++) {
                int value = luminance(histogramBitmap.getPixel(x, y));
                histogram[Math.min(15, value / 16)] += 1f;
            }
        }
        float count = histogramBitmap.getWidth() * (float) histogramBitmap.getHeight();
        for (int index = 0; index < histogram.length; index++) histogram[index] /= count;
        if (histogramBitmap != bitmap) recycle(histogramBitmap);
        return new ImageSignature(differenceHash, histogram);
    }

    private static int luminance(int color) {
        int red = (color >> 16) & 0xFF;
        int green = (color >> 8) & 0xFF;
        int blue = color & 0xFF;
        return (red * 299 + green * 587 + blue * 114) / 1000;
    }

    private static float imageSimilarity(
            @NonNull ImageSignature first, @NonNull ImageSignature second) {
        float hashScore = 1f - Long.bitCount(first.differenceHash ^ second.differenceHash) / 64f;
        float histogramScore = 0f;
        for (int index = 0; index < first.histogram.length; index++) {
            histogramScore += Math.min(first.histogram[index], second.histogram[index]);
        }
        return Math.max(0f, Math.min(1f, hashScore * 0.70f + histogramScore * 0.30f));
    }

    private void savePendingRecognition() {
        if (recognizing || saving) return;
        PendingRecognition item = pendingRecognition;
        if (item == null || item.bitmap.isRecycled()) {
            Toast.makeText(this, R.string.object_nothing_to_save, Toast.LENGTH_SHORT).show();
            updateActionButtons();
            return;
        }
        saving = true;
        updateActionButtons();
        ioExecutor.execute(() -> {
            Throwable failure = null;
            File output = null;
            try {
                File directory = new File(getFilesDir(), "object_records/images");
                if (!directory.isDirectory() && !directory.mkdirs()) {
                    throw new IllegalStateException("无法创建识物图片目录");
                }
                String time = new SimpleDateFormat(
                        "yyyyMMdd_HHmmss_SSS", Locale.CHINA).format(new Date());
                output = new File(directory, "TY_OBJECT_" + time + ".jpg");
                try (FileOutputStream stream = new FileOutputStream(output)) {
                    if (!item.bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)) {
                        throw new IllegalStateException("图片编码失败");
                    }
                    stream.flush();
                }
                database.insertRecord(
                        item.name,
                        item.category,
                        output.getAbsolutePath(),
                        item.labels,
                        item.confidence);
            } catch (Throwable error) {
                failure = error;
                if (output != null && output.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    output.delete();
                }
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                saving = false;
                if (finalFailure == null) {
                    if (pendingRecognition == item) pendingRecognition = null;
                    recycle(item.bitmap);
                    currentResultView.setText(getString(
                            R.string.object_current_saved, item.name));
                    refreshRecords();
                    Toast.makeText(this, getString(R.string.object_saved, item.name),
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, getString(
                            R.string.object_recognition_error, readableError(finalFailure)),
                            Toast.LENGTH_LONG).show();
                }
                updateActionButtons();
            });
        });
    }

    private void finishRecognizing() {
        recognizing = false;
        updateActionButtons();
    }

    private void replacePendingRecognition(@NonNull PendingRecognition replacement) {
        if (pendingRecognition != null && pendingRecognition.bitmap != replacement.bitmap) {
            recycle(pendingRecognition.bitmap);
        }
        pendingRecognition = replacement;
        updateActionButtons();
    }

    private void discardPendingRecognition(boolean resetVisualState) {
        if (pendingRecognition != null) recycle(pendingRecognition.bitmap);
        pendingRecognition = null;
        if (resetVisualState) {
            overlayView.clearDetection();
            previewNameView.setText("");
            previewNameView.setVisibility(View.GONE);
            currentResultView.setText(R.string.object_current_empty);
            onlineStatusView.setText("");
            onlineStatusView.setVisibility(View.GONE);
        }
        updateActionButtons();
    }

    private void showPreviewName(@NonNull String name) {
        previewNameView.setText(name);
        previewNameView.setVisibility(View.VISIBLE);
    }

    private void updateActionButtons() {
        boolean cameraActionEnabled = cameraReady && !recognizing && !saving;
        identifyButton.setEnabled(cameraActionEnabled);
        nameButton.setEnabled(cameraActionEnabled);
        saveButton.setEnabled(!recognizing && !saving && pendingRecognition != null);
        identifyButton.setText(recognizing
                ? R.string.object_identifying : R.string.object_identify);
        saveButton.setText(saving
                ? R.string.object_saving : R.string.object_save_action);
        identifyButton.setAlpha(identifyButton.isEnabled() ? 1f : 0.55f);
        nameButton.setAlpha(nameButton.isEnabled() ? 1f : 0.55f);
        saveButton.setAlpha(saveButton.isEnabled() ? 1f : 0.55f);
    }

    private static void recycle(@Nullable Bitmap bitmap) {
        if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
    }

    private void refreshRecords() {
        List<ObjectRecord> records = database.queryRecords();
        allRecords.clear();
        allRecords.addAll(records);

        Set<Long> validIds = new LinkedHashSet<>();
        for (ObjectRecord record : records) validIds.add(record.id);
        selectedRecordIds.retainAll(validIds);

        visibleRecords.clear();
        for (ObjectRecord record : records) {
            if (categoryFilter == null || TextUtils.equals(categoryFilter, record.category)) {
                visibleRecords.add(record);
            }
        }
        if (!newestFirst) Collections.reverse(visibleRecords);

        adapter.submit(visibleRecords);
        adapter.setSelectionState(selectionMode, selectedRecordIds);
        emptyView.setVisibility(visibleRecords.isEmpty() ? View.VISIBLE : View.GONE);
        recordsSubtitleView.setText(getString(
                R.string.object_records_subtitle_state,
                visibleRecords.size(),
                categoryFilter == null ? getString(R.string.object_filter_all) : categoryFilter,
                getString(newestFirst
                        ? R.string.object_mode_newest : R.string.object_mode_oldest)));
        updateModeButton();
    }

    private void updateModeButton() {
        modeButton.setText(selectionMode
                ? getString(R.string.object_mode_selected, selectedRecordIds.size())
                : getString(R.string.object_mode));
    }

    @Override
    public void onPreview(@NonNull ObjectRecord record) {
        File file = new File(record.imagePath);
        if (!file.isFile()) {
            Toast.makeText(this, R.string.object_image_missing, Toast.LENGTH_LONG).show();
            return;
        }
        int maxWidth = Math.max(640, getResources().getDisplayMetrics().widthPixels * 2);
        int maxHeight = Math.max(960, getResources().getDisplayMetrics().heightPixels * 2);
        Bitmap bitmap = loadPreviewBitmap(file.getAbsolutePath(), maxWidth, maxHeight);
        if (bitmap == null) {
            Toast.makeText(this, R.string.object_image_missing, Toast.LENGTH_LONG).show();
            return;
        }
        int padding = Math.round(12f * getResources().getDisplayMetrics().density);
        ImageView image = new ImageView(this);
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setPadding(padding, padding, padding, padding);
        image.setImageBitmap(bitmap);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.object_preview_title, record.name))
                .setView(image)
                .setPositiveButton(R.string.cancel, null)
                .create();
        dialog.setOnDismissListener(ignored -> {
            image.setImageDrawable(null);
            recycle(bitmap);
        });
        dialog.show();
    }

    @Nullable
    private static Bitmap loadPreviewBitmap(
            @NonNull String path, int maxWidth, int maxHeight) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int sample = 1;
        while (bounds.outWidth / sample > maxWidth
                || bounds.outHeight / sample > maxHeight) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = Math.max(1, sample);
        return BitmapFactory.decodeFile(path, options);
    }

    @Override
    public void onEditInfo(@NonNull ObjectRecord record) {
        CharSequence[] actions = {
                getString(R.string.object_rename),
                getString(R.string.object_category),
                getString(R.string.object_share),
                getString(R.string.object_delete)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.object_edit_record_title)
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) onRename(record);
                    else if (which == 1) onCategory(record);
                    else if (which == 2) onShare(record);
                    else if (which == 3) onDelete(record);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    @Override
    public void onSelectionChanged(@NonNull ObjectRecord record, boolean selected) {
        if (selected) {
            selectionMode = true;
            selectedRecordIds.add(record.id);
        } else {
            selectedRecordIds.remove(record.id);
        }
        adapter.setSelectionState(selectionMode, selectedRecordIds);
        updateModeButton();
    }

    @Override
    public void onSelectionModeRequested(@NonNull ObjectRecord record) {
        selectionMode = true;
        selectedRecordIds.add(record.id);
        adapter.setSelectionState(true, selectedRecordIds);
        updateModeButton();
    }

    private void showModeMenu() {
        PopupMenu popup = new PopupMenu(this, modeButton);
        Menu menu = popup.getMenu();
        menu.add(1, MODE_SHOW_ALL, 0, R.string.object_mode_show_all)
                .setCheckable(true)
                .setChecked(categoryFilter == null);

        Map<Integer, String> categoriesById = new HashMap<>();
        SubMenu categoryMenu = menu.addSubMenu(2, Menu.NONE, 1,
                R.string.object_mode_category);
        List<String> categories = database.queryCategories();
        for (int index = 0; index < categories.size(); index++) {
            int itemId = MODE_CATEGORY_BASE + index;
            String category = categories.get(index);
            categoriesById.put(itemId, category);
            categoryMenu.add(3, itemId, index, category)
                    .setCheckable(true)
                    .setChecked(TextUtils.equals(categoryFilter, category));
        }
        categoryMenu.setGroupCheckable(3, true, true);

        SubMenu timeMenu = menu.addSubMenu(4, Menu.NONE, 2, R.string.object_mode_time);
        timeMenu.add(5, MODE_TIME_NEWEST, 0, R.string.object_mode_newest)
                .setCheckable(true).setChecked(newestFirst);
        timeMenu.add(5, MODE_TIME_OLDEST, 1, R.string.object_mode_oldest)
                .setCheckable(true).setChecked(!newestFirst);
        timeMenu.setGroupCheckable(5, true, true);

        menu.add(6, MODE_ENTER_SELECTION, 3, R.string.object_mode_enter_multi)
                .setEnabled(!selectionMode);
        menu.add(6, MODE_SELECT_VISIBLE, 4, R.string.object_mode_select_visible)
                .setEnabled(!visibleRecords.isEmpty());
        menu.add(6, MODE_BATCH_SHARE, 5,
                        getString(R.string.object_mode_batch_share, selectedRecordIds.size()))
                .setEnabled(!selectedRecordIds.isEmpty());
        menu.add(6, MODE_BATCH_DELETE, 6,
                        getString(R.string.object_mode_batch_delete, selectedRecordIds.size()))
                .setEnabled(!selectedRecordIds.isEmpty());
        menu.add(6, MODE_CLEAR_SELECTION, 7, R.string.object_mode_clear_selection)
                .setEnabled(!selectedRecordIds.isEmpty());
        menu.add(6, MODE_EXIT_SELECTION, 8, R.string.object_mode_exit_multi)
                .setEnabled(selectionMode);

        popup.setOnMenuItemClickListener(item ->
                handleModeMenuItem(item, categoriesById));
        popup.show();
    }

    private boolean handleModeMenuItem(
            @NonNull MenuItem item, @NonNull Map<Integer, String> categoriesById) {
        int itemId = item.getItemId();
        if (itemId == MODE_SHOW_ALL) {
            categoryFilter = null;
            refreshRecords();
            return true;
        }
        if (categoriesById.containsKey(itemId)) {
            categoryFilter = categoriesById.get(itemId);
            refreshRecords();
            return true;
        }
        if (itemId == MODE_TIME_NEWEST || itemId == MODE_TIME_OLDEST) {
            newestFirst = itemId == MODE_TIME_NEWEST;
            refreshRecords();
            return true;
        }
        if (itemId == MODE_ENTER_SELECTION) {
            selectionMode = true;
            adapter.setSelectionState(true, selectedRecordIds);
            updateModeButton();
            Toast.makeText(this, R.string.object_selection_enabled, Toast.LENGTH_SHORT).show();
            return true;
        }
        if (itemId == MODE_SELECT_VISIBLE) {
            selectionMode = true;
            for (ObjectRecord record : visibleRecords) selectedRecordIds.add(record.id);
            adapter.setSelectionState(true, selectedRecordIds);
            updateModeButton();
            return true;
        }
        if (itemId == MODE_BATCH_SHARE) {
            shareSelectedRecords();
            return true;
        }
        if (itemId == MODE_BATCH_DELETE) {
            confirmDeleteSelectedRecords();
            return true;
        }
        if (itemId == MODE_CLEAR_SELECTION) {
            selectedRecordIds.clear();
            adapter.setSelectionState(selectionMode, selectedRecordIds);
            updateModeButton();
            return true;
        }
        if (itemId == MODE_EXIT_SELECTION) {
            selectionMode = false;
            selectedRecordIds.clear();
            adapter.setSelectionState(false, selectedRecordIds);
            updateModeButton();
            return true;
        }
        return false;
    }

    private void shareSelectedRecords() {
        List<ObjectRecord> selected = getSelectedRecords();
        ArrayList<Uri> uris = new ArrayList<>();
        StringBuilder details = new StringBuilder();
        ClipData clipData = null;
        for (ObjectRecord record : selected) {
            File file = new File(record.imagePath);
            if (!file.isFile()) continue;
            Uri uri = FileProvider.getUriForFile(
                    this, getPackageName() + ".files", file);
            uris.add(uri);
            if (clipData == null) clipData = ClipData.newRawUri(record.name, uri);
            else clipData.addItem(new ClipData.Item(uri));
            if (details.length() > 0) details.append('\n');
            details.append(record.name).append(" · ").append(record.category);
        }
        if (uris.isEmpty()) {
            Toast.makeText(this, R.string.object_image_missing, Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_SEND_MULTIPLE);
        intent.setType("image/jpeg");
        intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        intent.putExtra(Intent.EXTRA_TEXT, details.toString());
        intent.setClipData(clipData);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(intent,
                getString(R.string.object_batch_share_title)));
    }

    private void confirmDeleteSelectedRecords() {
        List<ObjectRecord> selected = getSelectedRecords();
        if (selected.isEmpty()) {
            Toast.makeText(this, R.string.object_selection_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.object_batch_delete_title)
                .setMessage(getString(R.string.object_batch_delete_confirm, selected.size()))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.object_delete, (dialog, which) -> {
                    int deleted = 0;
                    for (ObjectRecord record : selected) {
                        if (deleteRecordAndImage(record)) deleted++;
                    }
                    selectionMode = false;
                    selectedRecordIds.clear();
                    refreshRecords();
                    Toast.makeText(this,
                            getString(R.string.object_batch_deleted, deleted),
                            Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    @NonNull
    private List<ObjectRecord> getSelectedRecords() {
        List<ObjectRecord> selected = new ArrayList<>();
        for (ObjectRecord record : allRecords) {
            if (selectedRecordIds.contains(record.id)) selected.add(record);
        }
        return selected;
    }

    private boolean deleteRecordAndImage(@NonNull ObjectRecord record) {
        String imagePath = database.deleteRecord(record.id);
        if (imagePath == null) return false;
        File file = new File(imagePath);
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        return true;
    }

    @Override
    public void onRename(@NonNull ObjectRecord record) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(record.name);
        input.setSelectAllOnFocus(true);
        input.setHint(R.string.object_rename_hint);
        input.setPadding(48, 0, 48, 0);
        new AlertDialog.Builder(this)
                .setTitle(R.string.object_rename_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, R.string.object_name_empty, Toast.LENGTH_SHORT).show();
                    } else {
                        database.renameRecord(record.id, name);
                        refreshRecords();
                        Toast.makeText(this, R.string.object_record_updated,
                                Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    @Override
    public void onCategory(@NonNull ObjectRecord record) {
        List<String> categories = new ArrayList<>(database.queryCategories());
        categories.add(getString(R.string.object_category_add));
        new AlertDialog.Builder(this)
                .setTitle(R.string.object_category_title)
                .setItems(categories.toArray(new String[0]), (dialog, which) -> {
                    if (which == categories.size() - 1) showAddCategory(record);
                    else {
                        database.updateCategory(record.id, categories.get(which));
                        refreshRecords();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showAddCategory(@NonNull ObjectRecord record) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.object_category_add_hint);
        input.setPadding(48, 0, 48, 0);
        new AlertDialog.Builder(this)
                .setTitle(R.string.object_category_add_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    String category = input.getText().toString().trim();
                    if (category.isEmpty()) {
                        Toast.makeText(this, R.string.object_category_empty,
                                Toast.LENGTH_SHORT).show();
                    } else if (!database.addCategory(category)) {
                        Toast.makeText(this, R.string.object_category_exists,
                                Toast.LENGTH_SHORT).show();
                    } else {
                        database.updateCategory(record.id, category);
                        refreshRecords();
                    }
                }).show();
    }

    @Override
    public void onShare(@NonNull ObjectRecord record) {
        File file = new File(record.imagePath);
        if (!file.isFile()) {
            Toast.makeText(this, R.string.object_image_missing, Toast.LENGTH_LONG).show();
            return;
        }
        Uri uri = FileProvider.getUriForFile(
                this, getPackageName() + ".files", file);
        String time = new SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(record.registeredAt));
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("image/jpeg");
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.putExtra(Intent.EXTRA_TEXT, getString(
                R.string.object_share_text, record.name, record.category, time));
        intent.setClipData(ClipData.newRawUri(record.name, uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(intent, getString(R.string.object_share_title)));
    }

    @Override
    public void onDelete(@NonNull ObjectRecord record) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.object_delete_title)
                .setMessage(getString(R.string.object_delete_confirm, record.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.object_delete, (dialog, which) -> {
                    String imagePath = database.deleteRecord(record.id);
                    if (imagePath != null) {
                        File file = new File(imagePath);
                        if (file.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            file.delete();
                        }
                    }
                    refreshRecords();
                }).show();
    }

    @Nullable
    private static DetectedObject selectPrimary(
            @NonNull List<DetectedObject> objects,
            int width,
            int height) {
        DetectedObject best = null;
        float bestScore = -1f;
        float cx = width / 2f;
        float cy = height / 2f;
        for (DetectedObject object : objects) {
            Rect box = object.getBoundingBox();
            float area = box.width() * (float) box.height();
            float dx = (box.exactCenterX() - cx) / Math.max(1f, width);
            float dy = (box.exactCenterY() - cy) / Math.max(1f, height);
            float centerWeight = Math.max(0.35f, 1f - (float) Math.sqrt(dx * dx + dy * dy));
            float score = area * centerWeight;
            if (score > bestScore) {
                bestScore = score;
                best = object;
            }
        }
        return best;
    }

    @NonNull
    private static Bitmap cropForLabeling(
            @NonNull Bitmap source,
            @Nullable DetectedObject object) {
        if (object == null) return source;
        Rect box = object.getBoundingBox();
        int paddingX = Math.max(4, box.width() / 12);
        int paddingY = Math.max(4, box.height() / 12);
        int left = Math.max(0, box.left - paddingX);
        int top = Math.max(0, box.top - paddingY);
        int right = Math.min(source.getWidth(), box.right + paddingX);
        int bottom = Math.min(source.getHeight(), box.bottom + paddingY);
        if (right - left < 16 || bottom - top < 16) return source;
        return Bitmap.createBitmap(source, left, top, right - left, bottom - top);
    }

    private static String bestRawLabel(
            @NonNull List<ImageLabel> labels,
            @Nullable DetectedObject object) {
        if (!labels.isEmpty() && labels.get(0).getConfidence() >= 0.35f) {
            return labels.get(0).getText();
        }
        if (object != null && !object.getLabels().isEmpty()) {
            return object.getLabels().get(0).getText();
        }
        return labels.isEmpty() ? "" : labels.get(0).getText();
    }

    private static float bestConfidence(
            @NonNull List<ImageLabel> labels,
            @Nullable DetectedObject object) {
        if (!labels.isEmpty()) return labels.get(0).getConfidence();
        if (object != null && !object.getLabels().isEmpty()) {
            return object.getLabels().get(0).getConfidence();
        }
        return 0f;
    }

    @NonNull
    private static String labelsSummary(
            @NonNull List<ImageLabel> labels,
            @Nullable DetectedObject object) {
        StringBuilder builder = new StringBuilder();
        int count = Math.min(5, labels.size());
        for (int index = 0; index < count; index++) {
            ImageLabel label = labels.get(index);
            if (builder.length() > 0) builder.append("; ");
            builder.append(label.getText()).append(':')
                    .append(Math.round(label.getConfidence() * 100f)).append('%');
        }
        if (object != null && !object.getLabels().isEmpty()) {
            if (builder.length() > 0) builder.append("; ");
            builder.append("object=").append(object.getLabels().get(0).getText());
        }
        return builder.toString();
    }

    private static String readableError(Throwable error) {
        return TextUtils.isEmpty(error.getMessage())
                ? error.getClass().getSimpleName() : error.getMessage();
    }

    private static String readableNetworkError(Throwable error) {
        if (error instanceof UnknownHostException) return "网络不可用";
        if (error instanceof SocketTimeoutException) return "连接超时";
        String message = readableError(error);
        if (message.contains("Unable to resolve host")) return "网络不可用";
        return message;
    }

    private static final class ImageSignature {
        final long differenceHash;
        final float[] histogram;

        ImageSignature(long differenceHash, @NonNull float[] histogram) {
            this.differenceHash = differenceHash;
            this.histogram = histogram;
        }
    }

    private static final class ImageMatchResult {
        @Nullable final ObjectRecord record;
        final float score;
        final int compared;

        ImageMatchResult(@Nullable ObjectRecord record, float score, int compared) {
            this.record = record;
            this.score = score;
            this.compared = compared;
        }
    }

    private static final class PendingRecognition {
        final Bitmap bitmap;
        final String name;
        final String category;
        final String labels;
        final float confidence;

        PendingRecognition(
                @NonNull Bitmap bitmap,
                @NonNull String name,
                @NonNull String category,
                @NonNull String labels,
                float confidence) {
            this.bitmap = bitmap;
            this.name = name;
            this.category = category;
            this.labels = labels;
            this.confidence = confidence;
        }
    }

    @Override
    protected void onDestroy() {
        if (cameraProvider != null) cameraProvider.unbindAll();
        if (objectDetector != null) objectDetector.close();
        if (imageLabeler != null) imageLabeler.close();
        if (!saving && pendingRecognition != null) recycle(pendingRecognition.bitmap);
        if (database != null) database.close();
        ioExecutor.shutdown();
        super.onDestroy();
    }
}
