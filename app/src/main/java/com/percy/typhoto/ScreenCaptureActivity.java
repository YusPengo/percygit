package com.percy.typhoto;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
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
import androidx.core.content.ContextCompat;
import androidx.media3.common.util.UnstableApi;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 录屏截图管理页；首次进入会请求系统授权并转到悬浮控制模式。 */
public final class ScreenCaptureActivity extends AppCompatActivity {
    public static final String EXTRA_FROM_OVERLAY = "from_overlay";
    public static final String EXTRA_SHARE_LATEST = "share_latest";
    public static final String EXTRA_REQUEST_RECORDING = "request_recording";

    private static final int MENU_ALL = 1;
    private static final int MENU_SCREENSHOT = 2;
    private static final int MENU_RECORDING = 3;
    private static final int MENU_NEWEST = 4;
    private static final int MENU_SHARE_LATEST = 5;
    private static final int MENU_ENTER_SELECTION = 6;
    private static final int MENU_SELECT_ALL = 7;
    private static final int MENU_BATCH_SHARE = 8;
    private static final int MENU_EXIT_SELECTION = 9;
    private static final int MENU_DELETE = 10;
    private static final int MENU_BATCH_DELETE = 11;

    private TextView statusView;
    private TextView emptyView;
    private AppCompatButton recordButton;
    private AppCompatButton modeButton;
    private CameraRecentRecordAdapter adapter;
    private EditorDialog activeEditor;
    private ExecutorService executor;
    private String pendingCaptureAction = "";
    private FileRecordEntry pendingSingleSave;
    private final List<FileRecordEntry> pendingBatchSave = new ArrayList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private long pendingVideoEditId = -1L;
    private boolean receiverRegistered;
    private boolean autoStartHandled;
    private boolean shareLatestWhenReady;
    private boolean captureInternalAudio;
    private boolean captureMicrophoneAudio;

    private ActivityResultLauncher<String> notificationPermissionLauncher;
    private ActivityResultLauncher<String> audioPermissionLauncher;
    private ActivityResultLauncher<Intent> overlayPermissionLauncher;
    private ActivityResultLauncher<Intent> projectionLauncher;
    private ActivityResultLauncher<Intent> singleSaveLauncher;
    private ActivityResultLauncher<Uri> batchDirectoryLauncher;
    private ActivityResultLauncher<Intent> videoEditorLauncher;

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null
                    || !ScreenCaptureService.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                return;
            }
            String message = intent.getStringExtra(ScreenCaptureService.EXTRA_MESSAGE);
            if (!TextUtils.isEmpty(message)) {
                statusView.setText(message);
            }
            updateSessionUi();
            refreshRecords();
        }
    };

    @Override
    @UnstableApi
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_screen_capture);
        UiInsets.applySafeDrawing(findViewById(R.id.screen_capture_root));

        statusView = findViewById(R.id.screen_capture_status);
        emptyView = findViewById(R.id.screen_capture_empty);
        recordButton = findViewById(R.id.button_screen_capture_record);
        modeButton = findViewById(R.id.button_screen_capture_mode);
        executor = Executors.newSingleThreadExecutor();

        RecyclerView recordsView = findViewById(R.id.screen_capture_records);
        adapter = new CameraRecentRecordAdapter(
                this,
                new CameraRecentRecordAdapter.Listener() {
                    @Override
                    public void onOpenRecord(@NonNull FileRecordEntry entry) {
                        startActivity(new Intent(
                                ScreenCaptureActivity.this,
                                FileRecordActivity.class));
                    }

                    @Override
                    public void onOpenEditor(@NonNull FileRecordEntry entry) {
                        openRecordEditor(entry);
                    }

                    @Override
                    public void onSelectionChanged(
                            boolean selectionMode,
                            int selectedCount) {
                        updateModeButton(selectionMode, selectedCount);
                    }
                },
                true);
        recordsView.setLayoutManager(new LinearLayoutManager(this));
        recordsView.setAdapter(adapter);

        notificationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> continueOverlayPermission());
        audioPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) {
                        startRecordingWithAudioSelection();
                    } else {
                        showAudioPermissionDeniedDialog();
                    }
                });
        overlayPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (Settings.canDrawOverlays(this)) {
                        requestProjectionPermission();
                    } else {
                        statusView.setText(R.string.screen_capture_overlay_permission);
                        Toast.makeText(
                                this,
                                R.string.screen_capture_overlay_permission,
                                Toast.LENGTH_LONG).show();
                    }
                });
        projectionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> handleProjectionResult(
                        result.getResultCode(),
                        result.getData()));
        singleSaveLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> handleSingleSaveResult(
                        result.getResultCode(),
                        result.getData()));
        batchDirectoryLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocumentTree(),
                this::saveSelectedRecordsToDirectory);
        videoEditorLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                this::handleVideoEditorResult);

        findViewById(R.id.button_screen_capture_back)
                .setOnClickListener(view -> returnToMainPage());
        findViewById(R.id.button_screen_capture_screenshot)
                .setOnClickListener(view -> ensureSessionAndHide(
                        ScreenCaptureService.ACTION_CAPTURE_SCREENSHOT));
        recordButton.setOnClickListener(view -> handleRecordButton());
        modeButton.setOnClickListener(view -> showModeMenu());
        findViewById(R.id.button_screen_capture_start_overlay)
                .setOnClickListener(view -> ensureSessionAndHide(""));

        handleIncomingIntent(getIntent());
        refreshRecords();
        updateSessionUi();

        boolean fromOverlay = getIntent().getBooleanExtra(EXTRA_FROM_OVERLAY, false);
        if (!fromOverlay && savedInstanceState == null) {
            findViewById(R.id.screen_capture_root).post(() -> {
                if (!autoStartHandled) {
                    autoStartHandled = true;
                    ensureSessionAndHide("");
                }
            });
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
        sendServiceAction(ScreenCaptureService.ACTION_HIDE_OVERLAY);
        refreshRecords();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                    this,
                    stateReceiver,
                    new IntentFilter(ScreenCaptureService.ACTION_STATE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            receiverRegistered = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        sendServiceAction(ScreenCaptureService.ACTION_HIDE_OVERLAY);
        updateSessionUi();
        refreshRecords();
    }

    @Override
    protected void onStop() {
        if (receiverRegistered) {
            unregisterReceiver(stateReceiver);
            receiverRegistered = false;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (adapter != null) {
            adapter.release();
        }
        if (executor != null) {
            executor.shutdownNow();
        }
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void handleIncomingIntent(@Nullable Intent intent) {
        if (intent == null) {
            return;
        }
        if (intent.getBooleanExtra(EXTRA_SHARE_LATEST, false)) {
            shareLatestWhenReady = true;
            intent.removeExtra(EXTRA_SHARE_LATEST);
        }
        if (intent.getBooleanExtra(EXTRA_REQUEST_RECORDING, false)) {
            intent.removeExtra(EXTRA_REQUEST_RECORDING);
            mainHandler.post(this::handleRecordButton);
        }
    }

    private void handleRecordButton() {
        if (ScreenCaptureService.isRecording()) {
            ensureSessionAndHide(ScreenCaptureService.ACTION_TOGGLE_RECORDING);
            return;
        }
        captureInternalAudio = false;
        captureMicrophoneAudio = false;
        new AlertDialog.Builder(this)
                .setTitle(R.string.screen_capture_audio_internal_title)
                .setMessage(R.string.screen_capture_audio_internal_message)
                .setNegativeButton(R.string.screen_capture_audio_no,
                        (dialog, which) -> showMicrophoneAudioDialog())
                .setPositiveButton(R.string.screen_capture_audio_yes,
                        (dialog, which) -> {
                            captureInternalAudio = true;
                            showMicrophoneAudioDialog();
                        })
                .setOnCancelListener(dialog -> updateSessionUi())
                .show();
    }

    private void showMicrophoneAudioDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.screen_capture_audio_microphone_title)
                .setMessage(R.string.screen_capture_audio_microphone_message)
                .setNegativeButton(R.string.screen_capture_audio_no,
                        (dialog, which) -> continueAfterAudioChoices())
                .setPositiveButton(R.string.screen_capture_audio_yes,
                        (dialog, which) -> {
                            captureMicrophoneAudio = true;
                            continueAfterAudioChoices();
                        })
                .setOnCancelListener(dialog -> updateSessionUi())
                .show();
    }

    private void continueAfterAudioChoices() {
        if ((captureInternalAudio || captureMicrophoneAudio)
                && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }
        startRecordingWithAudioSelection();
    }

    private void showAudioPermissionDeniedDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.screen_capture_audio_permission_title)
                .setMessage(R.string.screen_capture_audio_permission_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.screen_capture_audio_continue_silent,
                        (dialog, which) -> {
                            captureInternalAudio = false;
                            captureMicrophoneAudio = false;
                            startRecordingWithAudioSelection();
                        })
                .show();
    }

    private void startRecordingWithAudioSelection() {
        pendingCaptureAction = ScreenCaptureService.ACTION_TOGGLE_RECORDING;
        if (ScreenCaptureService.isSessionActive()) {
            showOverlayAndHide(ScreenCaptureService.ACTION_TOGGLE_RECORDING);
            return;
        }
        ensureSessionAndHide(ScreenCaptureService.ACTION_TOGGLE_RECORDING);
    }

    private void ensureSessionAndHide(@NonNull String action) {
        pendingCaptureAction = action;
        if (ScreenCaptureService.isSessionActive()) {
            showOverlayAndHide(action);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        continueOverlayPermission();
    }

    private void continueOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            statusView.setText(R.string.screen_capture_overlay_permission);
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            overlayPermissionLauncher.launch(intent);
            return;
        }
        requestProjectionPermission();
    }

    private void requestProjectionPermission() {
        MediaProjectionManager manager = (MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
        Intent request;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            request = manager.createScreenCaptureIntent(
                    MediaProjectionConfig.createConfigForDefaultDisplay());
        } else {
            request = manager.createScreenCaptureIntent();
        }
        statusView.setText(R.string.screen_capture_starting);
        projectionLauncher.launch(request);
    }

    private void handleProjectionResult(int resultCode, @Nullable Intent resultData) {
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            pendingCaptureAction = "";
            statusView.setText(R.string.screen_capture_projection_denied);
            return;
        }
        Intent service = new Intent(this, ScreenCaptureService.class);
        service.setAction(ScreenCaptureService.ACTION_START_SESSION);
        service.putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode);
        service.putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, resultData);
        service.putExtra(ScreenCaptureService.EXTRA_INITIAL_ACTION, pendingCaptureAction);
        service.putExtra(
                ScreenCaptureService.EXTRA_CAPTURE_INTERNAL_AUDIO,
                captureInternalAudio);
        service.putExtra(
                ScreenCaptureService.EXTRA_CAPTURE_MICROPHONE_AUDIO,
                captureMicrophoneAudio);
        ContextCompat.startForegroundService(this, service);
        pendingCaptureAction = "";
        statusView.setText(R.string.screen_capture_starting);
        findViewById(R.id.screen_capture_root).postDelayed(
                () -> moveTaskToBack(true),
                300L);
    }

    private void showOverlayAndHide(@NonNull String action) {
        sendServiceAction(ScreenCaptureService.ACTION_SHOW_OVERLAY);
        moveTaskToBack(true);
        if (!TextUtils.isEmpty(action)) {
            // Activity 退到后台后 View 可能脱离窗口并丢弃自身回调，改用主线程 Handler。
            mainHandler.postDelayed(
                    () -> sendServiceAction(
                            action,
                            captureInternalAudio,
                            captureMicrophoneAudio),
                    350L);
        }
    }

    private void sendServiceAction(@NonNull String action) {
        sendServiceAction(action, false, false);
    }

    private void sendServiceAction(
            @NonNull String action,
            boolean internalAudio,
            boolean microphoneAudio) {
        if (!ScreenCaptureService.isSessionActive()) {
            return;
        }
        Intent intent = new Intent(this, ScreenCaptureService.class);
        intent.setAction(action);
        intent.putExtra(ScreenCaptureService.EXTRA_CAPTURE_INTERNAL_AUDIO, internalAudio);
        intent.putExtra(ScreenCaptureService.EXTRA_CAPTURE_MICROPHONE_AUDIO, microphoneAudio);
        try {
            startService(intent);
        } catch (RuntimeException ignored) {
            // 服务尚未启动时隐藏操作无需报错。
        }
    }

    private void returnToMainPage() {
        sendServiceAction(ScreenCaptureService.ACTION_STOP_SESSION);
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private void updateSessionUi() {
        boolean active = ScreenCaptureService.isSessionActive();
        boolean recording = ScreenCaptureService.isRecording();
        boolean processing = ScreenCaptureService.isProcessing();
        recordButton.setText(recording
                ? R.string.screen_capture_stop_record
                : R.string.screen_capture_record);
        if (processing) {
            statusView.setText(R.string.screen_capture_processing_status);
        } else if (recording) {
            statusView.setText(R.string.screen_capture_recording_status);
        } else if (active) {
            statusView.setText(R.string.screen_capture_active);
        } else if (TextUtils.isEmpty(statusView.getText())) {
            statusView.setText(R.string.screen_capture_ready);
        }
    }

    private void refreshRecords() {
        if (executor == null || executor.isShutdown()) {
            return;
        }
        executor.execute(() -> {
            List<FileRecordEntry> records = ScreenCaptureStorage.list(this);
            List<RecordCategory> categories;
            try {
                categories = FileRecordDatabase.getInstance(this).queryCategories();
            } catch (RuntimeException error) {
                categories = Collections.emptyList();
            }
            List<RecordCategory> finalCategories = categories;
            runOnUiThread(() -> {
                if (isDestroyed() || adapter == null) {
                    return;
                }
                adapter.submit(records, finalCategories);
                emptyView.setVisibility(adapter.getItemCount() == 0
                        ? View.VISIBLE : View.GONE);
                if (shareLatestWhenReady) {
                    shareLatestWhenReady = false;
                    showLatestShare();
                }
            });
        });
    }

    private void showModeMenu() {
        PopupMenu menu = new PopupMenu(this, modeButton);
        menu.getMenu().add(0, MENU_ALL, 0, R.string.screen_capture_filter_all);
        menu.getMenu().add(0, MENU_SCREENSHOT, 1,
                R.string.screen_capture_filter_screenshot);
        menu.getMenu().add(0, MENU_RECORDING, 2,
                R.string.screen_capture_filter_recording);
        menu.getMenu().add(0, MENU_NEWEST, 3,
                R.string.screen_capture_newest_first);
        menu.getMenu().add(0, MENU_SHARE_LATEST, 4,
                R.string.screen_capture_share_latest);
        menu.getMenu().add(0, MENU_ENTER_SELECTION, 5,
                R.string.screen_capture_multi_select);
        menu.getMenu().add(0, MENU_SELECT_ALL, 6,
                R.string.screen_capture_select_all);
        menu.getMenu().add(0, MENU_BATCH_SHARE, 7,
                R.string.screen_capture_batch_share);
        menu.getMenu().add(0, MENU_DELETE, 8,
                R.string.screen_capture_delete);
        menu.getMenu().add(0, MENU_BATCH_DELETE, 9,
                R.string.screen_capture_batch_delete);
        menu.getMenu().add(0, MENU_EXIT_SELECTION, 10,
                R.string.screen_capture_exit_selection);
        menu.setOnMenuItemClickListener(item -> handleModeMenu(item.getItemId()));
        menu.show();
    }

    private boolean handleModeMenu(int itemId) {
        if (itemId == MENU_ALL) {
            adapter.setFilter(CameraRecentRecordAdapter.RecordFilter.ALL);
        } else if (itemId == MENU_SCREENSHOT) {
            adapter.setFilter(CameraRecentRecordAdapter.RecordFilter.PHOTO);
        } else if (itemId == MENU_RECORDING) {
            adapter.setFilter(CameraRecentRecordAdapter.RecordFilter.VIDEO);
        } else if (itemId == MENU_NEWEST) {
            adapter.sortNewestFirst();
        } else if (itemId == MENU_SHARE_LATEST) {
            showLatestShare();
        } else if (itemId == MENU_ENTER_SELECTION) {
            adapter.enterSelectionMode();
        } else if (itemId == MENU_SELECT_ALL) {
            adapter.selectAllVisible();
        } else if (itemId == MENU_BATCH_SHARE) {
            showBatchShare();
        } else if (itemId == MENU_DELETE) {
            showSingleDeletePicker();
        } else if (itemId == MENU_BATCH_DELETE) {
            showBatchDeleteConfirmation();
        } else if (itemId == MENU_EXIT_SELECTION) {
            adapter.clearSelection(true);
        } else {
            return false;
        }
        emptyView.setVisibility(adapter.getItemCount() == 0
                ? View.VISIBLE : View.GONE);
        return true;
    }

    private void updateModeButton(boolean selectionMode, int selectedCount) {
        modeButton.setText(selectionMode
                ? getString(R.string.screen_capture_selected_count, selectedCount)
                : getString(R.string.screen_capture_mode));
    }

    private void showLatestShare() {
        FileRecordEntry latest = ScreenCaptureStorage.latest(this);
        if (latest == null) {
            Toast.makeText(this, R.string.screen_capture_no_record, Toast.LENGTH_SHORT).show();
            return;
        }
        RecordExportPanel.show(this, latest, this::launchSingleSave);
    }

    private void showBatchShare() {
        List<FileRecordEntry> selected = adapter.getSelectedRecords();
        if (selected.isEmpty()) {
            Toast.makeText(
                    this,
                    R.string.screen_capture_select_before_share,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        RecordExportPanel.showBatch(this, selected, entries -> {
            pendingBatchSave.clear();
            pendingBatchSave.addAll(entries);
            batchDirectoryLauncher.launch(null);
        });
    }

    private void showSingleDeletePicker() {
        List<FileRecordEntry> visible = adapter.getVisibleRecords();
        if (visible.isEmpty()) {
            Toast.makeText(this, R.string.screen_capture_no_record, Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[visible.size()];
        for (int index = 0; index < visible.size(); index++) {
            names[index] = visible.get(index).getName();
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.screen_capture_delete_pick_title)
                .setItems(names, (dialog, which) -> {
                    if (which >= 0 && which < visible.size()) {
                        showDeleteConfirmation(
                                Collections.singletonList(visible.get(which)),
                                false);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showBatchDeleteConfirmation() {
        List<FileRecordEntry> selected = adapter.getSelectedRecords();
        if (selected.isEmpty()) {
            Toast.makeText(
                    this,
                    R.string.screen_capture_select_before_delete,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        showDeleteConfirmation(selected, true);
    }

    private void showDeleteConfirmation(
            @NonNull List<FileRecordEntry> records,
            boolean batchOperation) {
        if (records.isEmpty()) {
            return;
        }
        String message = batchOperation
                ? getString(R.string.screen_capture_delete_batch_message, records.size())
                : getString(
                        R.string.screen_capture_delete_single_message,
                        records.get(0).getName());
        new AlertDialog.Builder(this)
                .setTitle(batchOperation
                        ? R.string.screen_capture_batch_delete_title
                        : R.string.screen_capture_delete_title)
                .setMessage(message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(
                        R.string.screen_capture_delete_confirm,
                        (dialog, which) -> deleteRecords(records))
                .show();
    }

    private void deleteRecords(@NonNull List<FileRecordEntry> requestedRecords) {
        List<FileRecordEntry> records = new ArrayList<>(requestedRecords);
        statusView.setText(R.string.screen_capture_deleting);
        executor.execute(() -> {
            int deleted = 0;
            List<String> failures = new ArrayList<>();
            for (FileRecordEntry entry : records) {
                try {
                    RecordStorage.deleteRecord(this, entry);
                    deleted++;
                } catch (Throwable error) {
                    failures.add(entry.getName());
                }
            }
            int deletedCount = deleted;
            runOnUiThread(() -> {
                if (isDestroyed() || adapter == null) {
                    return;
                }
                adapter.clearSelection(true);
                updateSessionUi();
                if (deletedCount > 0) {
                    Toast.makeText(
                            this,
                            getString(R.string.screen_capture_deleted_count, deletedCount),
                            Toast.LENGTH_SHORT).show();
                }
                if (!failures.isEmpty()) {
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.screen_capture_delete_failed,
                                    TextUtils.join("、", failures)),
                            Toast.LENGTH_LONG).show();
                }
                refreshRecords();
            });
        });
    }

    private void launchSingleSave(@NonNull FileRecordEntry entry) {
        pendingSingleSave = entry;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(TextUtils.isEmpty(entry.getMimeType())
                ? "application/octet-stream"
                : entry.getMimeType());
        intent.putExtra(Intent.EXTRA_TITLE, entry.getName());
        singleSaveLauncher.launch(intent);
    }

    private void handleSingleSaveResult(int resultCode, @Nullable Intent data) {
        FileRecordEntry entry = pendingSingleSave;
        pendingSingleSave = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null
                || entry == null) {
            return;
        }
        Uri destination = data.getData();
        executor.execute(() -> {
            Throwable failure = null;
            try {
                RecordStorage.exportRecord(this, entry, destination);
            } catch (Throwable error) {
                failure = error;
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> Toast.makeText(
                    this,
                    finalFailure == null
                            ? getString(R.string.screen_capture_single_saved)
                            : getString(
                            R.string.screen_capture_single_save_failed,
                            readableError(finalFailure)),
                    finalFailure == null ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show());
        });
    }

    private void saveSelectedRecordsToDirectory(@Nullable Uri treeUri) {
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
            // 当前会话写权限仍可使用。
        }
        statusView.setText(R.string.screen_capture_batch_saving);
        executor.execute(() -> {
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
                updateSessionUi();
                if (savedCount > 0) {
                    Toast.makeText(
                            this,
                            getString(R.string.screen_capture_batch_saved, savedCount),
                            Toast.LENGTH_SHORT).show();
                }
                if (!failures.isEmpty()) {
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.screen_capture_batch_save_failed,
                                    TextUtils.join("、", failures)),
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void copyRecordToDirectory(
            @NonNull FileRecordEntry entry,
            @NonNull Uri treeUri) throws IOException {
        String treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri directory = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                treeDocumentId);
        String mimeType = TextUtils.isEmpty(entry.getMimeType())
                ? (entry.isPhoto() ? "image/jpeg" : "video/mp4")
                : entry.getMimeType();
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
    private void openRecordEditor(@NonNull FileRecordEntry entry) {
        if (entry.isPhoto()) {
            openPhotoEditor(entry);
        } else if (entry.isVideo()) {
            openVideoEditor(entry);
        }
    }

    private void openPhotoEditor(@NonNull FileRecordEntry entry) {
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
                    savedUri -> replaceEditedPhoto(entry, savedUri));
            activeEditor.setOnDismissListener(dialog -> {
                activeEditor = null;
                refreshRecords();
            });
            activeEditor.show();
        } catch (Exception error) {
            Toast.makeText(this, readableError(error), Toast.LENGTH_LONG).show();
        }
    }

    private void replaceEditedPhoto(
            @NonNull FileRecordEntry entry,
            @Nullable Uri savedUri) {
        if (savedUri == null || executor == null || executor.isShutdown()) {
            return;
        }
        executor.execute(() -> {
            Throwable failure = null;
            try {
                RecordStorage.replacePhotoFromUri(this, entry, savedUri);
            } catch (Throwable error) {
                failure = error;
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (finalFailure != null) {
                    Toast.makeText(
                            this,
                            readableError(finalFailure),
                            Toast.LENGTH_LONG).show();
                }
                refreshRecords();
            });
        });
    }

    @UnstableApi
    private void openVideoEditor(@NonNull FileRecordEntry entry) {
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
            intent.setClipData(ClipData.newRawUri("Ty screen recording", contentUri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            videoEditorLauncher.launch(intent);
        } catch (Exception error) {
            Toast.makeText(this, readableError(error), Toast.LENGTH_LONG).show();
        }
    }

    @UnstableApi
    private void handleVideoEditorResult(
            @NonNull androidx.activity.result.ActivityResult result) {
        long recordId = pendingVideoEditId;
        pendingVideoEditId = -1L;
        if (result.getResultCode() != RESULT_OK || result.getData() == null) {
            refreshRecords();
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
            refreshRecords();
            return;
        }
        Uri finalOutputUri = outputUri;
        executor.execute(() -> {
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
                if (finalFailure != null) {
                    Toast.makeText(
                            this,
                            readableError(finalFailure),
                            Toast.LENGTH_LONG).show();
                }
                refreshRecords();
            });
        });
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
            // 当前编辑会话仍可使用临时授权。
        }
        activeEditor.onBackgroundMusicPicked(uri);
    }

    @NonNull
    private static String readableError(@NonNull Throwable error) {
        String message = error.getMessage();
        return TextUtils.isEmpty(message)
                ? error.getClass().getSimpleName()
                : message;
    }
}
