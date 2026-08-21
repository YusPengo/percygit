package com.percy.typhoto;

import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.RectF;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import java.util.Locale;
import java.util.function.Consumer;

/** 视频播放、时间段标注、背景音乐选择、保存和分享页面。 */
@UnstableApi
public final class VideoEditorActivity extends AppCompatActivity {
    private static final String TAG = "TyVideoEditor";
    public static final String EXTRA_MEDIA_URI = "media_uri";
    public static final String EXTRA_MEDIA_NAME = "media_name";
    public static final String EXTRA_MEDIA_DURATION_MS = "media_duration_ms";
    public static final String EXTRA_MEDIA_MIME_TYPE = "media_mime_type";
    public static final String EXTRA_OUTPUT_URI = "output_uri";
    public static final String EXTRA_CALLER_RECORD_ID = "caller_record_id";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (player == null) {
                return;
            }
            long position = Math.max(0L, player.getCurrentPosition());
            updateTimeline(position);
            mainHandler.postDelayed(this, player.isPlaying() ? 50L : 200L);
        }
    };

    private final ActivityResultLauncher<String[]> musicPicker =
            registerForActivityResult(
                    new ActivityResultContracts.OpenDocument(),
                    this::onMusicPicked);

    private Uri sourceUri;
    private String sourceName;
    private long videoDurationMs;
    private Uri backgroundMusicUri;
    private Uri lastOutputUri;
    private String backgroundMusicName;
    private ExoPlayer player;
    private PlayerView playerView;
    private AnnotationEditorView editor;
    private CropOverlayView cropOverlay;
    private Bitmap transparentCanvas;
    private SeekBar seekBar;
    private TextView timeView;
    private TextView musicStatus;
    private TextView transformStatus;
    private TextView exportStatus;
    private ProgressBar exportProgress;
    private View exportContainer;
    private View previewContainer;
    private View toolbar;
    private View cropActions;
    private AppCompatButton playButton;
    private AppCompatButton modifyButton;
    private AppCompatButton saveButton;
    private AppCompatButton shareButton;
    private VideoExportManager exportManager;
    private boolean userSeeking;
    private boolean projectDirty;
    private boolean croppingVideo;
    private boolean busy;
    private boolean released;
    private boolean tracksInitialized;
    private boolean selectedAudioTrack;
    private boolean missingAudioWarningShown;
    private boolean mutedVolumeWarningShown;
    private int rotationDegrees;
    private long trimStartMs;
    private long trimEndMs;
    private float cropLeft;
    private float cropTop;
    private float cropRight = 1f;
    private float cropBottom = 1f;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_video_editor);
        UiInsets.applySafeDrawing(findViewById(R.id.video_editor_root));

        if (!readIntent()) {
            Toast.makeText(this, R.string.video_load_failed, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        bindViews();
        bindActions();
        attachRenamableLabels();
        if (!prepareCanvasAndDuration()) {
            Toast.makeText(
                    this,
                    getString(R.string.video_load_failed, "无法读取视频尺寸或时长"),
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        loadProject();
        preparePlayer();
    }

    private boolean readIntent() {
        String uriValue = getIntent().getStringExtra(EXTRA_MEDIA_URI);
        if (TextUtils.isEmpty(uriValue)) {
            return false;
        }
        try {
            sourceUri = Uri.parse(uriValue);
        } catch (RuntimeException error) {
            return false;
        }
        sourceName = getIntent().getStringExtra(EXTRA_MEDIA_NAME);
        if (TextUtils.isEmpty(sourceName)) {
            sourceName = "TY_VIDEO.mp4";
        }
        videoDurationMs = Math.max(
                0L, getIntent().getLongExtra(EXTRA_MEDIA_DURATION_MS, 0L));
        return true;
    }

    private void bindViews() {
        playerView = findViewById(R.id.video_player);
        editor = findViewById(R.id.video_annotation_overlay);
        cropOverlay = findViewById(R.id.video_crop_overlay);
        seekBar = findViewById(R.id.video_seek);
        timeView = findViewById(R.id.video_time);
        musicStatus = findViewById(R.id.video_music_status);
        transformStatus = findViewById(R.id.video_transform_status);
        exportStatus = findViewById(R.id.video_export_status);
        exportProgress = findViewById(R.id.video_export_progress);
        exportContainer = findViewById(R.id.video_export_progress_container);
        previewContainer = findViewById(R.id.video_preview_container);
        toolbar = findViewById(R.id.video_editor_toolbar);
        cropActions = findViewById(R.id.video_crop_actions);
        playButton = findViewById(R.id.button_video_play);
        modifyButton = findViewById(R.id.button_video_modify);
        saveButton = findViewById(R.id.button_video_save);
        shareButton = findViewById(R.id.button_video_share);
        ((TextView) findViewById(R.id.video_file_name))
                .setText(getString(R.string.video_name, sourceName));
    }

    private void bindActions() {
        editor.setListener(new AnnotationEditorView.Listener() {
            @Override
            public void onRequestText(float imageX, float imageY) {
                pausePlayback();
                showTextInput(imageX, imageY, null);
            }

            @Override
            public void onDirtyChanged(boolean dirty) {
                // 由 editor 记录标注版本，背景音乐修改另由 projectDirty 记录。
            }
        });

        findViewById(R.id.button_video_back).setOnClickListener(view -> handleBack());
        findViewById(R.id.button_video_close).setOnClickListener(view -> requestClose());
        playButton.setOnClickListener(view -> togglePlayback());
        modifyButton.setOnClickListener(view -> {
            pausePlayback();
            toolbar.setVisibility(
                    toolbar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            editor.setTool(AnnotationEditorView.Tool.SELECT);
        });
        findViewById(R.id.video_tool_select).setOnClickListener(view -> {
            pausePlayback();
            editor.setTool(AnnotationEditorView.Tool.SELECT);
        });
        findViewById(R.id.video_tool_rectangle).setOnClickListener(view -> {
            pausePlayback();
            editor.setTool(AnnotationEditorView.Tool.RECTANGLE);
        });
        findViewById(R.id.video_tool_arrow).setOnClickListener(view -> {
            pausePlayback();
            editor.setTool(AnnotationEditorView.Tool.ARROW);
        });
        findViewById(R.id.video_tool_text).setOnClickListener(view -> {
            pausePlayback();
            String selected = editor.getSelectedText();
            if (selected == null) {
                editor.setTool(AnnotationEditorView.Tool.TEXT);
            } else {
                showTextInput(0f, 0f, selected);
            }
        });
        findViewById(R.id.video_tool_color).setOnClickListener(view -> {
            pausePlayback();
            showColorPicker();
        });
        findViewById(R.id.video_tool_duration).setOnClickListener(view -> {
            pausePlayback();
            showDurationEditor();
        });
        findViewById(R.id.video_tool_music).setOnClickListener(view ->
                showMusicOptions());
        findViewById(R.id.video_tool_mosaic).setOnClickListener(view -> {
            pausePlayback();
            editor.setTool(AnnotationEditorView.Tool.valueOf("MOSAIC"));
        });
        findViewById(R.id.video_tool_rotate).setOnClickListener(view -> rotateVideo());
        findViewById(R.id.video_tool_crop).setOnClickListener(
                view -> startVideoCrop());
        findViewById(R.id.video_tool_trim).setOnClickListener(view -> showTrimEditor());
        findViewById(R.id.video_tool_undo).setOnClickListener(view -> {
            pausePlayback();
            editor.undo();
        });
        findViewById(R.id.button_video_crop_reset).setOnClickListener(
                view -> cropOverlay.resetCrop());
        findViewById(R.id.button_video_crop_cancel).setOnClickListener(
                view -> finishVideoCrop(false));
        findViewById(R.id.button_video_crop_apply).setOnClickListener(
                view -> applyVideoCrop());
        saveButton.setOnClickListener(view -> exportCurrent(true, null));
        shareButton.setOnClickListener(view -> showShareTargets());
        findViewById(R.id.button_cancel_export).setOnClickListener(view -> cancelExport());

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser || videoDurationMs <= 0L) {
                    return;
                }
                long position = Math.round(
                        videoDurationMs * (progress / (double) bar.getMax()));
                if (player != null) {
                    player.seekTo(position);
                }
                updateTimeline(position);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                userSeeking = true;
                pausePlayback();
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                userSeeking = false;
            }
        });
    }

    private boolean prepareCanvasAndDuration() {
        int width = 0;
        int height = 0;
        int rotation = 0;
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(this, sourceUri);
            width = parsePositive(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            height = parsePositive(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            rotation = parsePositive(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (videoDurationMs <= 0L) {
                videoDurationMs = parsePositiveLong(retriever.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION));
            }
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // 无需处理释放异常。
            }
        }
        if (width <= 0 || height <= 0 || videoDurationMs <= 0L) {
            return false;
        }
        if (rotation == 90 || rotation == 270) {
            int swap = width;
            width = height;
            height = swap;
        }
        double scale = Math.min(1d, 1920d / Math.max(width, height));
        int canvasWidth = Math.max(1, (int) Math.round(width * scale));
        int canvasHeight = Math.max(1, (int) Math.round(height * scale));
        try {
            transparentCanvas = Bitmap.createBitmap(
                    canvasWidth, canvasHeight, Bitmap.Config.ARGB_8888);
        } catch (RuntimeException | OutOfMemoryError error) {
            return false;
        }
        editor.setBitmap(transparentCanvas);
        editor.setVideoTimeline(videoDurationMs, 0L);
        updateVideoCropAspect();
        trimStartMs = 0L;
        trimEndMs = videoDurationMs;
        updateTimeline(0L);
        return true;
    }

    private void loadProject() {
        VideoEditStore.Project project = VideoEditStore.load(this, sourceUri);
        editor.importAnnotationsJson(project.annotationsJson);
        backgroundMusicUri = project.musicUri;
        lastOutputUri = project.outputUri;
        rotationDegrees = normalizeRotation(project.rotationDegrees);
        trimStartMs = Math.max(0L, Math.min(videoDurationMs, project.trimStartMs));
        long storedTrimEnd = project.trimEndMs == Long.MAX_VALUE
                ? videoDurationMs : project.trimEndMs;
        trimEndMs = Math.max(trimStartMs + 1L, Math.min(videoDurationMs, storedTrimEnd));
        if (trimStartMs >= videoDurationMs || trimEndMs > videoDurationMs) {
            trimStartMs = 0L;
            trimEndMs = videoDurationMs;
        }
        cropLeft = project.cropLeft;
        cropTop = project.cropTop;
        cropRight = project.cropRight;
        cropBottom = project.cropBottom;
        cropOverlay.setCropNormalized(
                cropLeft, cropTop, cropRight, cropBottom);
        backgroundMusicName = displayName(backgroundMusicUri);
        updateMusicStatus();
        updateTransformStatus();
        applyPreviewRotation();
        updateVideoCropGuide();
        projectDirty = false;
        if (lastOutputUri != null) {
            setOutputResult(lastOutputUri);
        }
    }

    private void preparePlayer() {
        AudioAttributes playbackAudioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(playbackAudioAttributes, true)
                .build();
        // 明确恢复播放器自身音量并处理耳机拔出，避免前一次静音状态或音频焦点
        // 仍被其他应用占用时出现“画面可播但听不到声音”。
        player.setVolume(1f);
        player.setHandleAudioBecomingNoisy(true);
        playerView.setPlayer(player);
        player.setMediaItem(MediaItem.fromUri(sourceUri));
        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                playButton.setText(isPlaying ? R.string.pause : R.string.play);
                editor.setEnabled(!isPlaying && !busy && !croppingVideo);
                mainHandler.removeCallbacks(progressTick);
                mainHandler.post(progressTick);
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState == Player.STATE_ENDED) {
                    player.seekTo(0L);
                    updateTimeline(0L);
                } else if (playbackState == Player.STATE_READY
                        && player.getDuration() != C.TIME_UNSET
                        && player.getDuration() > 0L
                        && player.getDuration() != videoDurationMs) {
                    videoDurationMs = player.getDuration();
                    trimStartMs = Math.min(trimStartMs, Math.max(0L, videoDurationMs - 1L));
                    trimEndMs = Math.max(
                            trimStartMs + 1L, Math.min(trimEndMs, videoDurationMs));
                    editor.setVideoTimeline(
                            videoDurationMs,
                            Math.min(player.getCurrentPosition(), videoDurationMs));
                    updateTransformStatus();
                }
                if (playbackState == Player.STATE_READY) {
                    warnIfAudioTrackMissing();
                }
            }

            @Override
            public void onTracksChanged(@NonNull Tracks tracks) {
                tracksInitialized = true;
                selectedAudioTrack = hasSelectedAudioTrack(tracks);
                Log.i(TAG, "播放器轨道已更新：audioSelected=" + selectedAudioTrack
                        + ", groups=" + tracks.getGroups().size());
                if (selectedAudioTrack) {
                    missingAudioWarningShown = false;
                }
                warnIfAudioTrackMissing();
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                Log.e(TAG, "视频播放失败：" + error.getErrorCodeName(), error);
                Toast.makeText(
                        VideoEditorActivity.this,
                        getString(R.string.video_playback_failed, error.getErrorCodeName()),
                        Toast.LENGTH_LONG).show();
            }
        });
        player.prepare();
        mainHandler.post(progressTick);
    }

    private void togglePlayback() {
        if (busy || player == null) {
            return;
        }
        if (player.isPlaying()) {
            player.pause();
        } else {
            warnIfMediaVolumeMuted();
            editor.setTool(AnnotationEditorView.Tool.SELECT);
            player.play();
        }
    }

    private static boolean hasSelectedAudioTrack(@NonNull Tracks tracks) {
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO) {
                continue;
            }
            for (int index = 0; index < group.length; index++) {
                if (group.isTrackSelected(index)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void warnIfAudioTrackMissing() {
        if (!tracksInitialized
                || selectedAudioTrack
                || missingAudioWarningShown
                || player == null
                || player.getPlaybackState() != Player.STATE_READY) {
            return;
        }
        missingAudioWarningShown = true;
        Toast.makeText(this, R.string.video_audio_track_missing, Toast.LENGTH_LONG).show();
    }

    private void warnIfMediaVolumeMuted() {
        AudioManager audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audioManager == null
                || audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) {
            mutedVolumeWarningShown = false;
            return;
        }
        if (!mutedVolumeWarningShown) {
            mutedVolumeWarningShown = true;
            Log.w(TAG, "系统媒体音量为 0，视频音轨已加载但当前不可听");
            Toast.makeText(this, R.string.video_media_volume_muted, Toast.LENGTH_LONG).show();
        }
    }

    private void pausePlayback() {
        if (player != null && player.isPlaying()) {
            player.pause();
        }
    }

    private void updateTimeline(long positionMs) {
        long safePosition = Math.max(0L, Math.min(videoDurationMs, positionMs));
        if (!userSeeking && videoDurationMs > 0L) {
            seekBar.setProgress((int) Math.round(
                    seekBar.getMax() * (safePosition / (double) videoDurationMs)));
        }
        timeView.setText(getString(
                R.string.video_time_format,
                formatTime(safePosition),
                formatTime(videoDurationMs)));
        if (editor != null && editor.isVideoTimelineEnabled()) {
            editor.setCurrentTimeMs(safePosition);
        }
    }

    private void showTextInput(float imageX, float imageY, @Nullable String existingText) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.input_text_hint);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        input.setPadding(dp(22), dp(8), dp(22), dp(8));
        if (existingText != null) {
            input.setText(existingText);
            input.selectAll();
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.input_text_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty()) {
                        Toast.makeText(this, R.string.name_empty, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (existingText == null) {
                        editor.addText(value, imageX, imageY);
                    } else {
                        editor.updateSelectedText(value);
                    }
                    dialog.dismiss();
                }));
        dialog.show();
        input.requestFocus();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
    }

    private void showColorPicker() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), 0);
        GridLayout swatches = new GridLayout(this);
        swatches.setColumnCount(4);
        EditText hex = new EditText(this);
        hex.setSingleLine(true);
        hex.setHint(R.string.color_hex_hint);
        hex.setText(String.format(Locale.ROOT, "#%08X", editor.getAnnotationColor()));
        hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(9)});
        int[] colors = {
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.WHITE, Color.BLACK
        };
        for (int color : colors) {
            View swatch = new View(this);
            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.width = dp(54);
            params.height = dp(48);
            params.setMargins(dp(4), dp(4), dp(4), dp(4));
            swatch.setLayoutParams(params);
            swatch.setBackgroundColor(color);
            swatch.setOnClickListener(view ->
                    hex.setText(String.format(Locale.ROOT, "#%08X", color)));
            swatches.addView(swatch);
        }
        content.addView(swatches);
        content.addView(hex);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.choose_color)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                    try {
                        editor.setAnnotationColor(
                                Color.parseColor(hex.getText().toString().trim()));
                        dialog.dismiss();
                    } catch (IllegalArgumentException error) {
                        Toast.makeText(this, R.string.invalid_color, Toast.LENGTH_SHORT).show();
                    }
                }));
        dialog.show();
    }

    private void showDurationEditor() {
        AnnotationEditorView.AnnotationTimeRange range = editor.getSelectedTimeRange();
        if (range == null) {
            Toast.makeText(this, R.string.annotation_not_selected, Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(8), dp(24), 0);
        EditText start = durationInput(
                R.string.annotation_start_ms, Long.toString(range.getStartMs()));
        EditText end = durationInput(
                R.string.annotation_end_ms, Long.toString(range.getEndMs()));
        content.addView(start);
        content.addView(end);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.annotation_duration_title)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                    try {
                        long startMs = Long.parseLong(start.getText().toString().trim());
                        long endMs = Long.parseLong(end.getText().toString().trim());
                        if (!editor.setSelectedTimeRange(startMs, endMs)) {
                            throw new IllegalArgumentException();
                        }
                        dialog.dismiss();
                    } catch (IllegalArgumentException error) {
                        Toast.makeText(
                                this, R.string.annotation_time_invalid, Toast.LENGTH_LONG).show();
                    }
                }));
        dialog.show();
    }

    private EditText durationInput(int hint, String value) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(value);
        input.setSelectAllOnFocus(true);
        return input;
    }

    private void showMusicOptions() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(8));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.background_music)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .create();
        addActionButton(
                content,
                backgroundMusicUri == null ? R.string.choose_music : R.string.replace_music,
                "video_choose_music",
                () -> {
                    dialog.dismiss();
                    musicPicker.launch(new String[]{"audio/*"});
                });
        if (backgroundMusicUri != null) {
            addActionButton(content, R.string.remove_music, "video_remove_music", () -> {
                dialog.dismiss();
                backgroundMusicUri = null;
                backgroundMusicName = null;
                projectDirty = true;
                updateMusicStatus();
            });
        }
        dialog.show();
    }

    private void onMusicPicked(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // 部分提供器不支持持久授权；当前会话仍可继续，导出失败时给出明确提示。
        }
        backgroundMusicUri = uri;
        backgroundMusicName = displayName(uri);
        projectDirty = true;
        updateMusicStatus();
    }

    private void updateMusicStatus() {
        if (backgroundMusicUri == null) {
            musicStatus.setText(R.string.music_not_selected);
        } else {
            String name = TextUtils.isEmpty(backgroundMusicName)
                    ? backgroundMusicUri.getLastPathSegment() : backgroundMusicName;
            musicStatus.setText(getString(R.string.music_selected, name));
        }
    }

    private void rotateVideo() {
        if (busy) {
            return;
        }
        pausePlayback();
        rotationDegrees = (rotationDegrees + 90) % 360;
        projectDirty = true;
        updateVideoCropAspect();
        applyPreviewRotation();
        updateTransformStatus();
        Toast.makeText(
                this,
                getString(R.string.video_rotation_updated, rotationDegrees),
                Toast.LENGTH_SHORT).show();
    }

    private void applyPreviewRotation() {
        if (previewContainer == null || playerView == null || editor == null) {
            return;
        }
        previewContainer.post(() -> {
            if (released || previewContainer == null) {
                return;
            }
            float scale = 1f;
            if (rotationDegrees == 90 || rotationDegrees == 270) {
                int width = previewContainer.getWidth();
                int height = previewContainer.getHeight();
                if (width > 0 && height > 0) {
                    scale = Math.min(width / (float) height, height / (float) width);
                }
            }
            playerView.setRotation(rotationDegrees);
            editor.setRotation(rotationDegrees);
            cropOverlay.setRotation(rotationDegrees);
            playerView.setScaleX(scale);
            playerView.setScaleY(scale);
            editor.setScaleX(scale);
            editor.setScaleY(scale);
            cropOverlay.setScaleX(scale);
            cropOverlay.setScaleY(scale);
        });
    }

    private void startVideoCrop() {
        if (busy || transparentCanvas == null) {
            return;
        }
        pausePlayback();
        editor.setTool(AnnotationEditorView.Tool.SELECT);
        editor.resetViewport();
        updateVideoCropAspect();
        cropOverlay.setCropNormalized(
                cropLeft, cropTop, cropRight, cropBottom);
        croppingVideo = true;
        cropOverlay.setGuideMode(false);
        cropOverlay.setEnabled(true);
        cropOverlay.setVisibility(View.VISIBLE);
        cropActions.setVisibility(View.VISIBLE);
        editor.setEnabled(false);
        setEnabledRecursively(toolbar, false);
        playButton.setEnabled(false);
        modifyButton.setEnabled(false);
        saveButton.setEnabled(false);
        shareButton.setEnabled(false);
        seekBar.setEnabled(false);
        Toast.makeText(this, R.string.crop_drag_hint, Toast.LENGTH_LONG).show();
    }

    private void applyVideoCrop() {
        if (!croppingVideo || transparentCanvas == null) {
            return;
        }
        RectF crop = cropOverlay.getCropNormalized();
        int orientedWidth = transparentCanvas.getWidth();
        int orientedHeight = transparentCanvas.getHeight();
        if (crop.width() * orientedWidth < 16f
                || crop.height() * orientedHeight < 16f) {
            Toast.makeText(
                    this, R.string.video_crop_too_small, Toast.LENGTH_LONG).show();
            return;
        }
        boolean changed = Math.abs(cropLeft - crop.left) > 0.0005f
                || Math.abs(cropTop - crop.top) > 0.0005f
                || Math.abs(cropRight - crop.right) > 0.0005f
                || Math.abs(cropBottom - crop.bottom) > 0.0005f;
        cropLeft = crop.left;
        cropTop = crop.top;
        cropRight = crop.right;
        cropBottom = crop.bottom;
        if (changed) {
            projectDirty = true;
        }
        finishVideoCrop(true);
        updateTransformStatus();
        Toast.makeText(
                this,
                changed ? R.string.video_crop_applied : R.string.crop_unchanged,
                Toast.LENGTH_SHORT).show();
    }

    private void finishVideoCrop(boolean applied) {
        if (!croppingVideo) {
            return;
        }
        croppingVideo = false;
        cropOverlay.setEnabled(false);
        cropActions.setVisibility(View.GONE);
        if (!applied) {
            cropOverlay.setCropNormalized(
                    cropLeft, cropTop, cropRight, cropBottom);
        }
        updateVideoCropGuide();
        setEnabledRecursively(toolbar, !busy);
        playButton.setEnabled(!busy);
        modifyButton.setEnabled(!busy);
        saveButton.setEnabled(!busy);
        shareButton.setEnabled(!busy);
        seekBar.setEnabled(!busy);
        editor.setEnabled(!busy && (player == null || !player.isPlaying()));
    }

    private void updateVideoCropGuide() {
        cropOverlay.setGuideMode(true);
        cropOverlay.setEnabled(false);
        cropOverlay.setVisibility(isFullCrop() ? View.GONE : View.VISIBLE);
    }

    private void updateVideoCropAspect() {
        if (cropOverlay == null || transparentCanvas == null
                || transparentCanvas.getHeight() <= 0) {
            return;
        }
        float aspectRatio = transparentCanvas.getWidth()
                / (float) transparentCanvas.getHeight();
        cropOverlay.setContentAspectRatio(aspectRatio);
    }

    private void showTrimEditor() {
        if (busy || videoDurationMs <= 0L) {
            return;
        }
        pausePlayback();
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(8), dp(24), 0);
        EditText start = durationInput(
                R.string.video_trim_start_ms, Long.toString(trimStartMs));
        EditText end = durationInput(
                R.string.video_trim_end_ms, Long.toString(trimEndMs));
        content.addView(start);
        content.addView(end);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.video_trim_title)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.video_trim_reset, null)
                .setPositiveButton(R.string.confirm, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(button -> {
                trimStartMs = 0L;
                trimEndMs = videoDurationMs;
                projectDirty = true;
                updateTransformStatus();
                if (player != null) {
                    player.seekTo(0L);
                }
                updateTimeline(0L);
                dialog.dismiss();
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                try {
                    long requestedStart = Long.parseLong(start.getText().toString().trim());
                    long requestedEnd = Long.parseLong(end.getText().toString().trim());
                    if (requestedStart < 0L
                            || requestedEnd > videoDurationMs
                            || requestedEnd - requestedStart < 100L) {
                        throw new IllegalArgumentException();
                    }
                    trimStartMs = requestedStart;
                    trimEndMs = requestedEnd;
                    projectDirty = true;
                    updateTransformStatus();
                    if (player != null) {
                        player.seekTo(trimStartMs);
                    }
                    updateTimeline(trimStartMs);
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.video_trim_updated,
                                    formatTime(trimStartMs),
                                    formatTime(trimEndMs)),
                            Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                } catch (IllegalArgumentException error) {
                    Toast.makeText(
                            this, R.string.video_trim_invalid, Toast.LENGTH_LONG).show();
                }
            });
        });
        dialog.show();
    }

    private void updateTransformStatus() {
        if (transformStatus == null || videoDurationMs <= 0L) {
            return;
        }
        transformStatus.setText(getString(
                R.string.video_transform_status,
                rotationDegrees,
                formatTime(trimStartMs),
                formatTime(trimEndMs),
                isFullCrop()
                        ? getString(R.string.video_crop_full)
                        : getString(R.string.video_crop_custom)));
    }

    private void exportCurrent(boolean notifyUser, @Nullable Consumer<Uri> completion) {
        if (busy || player == null) {
            return;
        }
        pausePlayback();
        final String annotationsJson = editor.exportAnnotationsJson();
        final long savedRevision = editor.getRevision();
        setBusy(true);
        exportProgress.setProgress(0);
        exportStatus.setText(getString(R.string.exporting_video, 0));
        exportManager = VideoExportManager.exportVideo(
                this,
                sourceUri,
                sourceName,
                annotationsJson,
                backgroundMusicUri,
                rotationDegrees,
                trimStartMs,
                trimEndMs,
                cropLeft,
                cropTop,
                cropRight,
                cropBottom,
                new VideoExportManager.Callback() {
                    @Override
                    public void onProgress(int percent) {
                        if (released) {
                            return;
                        }
                        exportProgress.setProgress(percent);
                        exportStatus.setText(getString(R.string.exporting_video, percent));
                    }

                    @Override
                    public void onCompleted(@NonNull Uri uri) {
                        if (released) {
                            return;
                        }
                        exportManager = null;
                        lastOutputUri = uri;
                        boolean stored = VideoEditStore.save(
                                VideoEditorActivity.this,
                                sourceUri,
                                annotationsJson,
                                backgroundMusicUri,
                                uri,
                                rotationDegrees,
                                trimStartMs,
                                trimEndMs,
                                cropLeft,
                                cropTop,
                                cropRight,
                                cropBottom);
                        editor.markSaved(savedRevision);
                        projectDirty = !stored;
                        setOutputResult(uri);
                        setBusy(false);
                        if (notifyUser) {
                            Toast.makeText(
                                    VideoEditorActivity.this,
                                    stored
                                            ? R.string.export_video_success
                                            : R.string.project_state_save_failed,
                                    Toast.LENGTH_LONG).show();
                        }
                        if (completion != null) {
                            completion.accept(uri);
                        }
                    }

                    @Override
                    public void onError(@NonNull Throwable error) {
                        if (released) {
                            return;
                        }
                        exportManager = null;
                        setBusy(false);
                        Toast.makeText(
                                VideoEditorActivity.this,
                                getString(R.string.export_video_failed, safeMessage(error)),
                                Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void setOutputResult(@NonNull Uri uri) {
        Intent result = new Intent();
        result.setData(uri);
        result.putExtra(EXTRA_OUTPUT_URI, uri.toString());
        long callerRecordId = getIntent().getLongExtra(
                EXTRA_CALLER_RECORD_ID,
                -1L);
        if (callerRecordId > 0L) {
            result.putExtra(EXTRA_CALLER_RECORD_ID, callerRecordId);
        }
        result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        setResult(RESULT_OK, result);
    }

    private void cancelExport() {
        if (exportManager == null) {
            return;
        }
        exportManager.cancel();
        exportManager = null;
        setBusy(false);
        Toast.makeText(this, R.string.export_cancelled, Toast.LENGTH_SHORT).show();
    }

    private void showShareTargets() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(8));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.share_media_title)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .create();
        addActionButton(content, R.string.save_local, "video_share_local", () -> {
            dialog.dismiss();
            exportCurrent(true, null);
        });
        addActionButton(content, R.string.share_bluetooth, "video_share_bluetooth", () -> {
            dialog.dismiss();
            sharePrepared(ShareHelper.Target.BLUETOOTH);
        });
        addActionButton(content, R.string.share_wechat, "video_share_wechat", () -> {
            dialog.dismiss();
            sharePrepared(ShareHelper.Target.WECHAT);
        });
        addActionButton(content, R.string.share_wecom, "video_share_wecom", () -> {
            dialog.dismiss();
            sharePrepared(ShareHelper.Target.WECOM);
        });
        addActionButton(content, R.string.share_other, "video_share_other", () -> {
            dialog.dismiss();
            sharePrepared(ShareHelper.Target.OTHER);
        });
        dialog.show();
    }

    private void sharePrepared(ShareHelper.Target target) {
        if (!hasUnsavedChanges()) {
            ShareHelper.share(this, lastOutputUri == null ? sourceUri : lastOutputUri, target);
            return;
        }
        exportCurrent(false, uri -> ShareHelper.share(this, uri, target));
    }

    private void addActionButton(
            LinearLayout parent, int textResource, String renameKey, Runnable action) {
        AppCompatButton button = new AppCompatButton(this);
        button.setText(textResource);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setMinHeight(dp(52));
        button.setOnClickListener(view -> action.run());
        LabelRenameHelper.attach(this, button, renameKey, 14);
        parent.addView(button, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void attachRenamableLabels() {
        attachLabel(R.id.video_editor_title, "video_editor_title", 18);
        attachLabel(R.id.button_video_play, "video_play", 10);
        attachLabel(R.id.video_tool_select, "video_tool_select", 12);
        attachLabel(R.id.video_tool_rectangle, "video_tool_rectangle", 10);
        attachLabel(R.id.video_tool_arrow, "video_tool_arrow", 10);
        attachLabel(R.id.video_tool_text, "video_tool_text", 10);
        attachLabel(R.id.video_tool_color, "video_tool_color", 10);
        attachLabel(R.id.video_tool_duration, "video_tool_duration", 12);
        attachLabel(R.id.video_tool_music, "video_tool_music", 12);
        attachLabel(R.id.video_tool_mosaic, "video_tool_mosaic", 12);
        attachLabel(R.id.video_tool_rotate, "video_tool_rotate", 12);
        attachLabel(R.id.video_tool_crop, "video_tool_crop", 12);
        attachLabel(R.id.video_tool_trim, "video_tool_trim", 12);
        attachLabel(R.id.video_tool_undo, "video_tool_undo", 10);
        attachLabel(R.id.button_video_crop_reset, "video_crop_reset", 10);
        attachLabel(R.id.button_video_crop_cancel, "video_crop_cancel", 10);
        attachLabel(R.id.button_video_crop_apply, "video_crop_apply", 12);
        attachLabel(R.id.button_video_modify, "video_modify", 10);
        attachLabel(R.id.button_video_save, "video_save", 10);
        attachLabel(R.id.button_video_share, "video_share", 10);
        attachLabel(R.id.button_cancel_export, "video_cancel_export", 12);
    }

    private void attachLabel(int id, String key, int maxLength) {
        LabelRenameHelper.attach(this, (TextView) findViewById(id), key, maxLength);
    }

    private boolean hasUnsavedChanges() {
        return projectDirty || (editor != null && editor.hasUnsavedChanges());
    }

    private void handleBack() {
        if (busy) {
            return;
        }
        if (croppingVideo) {
            finishVideoCrop(false);
            return;
        }
        if (toolbar.getVisibility() == View.VISIBLE
                && editor.getTool() != AnnotationEditorView.Tool.SELECT) {
            editor.setTool(AnnotationEditorView.Tool.SELECT);
        } else if (toolbar.getVisibility() == View.VISIBLE) {
            toolbar.setVisibility(View.GONE);
        } else {
            requestClose();
        }
    }

    private void requestClose() {
        if (busy) {
            return;
        }
        if (croppingVideo) {
            finishVideoCrop(false);
        }
        pausePlayback();
        if (!hasUnsavedChanges()) {
            finish();
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.unsaved_title)
                .setMessage(R.string.video_unsaved_message)
                .setNegativeButton(R.string.continue_editing, null)
                .setNeutralButton(R.string.discard, (ignored, which) -> finish())
                .setPositiveButton(R.string.save, null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                    dialog.dismiss();
                    exportCurrent(true, uri -> finish());
                }));
        dialog.show();
    }

    @Override
    public void onBackPressed() {
        requestClose();
    }

    private void setBusy(boolean value) {
        busy = value;
        exportContainer.setVisibility(value ? View.VISIBLE : View.GONE);
        setEnabledRecursively(toolbar, !value && !croppingVideo);
        playButton.setEnabled(!value && !croppingVideo);
        modifyButton.setEnabled(!value && !croppingVideo);
        saveButton.setEnabled(!value && !croppingVideo);
        shareButton.setEnabled(!value && !croppingVideo);
        seekBar.setEnabled(!value && !croppingVideo);
        editor.setEnabled(!value
                && !croppingVideo
                && (player == null || !player.isPlaying()));
        cropOverlay.setEnabled(!value && croppingVideo);
    }

    private static void setEnabledRecursively(View view, boolean enabled) {
        view.setEnabled(enabled);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                setEnabledRecursively(group.getChildAt(index), enabled);
            }
        }
    }

    @Nullable
    private String displayName(@Nullable Uri uri) {
        if (uri == null) {
            return null;
        }
        try (Cursor cursor = getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    return cursor.getString(column);
                }
            }
        } catch (RuntimeException ignored) {
            // URI末段作为回退名称。
        }
        return uri.getLastPathSegment();
    }

    private static String formatTime(long millis) {
        long totalSeconds = Math.max(0L, millis) / 1_000L;
        long hours = totalSeconds / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;
        long seconds = totalSeconds % 60L;
        return hours > 0L
                ? String.format(Locale.CHINA, "%02d:%02d:%02d", hours, minutes, seconds)
                : String.format(Locale.CHINA, "%02d:%02d", minutes, seconds);
    }

    private static int parsePositive(@Nullable String value) {
        try {
            return Math.max(0, Integer.parseInt(value));
        } catch (RuntimeException error) {
            return 0;
        }
    }

    private static int normalizeRotation(int rotation) {
        int normalized = rotation % 360;
        if (normalized < 0) {
            normalized += 360;
        }
        return (normalized / 90) * 90;
    }

    private boolean isFullCrop() {
        return cropLeft < 0.0005f
                && cropTop < 0.0005f
                && cropRight > 0.9995f
                && cropBottom > 0.9995f;
    }

    private static long parsePositiveLong(@Nullable String value) {
        try {
            return Math.max(0L, Long.parseLong(value));
        } catch (RuntimeException error) {
            return 0L;
        }
    }

    private static String safeMessage(Throwable error) {
        return TextUtils.isEmpty(error.getMessage())
                ? error.getClass().getSimpleName() : error.getMessage();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onStop() {
        pausePlayback();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        released = true;
        mainHandler.removeCallbacksAndMessages(null);
        if (exportManager != null) {
            exportManager.cancel();
            exportManager = null;
        }
        if (playerView != null) {
            playerView.setPlayer(null);
        }
        if (player != null) {
            player.release();
            player = null;
        }
        if (editor != null) {
            editor.setListener(null);
        }
        if (transparentCanvas != null && !transparentCanvas.isRecycled()) {
            transparentCanvas.recycle();
            transparentCanvas = null;
        }
        super.onDestroy();
    }
}
