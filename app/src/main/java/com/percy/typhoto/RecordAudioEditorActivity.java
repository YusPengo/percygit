package com.percy.typhoto;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 语音记录播放预览、时间裁剪、改名、分类、保存和导出。 */
@OptIn(markerClass = UnstableApi.class)
public final class RecordAudioEditorActivity extends AppCompatActivity {
    public static final String EXTRA_RECORD_ID = "record_id";
    private static final String STATE_TRIM_START = "trim_start";
    private static final String STATE_TRIM_END = "trim_end";

    private FileRecordDatabase database;
    private FileRecordEntry record;
    private ExoPlayer player;
    private SeekBar seekBar;
    private TextView timeView;
    private TextView nameView;
    private TextView categoryView;
    private EditText trimStartInput;
    private EditText trimEndInput;
    private AppCompatButton playButton;
    private View progressContainer;
    private ProgressBar exportProgress;
    private TextView progressText;
    private RecordAudioTrimManager trimManager;
    private long durationMs;
    private boolean userSeeking;
    private boolean updatingTrimInputs;
    private boolean trimInputsTouched;
    private boolean busy;
    private boolean released;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (player == null) {
                return;
            }
            updatePosition(player.getCurrentPosition());
            mainHandler.postDelayed(this, player.isPlaying() ? 100L : 300L);
        }
    };
    private final ActivityResultLauncher<Intent> exportLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == RESULT_OK
                                && result.getData() != null
                                && result.getData().getData() != null
                                && record != null) {
                            exportTo(result.getData().getData());
                        }
                    });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_record_audio_editor);
        UiInsets.applySafeDrawing(findViewById(R.id.record_audio_editor_root));

        database = FileRecordDatabase.getInstance(this);
        record = database.getRecord(getIntent().getLongExtra(EXTRA_RECORD_ID, -1L));
        if (record == null || !record.isAudio()) {
            Toast.makeText(this, R.string.record_audio_load_failed, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        bindViews();
        bindActions();
        attachRenamableLabels();
        showRecord();
        restoreTrimInputs(savedInstanceState);
        preparePlayer();
    }

    private void bindViews() {
        seekBar = findViewById(R.id.record_audio_seek);
        timeView = findViewById(R.id.record_audio_time);
        nameView = findViewById(R.id.record_audio_name);
        categoryView = findViewById(R.id.record_audio_category_value);
        trimStartInput = findViewById(R.id.record_audio_trim_start);
        trimEndInput = findViewById(R.id.record_audio_trim_end);
        playButton = findViewById(R.id.button_record_audio_play);
        progressContainer = findViewById(R.id.record_audio_progress_container);
        exportProgress = findViewById(R.id.record_audio_progress);
        progressText = findViewById(R.id.record_audio_progress_text);
    }

    private void bindActions() {
        findViewById(R.id.button_record_audio_back).setOnClickListener(view -> {
            if (!busy) {
                finish();
            }
        });
        playButton.setOnClickListener(view -> togglePlayback());
        findViewById(R.id.button_record_audio_set_start).setOnClickListener(
                view -> trimStartInput.setText(String.valueOf(currentPosition())));
        findViewById(R.id.button_record_audio_set_end).setOnClickListener(
                view -> trimEndInput.setText(String.valueOf(currentPosition())));
        findViewById(R.id.button_record_audio_rename).setOnClickListener(
                view -> showRenameDialog());
        findViewById(R.id.button_record_audio_category).setOnClickListener(
                view -> showCategoryDialog());
        findViewById(R.id.button_record_audio_save).setOnClickListener(
                view -> saveTrim());
        findViewById(R.id.button_record_audio_export).setOnClickListener(
                view -> {
                    if (!busy && record != null) {
                        RecordExportPanel.show(
                                this,
                                record,
                                ignored -> launchExport());
                    }
                });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && durationMs > 0L) {
                    updateTimeOnly(durationMs * progress / 1_000L);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                userSeeking = false;
                if (player != null && durationMs > 0L) {
                    player.seekTo(durationMs * bar.getProgress() / 1_000L);
                }
            }
        });
        TextWatcher trimWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(
                    CharSequence text, int start, int count, int after) {
                // 无需处理。
            }

            @Override
            public void onTextChanged(
                    CharSequence text, int start, int before, int count) {
                // 无需处理。
            }

            @Override
            public void afterTextChanged(Editable editable) {
                if (!updatingTrimInputs) {
                    trimInputsTouched = true;
                }
            }
        };
        trimStartInput.addTextChangedListener(trimWatcher);
        trimEndInput.addTextChangedListener(trimWatcher);
    }

    private void attachRenamableLabels() {
        attach(R.id.record_audio_editor_title, "record_audio_editor_title", 24);
        attach(R.id.record_audio_preview, "record_audio_preview", 24);
        attach(R.id.button_record_audio_play, "record_audio_play", 10);
        attach(R.id.button_record_audio_set_start, "record_audio_set_start", 12);
        attach(R.id.button_record_audio_set_end, "record_audio_set_end", 12);
        attach(R.id.button_record_audio_rename, "record_audio_rename", 10);
        attach(R.id.button_record_audio_category, "record_audio_category", 10);
        attach(R.id.button_record_audio_save, "record_audio_save", 12);
        attach(R.id.button_record_audio_export, "record_audio_export", 10);
    }

    private void attach(int viewId, String key, int maxLength) {
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(viewId),
                key,
                maxLength);
    }

    private void showRecord() {
        nameView.setText(record.getName());
        categoryView.setText(getString(
                R.string.document_editor_category_value,
                categoryName(record.getCategoryId())));
        durationMs = Math.max(0L, record.getDurationMs());
        trimInputsTouched = false;
        setTrimInputs("0", String.valueOf(durationMs));
        updatePosition(0L);
    }

    private void restoreTrimInputs(@Nullable Bundle state) {
        if (state == null) {
            return;
        }
        String start = state.getString(STATE_TRIM_START);
        String end = state.getString(STATE_TRIM_END);
        if (start != null && end != null) {
            setTrimInputs(start, end);
            trimInputsTouched = true;
        }
    }

    private void setTrimInputs(String start, String end) {
        updatingTrimInputs = true;
        trimStartInput.setText(start);
        trimEndInput.setText(end);
        updatingTrimInputs = false;
    }

    private void preparePlayer() {
        releasePlayer();
        Uri contentUri;
        try {
            contentUri = RecordStorage.contentUri(this, record);
        } catch (Exception error) {
            Toast.makeText(
                    this,
                    getString(R.string.record_audio_load_failed),
                    Toast.LENGTH_LONG).show();
            return;
        }
        player = new ExoPlayer.Builder(this).build();
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState == Player.STATE_READY) {
                    long playerDuration = player == null ? 0L : player.getDuration();
                    if (playerDuration != C.TIME_UNSET && playerDuration > 0L) {
                        durationMs = playerDuration;
                        if (!trimInputsTouched) {
                            setTrimInputs(
                                    trimStartInput.getText().toString(),
                                    String.valueOf(durationMs));
                        }
                        updatePosition(player.getCurrentPosition());
                    }
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                playButton.setText(
                        isPlaying ? R.string.record_audio_pause : R.string.record_audio_play);
            }
        });
        player.setMediaItem(MediaItem.fromUri(contentUri));
        player.prepare();
        mainHandler.removeCallbacks(progressTick);
        mainHandler.post(progressTick);
    }

    private void togglePlayback() {
        if (player == null || busy) {
            return;
        }
        if (player.isPlaying()) {
            player.pause();
        } else {
            if (player.getPlaybackState() == Player.STATE_ENDED) {
                player.seekTo(0L);
            }
            player.play();
        }
    }

    private long currentPosition() {
        return player == null ? 0L : Math.max(0L, player.getCurrentPosition());
    }

    private void updatePosition(long positionMs) {
        long safePosition = Math.max(0L, Math.min(durationMs, positionMs));
        if (!userSeeking) {
            seekBar.setProgress(durationMs <= 0L
                    ? 0 : (int) Math.min(1_000L, safePosition * 1_000L / durationMs));
        }
        updateTimeOnly(safePosition);
    }

    private void updateTimeOnly(long positionMs) {
        timeView.setText(getString(
                R.string.record_audio_time_value,
                formatDuration(positionMs),
                formatDuration(durationMs)));
    }

    private static String formatDuration(long durationMs) {
        long safe = Math.max(0L, durationMs);
        long minutes = safe / 60_000L;
        long seconds = (safe / 1_000L) % 60L;
        long milliseconds = safe % 1_000L;
        return String.format(
                Locale.getDefault(),
                "%02d:%02d.%03d",
                minutes,
                seconds,
                milliseconds);
    }

    private void saveTrim() {
        if (busy) {
            return;
        }
        long start = parseLong(trimStartInput.getText().toString(), -1L);
        long end = parseLong(trimEndInput.getText().toString(), -1L);
        if (start < 0L
                || end <= start
                || durationMs <= 0L
                || end > durationMs) {
            Toast.makeText(
                    this,
                    R.string.record_audio_invalid_range,
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (player != null) {
            player.pause();
        }
        Uri sourceUri;
        File targetFile;
        try {
            sourceUri = RecordStorage.contentUri(this, record);
            targetFile = RecordStorage.createMediaEditTemp(this, record);
        } catch (Exception error) {
            Toast.makeText(
                    this,
                    getString(R.string.record_audio_load_failed),
                    Toast.LENGTH_LONG).show();
            return;
        }
        setBusy(true);
        trimManager = RecordAudioTrimManager.start(
                this,
                sourceUri,
                start,
                end,
                targetFile,
                new RecordAudioTrimManager.Callback() {
                    @Override
                    public void onProgress(int percent) {
                        if (released) {
                            return;
                        }
                        exportProgress.setProgress(percent);
                        progressText.setText(getString(
                                R.string.record_audio_processing,
                                percent));
                    }

                    @Override
                    public void onCompleted(@NonNull File outputFile) {
                        trimManager = null;
                        if (released) {
                            outputFile.delete();
                            return;
                        }
                        FileRecordEntry snapshot = record;
                        try {
                            ioExecutor.execute(() -> commitTrimResult(snapshot, outputFile));
                        } catch (RuntimeException error) {
                            outputFile.delete();
                            setBusy(false);
                            Toast.makeText(
                                    RecordAudioEditorActivity.this,
                                    getString(
                                            R.string.record_audio_save_failed,
                                            safeMessage(error)),
                                    Toast.LENGTH_LONG).show();
                        }
                    }

                    @Override
                    public void onCancelled() {
                        trimManager = null;
                        targetFile.delete();
                        if (!released) {
                            setBusy(false);
                        }
                    }

                    @Override
                    public void onError(@NonNull Throwable error) {
                        trimManager = null;
                        targetFile.delete();
                        if (released) {
                            return;
                        }
                        setBusy(false);
                        Toast.makeText(
                                RecordAudioEditorActivity.this,
                                getString(
                                        R.string.record_audio_save_failed,
                                        safeMessage(error)),
                                Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void commitTrimResult(
            FileRecordEntry snapshot,
            File outputFile) {
        FileRecordEntry updated = null;
        Throwable failure = null;
        try {
            updated = RecordStorage.replaceMediaAtomically(
                    this,
                    snapshot,
                    outputFile,
                    "audio/mp4");
        } catch (Throwable error) {
            failure = error;
        } finally {
            outputFile.delete();
        }
        FileRecordEntry finalUpdated = updated;
        Throwable finalFailure = failure;
        runOnUiThread(() -> {
            if (released) {
                return;
            }
            setBusy(false);
            if (finalUpdated == null || finalFailure != null) {
                Toast.makeText(
                        this,
                        getString(
                                R.string.record_audio_save_failed,
                                safeMessage(finalFailure)),
                        Toast.LENGTH_LONG).show();
                return;
            }
            record = finalUpdated;
            showRecord();
            preparePlayer();
            Toast.makeText(
                    this,
                    R.string.record_audio_saved,
                    Toast.LENGTH_SHORT).show();
        });
    }

    private void showRenameDialog() {
        if (busy) {
            return;
        }
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(stripExtension(record.getName()));
        input.setSelection(input.length());
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        new AlertDialog.Builder(this)
                .setTitle(R.string.file_records_rename_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    if (!value.isEmpty()) {
                        renameRecord(value);
                    }
                })
                .show();
    }

    private void renameRecord(String value) {
        FileRecordEntry snapshot = record;
        setBusy(true);
        ioExecutor.execute(() -> {
            FileRecordEntry updated = null;
            Throwable failure = null;
            try {
                updated = RecordStorage.renameRecord(this, snapshot, value);
            } catch (Throwable error) {
                failure = error;
            }
            FileRecordEntry finalUpdated = updated;
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (released) {
                    return;
                }
                setBusy(false);
                if (finalUpdated == null || finalFailure != null) {
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.file_records_operation_failed,
                                    safeMessage(finalFailure)),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                record = finalUpdated;
                nameView.setText(record.getName());
                preparePlayer();
            });
        });
    }

    private void showCategoryDialog() {
        if (busy) {
            return;
        }
        List<RecordCategory> categories = database.queryCategories();
        String[] names = new String[categories.size() + 1];
        long[] ids = new long[categories.size() + 1];
        names[0] = getString(R.string.file_records_uncategorized);
        ids[0] = 0L;
        int selected = 0;
        for (int index = 0; index < categories.size(); index++) {
            RecordCategory category = categories.get(index);
            names[index + 1] = category.getName();
            ids[index + 1] = category.getId();
            if (category.getId() == record.getCategoryId()) {
                selected = index + 1;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.file_records_assign_category)
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    database.updateRecordCategory(record.getId(), ids[which]);
                    FileRecordEntry refreshed = database.getRecord(record.getId());
                    if (refreshed != null) {
                        record = refreshed;
                    }
                    categoryView.setText(getString(
                            R.string.document_editor_category_value,
                            categoryName(record.getCategoryId())));
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String categoryName(long categoryId) {
        if (categoryId <= 0L) {
            return getString(R.string.file_records_uncategorized);
        }
        for (RecordCategory category : database.queryCategories()) {
            if (category.getId() == categoryId) {
                return category.getName();
            }
        }
        return getString(R.string.file_records_uncategorized);
    }

    private void launchExport() {
        if (busy) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(record.getMimeType());
        intent.putExtra(Intent.EXTRA_TITLE, record.getName());
        exportLauncher.launch(intent);
    }

    private void exportTo(Uri targetUri) {
        FileRecordEntry snapshot = record;
        setBusy(true);
        ioExecutor.execute(() -> {
            Throwable failure = null;
            try {
                RecordStorage.exportRecord(this, snapshot, targetUri);
            } catch (Throwable error) {
                failure = error;
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (released) {
                    return;
                }
                setBusy(false);
                Toast.makeText(
                        this,
                        finalFailure == null
                                ? getString(R.string.file_records_export_success)
                                : getString(
                                        R.string.file_records_export_failed,
                                        safeMessage(finalFailure)),
                        finalFailure == null ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG)
                        .show();
            });
        });
    }

    private void setBusy(boolean value) {
        busy = value;
        progressContainer.setVisibility(value ? View.VISIBLE : View.GONE);
        int[] controls = new int[]{
                R.id.button_record_audio_back,
                R.id.button_record_audio_play,
                R.id.button_record_audio_set_start,
                R.id.button_record_audio_set_end,
                R.id.button_record_audio_rename,
                R.id.button_record_audio_category,
                R.id.button_record_audio_save,
                R.id.button_record_audio_export
        };
        for (int controlId : controls) {
            findViewById(controlId).setEnabled(!value);
        }
        seekBar.setEnabled(!value);
        trimStartInput.setEnabled(!value);
        trimEndInput.setEnabled(!value);
        if (value) {
            exportProgress.setProgress(0);
            progressText.setText(getString(R.string.record_audio_processing, 0));
        }
    }

    @Override
    public void onBackPressed() {
        if (!busy) {
            super.onBackPressed();
        }
    }

    private void releasePlayer() {
        mainHandler.removeCallbacks(progressTick);
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException error) {
            return fallback;
        }
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String safeMessage(@Nullable Throwable error) {
        if (error == null) {
            return "未知错误";
        }
        String message = error.getMessage();
        return TextUtils.isEmpty(message)
                ? error.getClass().getSimpleName() : message;
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_TRIM_START, trimStartInput.getText().toString());
        outState.putString(STATE_TRIM_END, trimEndInput.getText().toString());
    }

    @Override
    protected void onStop() {
        if (player != null) {
            player.pause();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        released = true;
        if (trimManager != null) {
            trimManager.cancel();
            trimManager = null;
        }
        releasePlayer();
        ioExecutor.shutdownNow();
        super.onDestroy();
    }
}
