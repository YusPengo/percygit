package com.percy.typhoto;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Front end for the microphone foreground service. */
public final class VoiceRecorderActivity extends AppCompatActivity {
    public static final String EXTRA_CATEGORY_ID = "category_id";
    public static final String EXTRA_RECORD_ID = "record_id";

    private static final long TIMER_REFRESH_MS = 250L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final VoiceRecordingService.Listener serviceListener =
            snapshot -> runOnUiThread(() -> renderSnapshot(snapshot));
    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (recordingService == null) {
                return;
            }
            renderSnapshot(recordingService.snapshot());
            VoiceRecordingService.Snapshot snapshot = recordingService.snapshot();
            if (snapshot.state == VoiceRecordingService.State.RECORDING
                    || snapshot.state == VoiceRecordingService.State.PREPARING
                    || snapshot.state == VoiceRecordingService.State.STOPPING) {
                mainHandler.postDelayed(this, TIMER_REFRESH_MS);
            }
        }
    };

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            VoiceRecordingService.LocalBinder localBinder =
                    (VoiceRecordingService.LocalBinder) binder;
            recordingService = localBinder.getService();
            bound = true;
            recordingService.addListener(serviceListener);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            recordingService = null;
            mainHandler.removeCallbacks(timerTick);
        }
    };

    private ActivityResultLauncher<String[]> permissionLauncher;
    private AppCompatButton backButton;
    private AppCompatButton startButton;
    private AppCompatButton stopButton;
    private TextView timerView;
    private TextView statusView;
    private VoiceRecordingService recordingService;
    private long categoryId;
    private long deliveredRecordId = -1L;
    private long shownErrorRevision = -1L;
    private boolean bound;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_voice_recorder);
        UiInsets.applySafeDrawing(findViewById(R.id.voice_recorder_root));

        categoryId = Math.max(0L, getIntent().getLongExtra(EXTRA_CATEGORY_ID, 0L));
        permissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                this::onPermissionsResult);
        bindViews();
        bindActions();
        attachRenamableLabels();
        updateCategoryLabel();
        renderIdle();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                requestClose();
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        Intent intent = new Intent(this, VoiceRecordingService.class);
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onStop() {
        mainHandler.removeCallbacks(timerTick);
        if (bound) {
            recordingService.removeListener(serviceListener);
            unbindService(serviceConnection);
            bound = false;
            recordingService = null;
        }
        super.onStop();
    }

    private void bindViews() {
        backButton = findViewById(R.id.button_voice_recorder_back);
        startButton = findViewById(R.id.button_voice_record_start);
        stopButton = findViewById(R.id.button_voice_record_stop);
        timerView = findViewById(R.id.voice_record_timer);
        statusView = findViewById(R.id.voice_record_status);
    }

    private void bindActions() {
        backButton.setOnClickListener(view -> requestClose());
        startButton.setOnClickListener(view -> requestRecording());
        stopButton.setOnClickListener(view -> stopAndSaveRecording());
    }

    private void attachRenamableLabels() {
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(R.id.voice_recorder_title),
                "voice_recorder_title",
                20);
        LabelRenameHelper.attach(this, backButton, "voice_recorder_back", 10);
        LabelRenameHelper.attach(this, startButton, "voice_record_start", 12);
        LabelRenameHelper.attach(this, stopButton, "voice_record_stop", 12);
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(R.id.voice_record_help),
                "voice_record_help",
                64);
    }

    private void requestRecording() {
        ArrayList<String> missing = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (missing.isEmpty()) {
            startRecordingService();
        } else {
            statusView.setText(R.string.voice_record_status_requesting_permission);
            permissionLauncher.launch(missing.toArray(new String[0]));
        }
    }

    private void onPermissionsResult(Map<String, Boolean> results) {
        boolean microphoneGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (microphoneGranted) {
            startRecordingService();
            return;
        }
        renderIdle();
        Toast.makeText(
                this,
                shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
                        ? R.string.voice_record_permission_denied
                        : R.string.voice_record_permission_denied_permanently,
                Toast.LENGTH_LONG).show();
    }

    private void startRecordingService() {
        statusView.setText(R.string.voice_record_status_preparing);
        setControls(false, false, false);
        Intent intent = new Intent(this, VoiceRecordingService.class)
                .setAction(VoiceRecordingService.ACTION_START)
                .putExtra(VoiceRecordingService.EXTRA_CATEGORY_ID, categoryId);
        try {
            ContextCompat.startForegroundService(this, intent);
        } catch (RuntimeException error) {
            renderIdle();
            Toast.makeText(
                    this,
                    getString(R.string.voice_record_start_failed, readableError(error)),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void stopAndSaveRecording() {
        if (recordingService != null) {
            recordingService.stopAndSave();
            return;
        }
        Intent intent = new Intent(this, VoiceRecordingService.class)
                .setAction(VoiceRecordingService.ACTION_STOP_AND_SAVE);
        startService(intent);
    }

    private void renderSnapshot(VoiceRecordingService.Snapshot snapshot) {
        mainHandler.removeCallbacks(timerTick);
        if (snapshot.categoryId != categoryId
                && snapshot.state != VoiceRecordingService.State.IDLE) {
            categoryId = snapshot.categoryId;
            updateCategoryLabel();
        }
        switch (snapshot.state) {
            case PREPARING:
                timerView.setText(R.string.voice_record_timer_default);
                statusView.setText(R.string.voice_record_status_preparing);
                setControls(false, false, false);
                mainHandler.postDelayed(timerTick, TIMER_REFRESH_MS);
                break;
            case RECORDING:
                long elapsed = Math.max(
                        0L, SystemClock.elapsedRealtime() - snapshot.startedElapsedMs);
                timerView.setText(formatDuration(elapsed));
                statusView.setText(R.string.voice_record_status_recording_background);
                setControls(false, true, true);
                mainHandler.postDelayed(timerTick, TIMER_REFRESH_MS);
                break;
            case STOPPING:
                statusView.setText(R.string.voice_record_status_saving);
                setControls(false, false, false);
                mainHandler.postDelayed(timerTick, TIMER_REFRESH_MS);
                break;
            case SAVED:
                statusView.setText(R.string.voice_record_status_saved);
                setControls(false, false, true);
                if (snapshot.savedRecordId > 0L
                        && deliveredRecordId != snapshot.savedRecordId) {
                    deliveredRecordId = snapshot.savedRecordId;
                    Intent result = new Intent();
                    result.putExtra(EXTRA_RECORD_ID, snapshot.savedRecordId);
                    result.putExtra(EXTRA_CATEGORY_ID, snapshot.categoryId);
                    setResult(RESULT_OK, result);
                    Toast.makeText(
                            this,
                            R.string.voice_record_save_success,
                            Toast.LENGTH_SHORT).show();
                    finish();
                }
                break;
            case ERROR:
                renderIdle();
                if (shownErrorRevision != snapshot.revision) {
                    shownErrorRevision = snapshot.revision;
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.voice_record_save_failed,
                                    TextUtils.isEmpty(snapshot.errorMessage)
                                            ? getString(R.string.voice_record_unknown_error)
                                            : snapshot.errorMessage),
                            Toast.LENGTH_LONG).show();
                }
                break;
            case IDLE:
            default:
                renderIdle();
                break;
        }
    }

    private void renderIdle() {
        timerView.setText(R.string.voice_record_timer_default);
        statusView.setText(R.string.voice_record_status_ready);
        setControls(true, false, true);
    }

    private void setControls(boolean startEnabled, boolean stopEnabled, boolean backEnabled) {
        startButton.setEnabled(startEnabled);
        startButton.setAlpha(startEnabled ? 1f : 0.5f);
        stopButton.setEnabled(stopEnabled);
        stopButton.setAlpha(stopEnabled ? 1f : 0.5f);
        backButton.setEnabled(backEnabled);
    }

    private void requestClose() {
        VoiceRecordingService.Snapshot snapshot = recordingService == null
                ? null : recordingService.snapshot();
        if (snapshot == null
                || snapshot.state == VoiceRecordingService.State.IDLE
                || snapshot.state == VoiceRecordingService.State.ERROR
                || snapshot.state == VoiceRecordingService.State.SAVED) {
            setResult(RESULT_CANCELED);
            finish();
            return;
        }
        if (snapshot.state == VoiceRecordingService.State.STOPPING) {
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.voice_record_background_title)
                .setMessage(R.string.voice_record_background_message)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.voice_record_discard_confirm, (ignored, which) -> {
                    if (recordingService != null) {
                        recordingService.discard();
                    }
                    setResult(RESULT_CANCELED);
                    finish();
                })
                .setPositiveButton(R.string.voice_record_continue_background, (ignored, which) -> {
                    Toast.makeText(
                            this,
                            R.string.voice_record_background_continues,
                            Toast.LENGTH_SHORT).show();
                    finish();
                })
                .create();
        dialog.show();
    }

    private void updateCategoryLabel() {
        TextView categoryView = findViewById(R.id.voice_record_category);
        if (categoryId <= 0L) {
            categoryView.setText(R.string.voice_record_category_none);
            return;
        }
        String categoryName = null;
        try {
            List<RecordCategory> categories =
                    FileRecordDatabase.getInstance(this).queryCategories();
            for (RecordCategory category : categories) {
                if (category.getId() == categoryId) {
                    categoryName = category.getName();
                    break;
                }
            }
        } catch (RuntimeException ignored) {
            // The category id can still be used when the recording is saved.
        }
        categoryView.setText(TextUtils.isEmpty(categoryName)
                ? getString(R.string.voice_record_category_id, categoryId)
                : getString(R.string.voice_record_category_named, categoryName));
    }

    @NonNull
    private static String formatDuration(long durationMs) {
        long totalSeconds = Math.max(0L, durationMs) / 1_000L;
        long hours = totalSeconds / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;
        long seconds = totalSeconds % 60L;
        return hours > 0L
                ? String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
                : String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds);
    }

    private static String readableError(Throwable error) {
        return TextUtils.isEmpty(error.getMessage())
                ? error.getClass().getSimpleName()
                : error.getMessage();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(timerTick);
        super.onDestroy();
    }
}
