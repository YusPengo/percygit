package com.percy.typhoto;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@androidx.annotation.OptIn(markerClass = androidx.camera.core.ExperimentalGetImage.class)
public final class BarcodeScannerActivity extends AppCompatActivity {
    public static final String EXTRA_FILE_ID = "scan_file_id";
    public static final String EXTRA_RETURN_ONLY = "return_only";
    public static final String RESULT_CONTENT = "scan_result_content";
    private static final String PREFS = "ty_scan_settings";
    private static final String PREF_SOUND = "sound";
    private static final String PREF_VIBRATE = "vibrate";
    private static final String PREF_CONFIRM = "confirm";
    private static final String PREF_AUTO_COUNT = "auto_count";
    private static final String PREF_DELAY = "repeat_delay";

    private ScanDatabase database;
    private ScanRecordFile file;
    private long fileId;
    private boolean returnOnly;
    private PreviewView previewView;
    private ScanEntryAdapter adapter;
    private TextView summary;
    private TextView empty;
    private TextView popupButton;
    private SwitchCompat autoCountSwitch;
    private final ExecutorService cameraExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean processing = new AtomicBoolean(false);
    private final AtomicBoolean ocrNextFrame = new AtomicBoolean(false);
    private final Map<String, Long> lastSeen = new HashMap<>();
    private final StringBuilder hardwareInput = new StringBuilder();
    private BarcodeScanner barcodeScanner;
    private TextRecognizer textRecognizer;
    private ToneGenerator toneGenerator;
    private SharedPreferences preferences;
    private Camera camera;
    private boolean torchEnabled;

    private final ActivityResultLauncher<String> cameraPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) startCamera();
                else showPermissionError();
            });
    private final ActivityResultLauncher<String[]> batchPicker = registerForActivityResult(
            new ActivityResultContracts.OpenMultipleDocuments(), uris -> processImportedImages(uris));
    private final ActivityResultLauncher<String> albumPicker = registerForActivityResult(
            new ActivityResultContracts.GetContent(), uri -> {
                List<Uri> uris = new ArrayList<>();
                if (uri != null) uris.add(uri);
                processImportedImages(uris);
            });

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_barcode_scanner);
        UiInsets.applySafeDrawing(findViewById(R.id.barcode_scanner_root));
        fileId = getIntent().getLongExtra(EXTRA_FILE_ID, -1);
        returnOnly = getIntent().getBooleanExtra(EXTRA_RETURN_ONLY, false);
        database = new ScanDatabase(this);
        file = database.getFile(fileId);
        if (file == null) { finish(); return; }
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        barcodeScanner = BarcodeScanning.getClient();
        textRecognizer = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
        toneGenerator = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75);
        previewView = findViewById(R.id.scanner_preview);
        summary = findViewById(R.id.scanner_summary);
        empty = findViewById(R.id.scanner_empty);
        popupButton = findViewById(R.id.scanner_popup);
        autoCountSwitch = findViewById(R.id.scanner_auto_count);
        ((TextView) findViewById(R.id.scanner_title)).setText(file.name);
        RecyclerView list = findViewById(R.id.scanner_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ScanEntryAdapter(file.type == ScanRecordFile.TYPE_WEIGHT, entry -> {
            Intent intent = new Intent(this, ScanDetailActivity.class);
            intent.putExtra(ScanDetailActivity.EXTRA_ENTRY_ID, entry.id);
            startActivity(intent);
        });
        list.setAdapter(adapter);
        findViewById(R.id.scanner_back).setOnClickListener(view -> finish());
        findViewById(R.id.scanner_manual).setOnClickListener(view -> showManualInput());
        findViewById(R.id.scanner_ocr).setOnClickListener(view -> requestOcr());
        findViewById(R.id.scanner_batch).setOnClickListener(view -> batchPicker.launch(new String[]{"image/*"}));
        findViewById(R.id.scanner_album).setOnClickListener(view -> albumPicker.launch("image/*"));
        popupButton.setOnClickListener(view -> togglePopup());
        findViewById(R.id.scanner_torch).setOnClickListener(view -> toggleTorch());
        findViewById(R.id.scanner_settings).setOnClickListener(view -> showSettings());
        findViewById(R.id.scanner_blocklist).setOnClickListener(view -> showBlocklist());
        autoCountSwitch.setChecked(preferences.getBoolean(PREF_AUTO_COUNT, true));
        autoCountSwitch.setOnCheckedChangeListener((button, checked) ->
                preferences.edit().putBoolean(PREF_AUTO_COUNT, checked).apply());
        updatePopupState();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera();
        else cameraPermission.launch(Manifest.permission.CAMERA);
    }

    @Override protected void onResume() { super.onResume(); refresh(); }

    @Override protected void onDestroy() {
        cameraExecutor.shutdown();
        if (barcodeScanner != null) barcodeScanner.close();
        if (textRecognizer != null) textRecognizer.close();
        if (toneGenerator != null) toneGenerator.release();
        database.close();
        super.onDestroy();
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());
                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
                analysis.setAnalyzer(cameraExecutor, this::analyzeFrame);
                provider.unbindAll();
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);
            } catch (Exception error) {
                runOnUiThread(() -> Toast.makeText(this, R.string.camera_unavailable, Toast.LENGTH_LONG).show());
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void analyzeFrame(@NonNull ImageProxy imageProxy) {
        if (!processing.compareAndSet(false, true) || imageProxy.getImage() == null) {
            imageProxy.close();
            return;
        }
        InputImage image = InputImage.fromMediaImage(imageProxy.getImage(), imageProxy.getImageInfo().getRotationDegrees());
        if (ocrNextFrame.compareAndSet(true, false)) {
            textRecognizer.process(image).addOnSuccessListener(text -> {
                String value = text.getText() == null ? "" : text.getText().trim();
                runOnUiThread(() -> showOcrResult(value));
            }).addOnFailureListener(error -> runOnUiThread(() -> Toast.makeText(this, R.string.scan_no_result, Toast.LENGTH_SHORT).show()))
                    .addOnCompleteListener(task -> { processing.set(false); imageProxy.close(); });
            return;
        }
        barcodeScanner.process(image).addOnSuccessListener(this::handleBarcodes)
                .addOnCompleteListener(task -> { processing.set(false); imageProxy.close(); });
    }

    private void handleBarcodes(List<Barcode> barcodes) {
        for (Barcode barcode : barcodes) {
            String content = barcode.getRawValue();
            if (content != null && !content.trim().isEmpty()) {
                String format = formatName(barcode.getFormat());
                runOnUiThread(() -> acceptDetected(content.trim(), format, false));
            }
        }
    }

    private void acceptDetected(String content, String format, boolean imported) {
        if (database.isBlocked(content)) {
            Toast.makeText(this, R.string.scan_blocked, Toast.LENGTH_SHORT).show();
            return;
        }
        long now = System.currentTimeMillis();
        long delay = preferences.getLong(PREF_DELAY, 1500L);
        Long previous = lastSeen.get(content);
        if (!imported && previous != null && now - previous < delay) return;
        lastSeen.put(content, now);
        if (returnOnly) {
            Intent result = new Intent();
            result.putExtra(RESULT_CONTENT, content);
            setResult(RESULT_OK, result);
            finish();
            return;
        }
        if (!imported && preferences.getBoolean(PREF_CONFIRM, false)) {
            EditText input = new EditText(this);
            input.setText(content); input.setSelectAllOnFocus(true); input.setPadding(48, 0, 48, 0);
            new AlertDialog.Builder(this).setTitle(R.string.scan_confirm_title).setView(input)
                    .setPositiveButton(R.string.scan_add, (dialog, which) -> addRecord(input.getText().toString(), format))
                    .setNegativeButton(R.string.cancel, null).show();
        } else addRecord(content, format);
    }

    private void addRecord(String content, String format) {
        ScanEntry entry = database.addScan(fileId, content, format, autoCountSwitch.isChecked());
        if (entry == null) return;
        feedback();
        Toast.makeText(this, getString(R.string.scan_detected, content), Toast.LENGTH_SHORT).show();
        refresh();
    }

    private void refresh() {
        if (file == null) return;
        file = database.getFile(fileId);
        List<ScanEntry> entries = database.queryEntries(fileId, true);
        adapter.submit(entries);
        empty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
        summary.setText(file.type == ScanRecordFile.TYPE_WEIGHT
                ? getString(R.string.scan_weight_summary, file.barcodeCount, file.totalQuantity, file.totalWeight)
                : getString(R.string.scan_count_summary, file.barcodeCount, file.totalQuantity));
    }

    private void showManualInput() {
        EditText input = new EditText(this);
        input.setSingleLine(true); input.setHint(R.string.scan_manual_hint); input.setPadding(48, 0, 48, 0);
        new AlertDialog.Builder(this).setTitle(R.string.scan_manual_title).setView(input)
                .setPositiveButton(R.string.scan_add, (dialog, which) -> acceptDetected(input.getText().toString().trim(), "MANUAL", true))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void requestOcr() {
        ocrNextFrame.set(true);
        Toast.makeText(this, R.string.scan_ocr_wait, Toast.LENGTH_SHORT).show();
    }

    private void showOcrResult(String value) {
        if (value.isEmpty()) { Toast.makeText(this, R.string.scan_no_result, Toast.LENGTH_SHORT).show(); return; }
        EditText input = new EditText(this); input.setText(value); input.setMinLines(3); input.setGravity(android.view.Gravity.TOP); input.setPadding(48, 24, 48, 24);
        new AlertDialog.Builder(this).setTitle(R.string.scan_ocr_result).setView(input)
                .setPositiveButton(R.string.scan_add, (dialog, which) -> acceptDetected(input.getText().toString().trim(), "OCR", true))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void processImportedImages(List<Uri> uris) {
        if (uris == null || uris.isEmpty()) return;
        processImportedAt(new ArrayList<>(uris), 0, 0, 0);
    }

    private void processImportedAt(List<Uri> uris, int index, int success, int failed) {
        if (index >= uris.size()) {
            Toast.makeText(this, getString(R.string.scan_import_summary, success, failed), Toast.LENGTH_LONG).show();
            refresh();
            return;
        }
        try {
            InputImage image = InputImage.fromFilePath(this, uris.get(index));
            barcodeScanner.process(image).addOnSuccessListener(barcodes -> {
                Set<String> unique = new HashSet<>();
                int added = 0;
                for (Barcode barcode : barcodes) {
                    String raw = barcode.getRawValue();
                    if (raw != null && unique.add(raw)) { acceptDetected(raw, formatName(barcode.getFormat()), true); added++; }
                }
                processImportedAt(uris, index + 1, success + added, added == 0 ? failed + 1 : failed);
            }).addOnFailureListener(error -> processImportedAt(uris, index + 1, success, failed + 1));
        } catch (Exception error) {
            processImportedAt(uris, index + 1, success, failed + 1);
        }
    }

    private void togglePopup() {
        boolean enabled = !preferences.getBoolean(PREF_CONFIRM, false);
        preferences.edit().putBoolean(PREF_CONFIRM, enabled).apply();
        updatePopupState();
    }

    private void updatePopupState() {
        boolean enabled = preferences.getBoolean(PREF_CONFIRM, false);
        popupButton.setAlpha(enabled ? 1f : .62f);
        popupButton.setSelected(enabled);
    }

    private void toggleTorch() {
        if (camera == null || !camera.getCameraInfo().hasFlashUnit()) {
            Toast.makeText(this, "当前相机没有可用闪光灯", Toast.LENGTH_SHORT).show(); return;
        }
        torchEnabled = !torchEnabled;
        camera.getCameraControl().enableTorch(torchEnabled);
    }

    private void showSettings() {
        String[] labels = {getString(R.string.scan_setting_sound), getString(R.string.scan_setting_vibrate),
                getString(R.string.scan_setting_confirm), getString(R.string.scan_setting_auto_count)};
        boolean[] checked = {preferences.getBoolean(PREF_SOUND, true), preferences.getBoolean(PREF_VIBRATE, true),
                preferences.getBoolean(PREF_CONFIRM, false), preferences.getBoolean(PREF_AUTO_COUNT, true)};
        new AlertDialog.Builder(this).setTitle(R.string.scan_settings).setMultiChoiceItems(labels, checked,
                (dialog, which, value) -> checked[which] = value)
                .setPositiveButton(R.string.confirm, (dialog, which) -> {
                    preferences.edit().putBoolean(PREF_SOUND, checked[0]).putBoolean(PREF_VIBRATE, checked[1])
                            .putBoolean(PREF_CONFIRM, checked[2]).putBoolean(PREF_AUTO_COUNT, checked[3]).apply();
                    autoCountSwitch.setChecked(checked[3]); updatePopupState(); showDelayDialog();
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void showDelayDialog() {
        EditText input = new EditText(this); input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(preferences.getLong(PREF_DELAY, 1500L))); input.setPadding(48, 0, 48, 0);
        new AlertDialog.Builder(this).setTitle(R.string.scan_setting_delay).setView(input)
                .setPositiveButton(R.string.confirm, (dialog, which) -> {
                    try { preferences.edit().putLong(PREF_DELAY, Math.max(300, Long.parseLong(input.getText().toString()))).apply(); }
                    catch (NumberFormatException ignored) { }
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void showBlocklist() {
        List<String> blocked = database.queryBlocked();
        String[] items = blocked.isEmpty() ? new String[]{getString(R.string.scan_block_empty)} : blocked.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle(R.string.scan_blocklist).setItems(items, (dialog, which) -> {
            if (!blocked.isEmpty()) new AlertDialog.Builder(this).setMessage("从拦截名单移除：\n" + blocked.get(which))
                    .setPositiveButton(R.string.confirm, (d, w) -> database.removeBlocked(blocked.get(which))).setNegativeButton(R.string.cancel, null).show();
        }).setPositiveButton(R.string.scan_block_add, (dialog, which) -> showAddBlocked()).setNegativeButton(R.string.cancel, null).show();
    }

    private void showAddBlocked() {
        EditText input = new EditText(this); input.setSingleLine(true); input.setPadding(48, 0, 48, 0);
        new AlertDialog.Builder(this).setTitle(R.string.scan_block_add).setView(input)
                .setPositiveButton(R.string.scan_add, (dialog, which) -> database.addBlocked(input.getText().toString().trim()))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void feedback() {
        if (preferences.getBoolean(PREF_SOUND, true) && toneGenerator != null)
            toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 100);
        if (preferences.getBoolean(PREF_VIBRATE, true)) {
            Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) vibrator.vibrate(VibrationEffect.createOneShot(70, 100));
        }
    }

    private void showPermissionError() {
        new AlertDialog.Builder(this).setTitle(R.string.camera_permission_title).setMessage(R.string.permission_settings_message)
                .setPositiveButton(R.string.open_settings, (dialog, which) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())))).setNegativeButton(R.string.cancel, (dialog, which) -> finish()).show();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_ENTER && hardwareInput.length() > 0) {
                String value = hardwareInput.toString(); hardwareInput.setLength(0); acceptDetected(value, "SCANNER", true); return true;
            }
            int unicode = event.getUnicodeChar();
            if (unicode >= 32 && unicode != 127 && !hasWindowFocusForTextInput()) { hardwareInput.append((char) unicode); return true; }
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean hasWindowFocusForTextInput() {
        View focused = getCurrentFocus();
        return focused instanceof EditText;
    }

    private static String formatName(int format) {
        switch (format) {
            case Barcode.FORMAT_QR_CODE: return "QRCode";
            case Barcode.FORMAT_CODE_128: return "Code128";
            case Barcode.FORMAT_CODE_39: return "Code39";
            case Barcode.FORMAT_CODE_93: return "Code93";
            case Barcode.FORMAT_CODABAR: return "Codabar";
            case Barcode.FORMAT_EAN_13: return "EAN-13";
            case Barcode.FORMAT_EAN_8: return "EAN-8";
            case Barcode.FORMAT_UPC_A: return "UPC-A";
            case Barcode.FORMAT_UPC_E: return "UPC-E";
            case Barcode.FORMAT_ITF: return "ITF";
            case Barcode.FORMAT_PDF417: return "PDF417";
            case Barcode.FORMAT_DATA_MATRIX: return "DataMatrix";
            case Barcode.FORMAT_AZTEC: return "Aztec";
            default: return "UNKNOWN";
        }
    }
}
