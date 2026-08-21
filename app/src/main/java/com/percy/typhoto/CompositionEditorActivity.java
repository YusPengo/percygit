package com.percy.typhoto;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.util.UnstableApi;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 多张照片拼图和多个视频顺序拼接共用的可视化布局编辑页。 */
@OptIn(markerClass = UnstableApi.class)
public final class CompositionEditorActivity extends AppCompatActivity {
    public static final String EXTRA_SOURCE_URIS = "composition_source_uris";
    public static final String EXTRA_MEDIA_KIND = "composition_media_kind";
    public static final String EXTRA_OUTPUT_URI = "composition_output_uri";
    public static final String KIND_PHOTO = "photo";
    public static final String KIND_VIDEO = "video";

    private static final String STATE_ORDERED_URIS = "composition_state_ordered_uris";
    private static final String STATE_MODE = "composition_state_mode";
    private static final String STATE_ZOOM = "composition_state_zoom";
    private static final String STATE_PAN_X = "composition_state_pan_x";
    private static final String STATE_PAN_Y = "composition_state_pan_y";
    private static final String STATE_SELECTED_INDEX = "composition_state_selected_index";

    private final ExecutorService previewExecutor = Executors.newSingleThreadExecutor();

    private CompositionPreviewView preview;
    private TextView title;
    private TextView instruction;
    private TextView selectionStatus;
    private TextView horizontalButton;
    private TextView verticalButton;
    private TextView gridButton;
    private TextView moveBeforeButton;
    private TextView moveAfterButton;
    private TextView resetButton;
    private TextView cancelButton;
    private TextView saveButton;
    private View backButton;
    private View progressContainer;
    private ProgressBar progressBar;
    private TextView progressStatus;
    private ArrayList<Uri> sourceUris;
    private boolean isPhoto;
    private boolean loadingPreviews = true;
    private boolean saving;
    private boolean destroyed;
    private CompositionLayoutConfig.Mode restoredMode =
            CompositionLayoutConfig.Mode.GRID;
    private List<CompositionLayoutConfig.ItemTransform> restoredTransforms =
            new ArrayList<>();
    private int restoredSelectedIndex;
    private int requestedOrientationBeforeSave =
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private VideoConcatManager activeVideoExport;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sourceUris = readSourceUris();
        isPhoto = KIND_PHOTO.equals(getIntent().getStringExtra(EXTRA_MEDIA_KIND));
        restoreEditorState(savedInstanceState);
        int maximumCount = PhotoCollageManager.MAX_PHOTO_COUNT;
        if (sourceUris.size() < 2 || sourceUris.size() > maximumCount) {
            Toast.makeText(
                    this,
                    isPhoto
                            ? R.string.composition_photo_count_error
                            : R.string.composition_video_count_error,
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        setContentView(R.layout.activity_composition_editor);
        UiInsets.applySafeDrawing(findViewById(R.id.composition_root));
        bindViews();
        configureUi();
        loadPreviews();
    }

    private void bindViews() {
        preview = findViewById(R.id.composition_preview);
        title = findViewById(R.id.composition_title);
        instruction = findViewById(R.id.composition_instruction);
        selectionStatus = findViewById(R.id.composition_selection_status);
        horizontalButton = findViewById(R.id.button_composition_horizontal);
        verticalButton = findViewById(R.id.button_composition_vertical);
        gridButton = findViewById(R.id.button_composition_grid);
        moveBeforeButton = findViewById(R.id.button_composition_before);
        moveAfterButton = findViewById(R.id.button_composition_after);
        resetButton = findViewById(R.id.button_composition_reset);
        cancelButton = findViewById(R.id.button_composition_cancel);
        saveButton = findViewById(R.id.button_composition_save);
        backButton = findViewById(R.id.button_composition_back);
        progressContainer = findViewById(R.id.composition_progress_container);
        progressBar = findViewById(R.id.composition_progress);
        progressStatus = findViewById(R.id.composition_progress_status);
    }

    private void configureUi() {
        title.setText(isPhoto
                ? R.string.composition_photo_title
                : R.string.composition_video_title);
        instruction.setText(isPhoto
                ? R.string.composition_photo_instruction
                : R.string.composition_video_instruction);
        saveButton.setText(isPhoto
                ? R.string.composition_save_photo
                : R.string.composition_save_video);

        backButton.setOnClickListener(view -> finishIfAllowed());
        cancelButton.setOnClickListener(view -> finishIfAllowed());
        horizontalButton.setOnClickListener(
                view -> selectMode(CompositionLayoutConfig.Mode.HORIZONTAL));
        verticalButton.setOnClickListener(
                view -> selectMode(CompositionLayoutConfig.Mode.VERTICAL));
        gridButton.setOnClickListener(
                view -> selectMode(CompositionLayoutConfig.Mode.GRID));
        moveBeforeButton.setOnClickListener(view -> preview.moveSelected(-1));
        moveAfterButton.setOnClickListener(view -> preview.moveSelected(1));
        resetButton.setOnClickListener(view -> preview.resetSelectedTransform());
        saveButton.setOnClickListener(view -> saveComposition());
        attachRenameOptions();
        preview.setSelectionListener((selectedIndex, itemCount) -> {
            if (selectedIndex < 0 || itemCount <= 0) {
                selectionStatus.setText(R.string.composition_no_selection);
                moveBeforeButton.setEnabled(false);
                moveAfterButton.setEnabled(false);
                resetButton.setEnabled(false);
                return;
            }
            selectionStatus.setText(getString(
                    R.string.composition_selected_item,
                    selectedIndex + 1,
                    itemCount));
            if (!loadingPreviews && !saving) {
                moveBeforeButton.setEnabled(selectedIndex > 0);
                moveAfterButton.setEnabled(selectedIndex < itemCount - 1);
                resetButton.setEnabled(true);
            }
        });
        selectMode(restoredMode);
        setEditorControlsEnabled(false);
        setNavigationEnabled(true);
        showProgress(true, getString(R.string.composition_loading_preview));
    }

    private void attachRenameOptions() {
        LabelRenameHelper.attach(
                this,
                title,
                isPhoto
                        ? "composition_photo_title"
                        : "composition_video_title",
                28);
        LabelRenameHelper.attach(
                this, horizontalButton, "composition_layout_horizontal", 20);
        LabelRenameHelper.attach(
                this, verticalButton, "composition_layout_vertical", 20);
        LabelRenameHelper.attach(
                this, gridButton, "composition_layout_square", 20);
        LabelRenameHelper.attach(
                this, moveBeforeButton, "composition_move_before", 16);
        LabelRenameHelper.attach(
                this, moveAfterButton, "composition_move_after", 16);
        LabelRenameHelper.attach(
                this, resetButton, "composition_reset_viewport", 20);
        LabelRenameHelper.attach(
                this, cancelButton, "composition_cancel", 16);
        LabelRenameHelper.attach(
                this,
                saveButton,
                isPhoto
                        ? "composition_save_photo"
                        : "composition_save_video",
                24);
    }

    private void loadPreviews() {
        ArrayList<Uri> uris = new ArrayList<>(sourceUris);
        CompositionLayoutConfig initialConfig =
                new CompositionLayoutConfig(restoredMode, restoredTransforms);
        int initialSelectedIndex = restoredSelectedIndex;
        previewExecutor.execute(() -> {
            ArrayList<Bitmap> bitmaps = new ArrayList<>(uris.size());
            for (int index = 0; index < uris.size(); index++) {
                Bitmap bitmap = null;
                try {
                    bitmap = isPhoto
                            ? PhotoRepository.loadEditableBitmap(this, uris.get(index), 720)
                            : loadVideoPreview(uris.get(index), index + 1);
                } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
                    // 单个缩略图失败时使用占位图；实际保存仍会再次验证源媒体。
                }
                if (bitmap == null) {
                    bitmap = createPlaceholder(index + 1);
                }
                bitmaps.add(bitmap);
            }
            runOnUiThread(() -> {
                if (destroyed) {
                    recycleAll(bitmaps);
                    return;
                }
                loadingPreviews = false;
                preview.setItems(
                        uris,
                        bitmaps,
                        isPhoto,
                        initialConfig,
                        initialSelectedIndex);
                selectMode(initialConfig.getMode());
                hideProgress();
                setEditorControlsEnabled(true);
            });
        });
    }

    @Nullable
    private Bitmap loadVideoPreview(Uri uri, int itemNumber) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        Bitmap frame = null;
        try {
            retriever.setDataSource(this, uri);
            int sourceWidth = parsePositive(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int sourceHeight = parsePositive(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rotation = parseInt(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (rotation == 90 || rotation == 270) {
                int swap = sourceWidth;
                sourceWidth = sourceHeight;
                sourceHeight = swap;
            }
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                return createPlaceholder(itemNumber);
            }
            float scale = Math.min(1f, 720f / Math.max(sourceWidth, sourceHeight));
            int targetWidth = Math.max(1, Math.round(sourceWidth * scale));
            int targetHeight = Math.max(1, Math.round(sourceHeight * scale));
            frame = retriever.getScaledFrameAtTime(
                    0L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    targetWidth,
                    targetHeight);
            if (frame == null) {
                return createPlaceholder(itemNumber);
            }
            // getScaledFrameAtTime 已应用视频方向元数据，不能再对 Bitmap 手动旋转。
            return frame;
        } catch (RuntimeException error) {
            if (frame != null && !frame.isRecycled()) {
                frame.recycle();
            }
            return createPlaceholder(itemNumber);
        } finally {
            try {
                retriever.release();
            } catch (IOException | RuntimeException ignored) {
                // 清理失败不影响已取得的独立 Bitmap 或占位图。
            }
        }
    }

    private void selectMode(CompositionLayoutConfig.Mode mode) {
        if (preview != null) {
            preview.setMode(mode);
        }
        updateModeButton(horizontalButton, mode == CompositionLayoutConfig.Mode.HORIZONTAL);
        updateModeButton(verticalButton, mode == CompositionLayoutConfig.Mode.VERTICAL);
        updateModeButton(gridButton, mode == CompositionLayoutConfig.Mode.GRID);
    }

    private void updateModeButton(TextView button, boolean selected) {
        button.setBackgroundResource(
                selected ? R.drawable.bg_primary_button : R.drawable.bg_secondary_button);
        button.setTextColor(getColor(
                selected ? R.color.ty_white : R.color.ty_text_primary));
    }

    private void saveComposition() {
        if (saving || loadingPreviews || destroyed || preview.getItemCount() < 2) {
            return;
        }
        ArrayList<Uri> orderedUris = preview.getOrderedUris();
        CompositionLayoutConfig config = preview.snapshotConfig();
        saving = true;
        lockNavigationForSave();
        setEditorControlsEnabled(false);
        if (isPhoto) {
            showProgress(true, getString(R.string.composition_photo_saving));
            previewExecutor.execute(() -> {
                try {
                    Uri output = PhotoCollageManager.createCollage(
                            this, orderedUris, config);
                    runOnUiThread(() -> finishSuccess(
                            output,
                            R.string.composition_photo_saved));
                } catch (Exception | OutOfMemoryError error) {
                    runOnUiThread(() -> finishFailure(error));
                }
            });
            return;
        }

        showProgress(false, getString(R.string.composition_video_progress, 0));
        try {
            VideoConcatManager manager = VideoConcatManager.startEditedSequence(
                    this,
                    orderedUris,
                    config,
                    new VideoConcatManager.Callback() {
                        @Override
                        public void onProgress(int percent) {
                            if (destroyed || !saving) {
                                return;
                            }
                            progressBar.setProgress(percent);
                            progressStatus.setText(getString(
                                    R.string.composition_video_progress,
                                    percent));
                        }

                        @Override
                        public void onCompleted(@NonNull Uri outputUri) {
                            activeVideoExport = null;
                            finishSuccess(outputUri, R.string.composition_video_saved);
                        }

                        @Override
                        public void onError(@NonNull Throwable error) {
                            activeVideoExport = null;
                            finishFailure(error);
                        }
                    });
            if (saving) {
                activeVideoExport = manager;
            } else {
                // 尺寸校验可能同步失败并已恢复界面，此时不得留下失效任务引用。
                manager.cancel();
            }
        } catch (RuntimeException error) {
            activeVideoExport = null;
            finishFailure(error);
        }
    }

    private void finishSuccess(Uri outputUri, int messageResource) {
        if (destroyed) {
            return;
        }
        saving = false;
        Toast.makeText(this, messageResource, Toast.LENGTH_LONG).show();
        Intent result = new Intent();
        result.setData(outputUri);
        result.putExtra(EXTRA_OUTPUT_URI, outputUri.toString());
        setResult(RESULT_OK, result);
        finish();
    }

    private void finishFailure(Throwable error) {
        if (destroyed) {
            return;
        }
        saving = false;
        hideProgress();
        restoreNavigationAfterFailure();
        setEditorControlsEnabled(true);
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            message = error.getClass().getSimpleName();
        }
        Toast.makeText(
                this,
                getString(R.string.composition_save_failed, message),
                Toast.LENGTH_LONG).show();
    }

    private void setEditorControlsEnabled(boolean enabled) {
        horizontalButton.setEnabled(enabled);
        verticalButton.setEnabled(enabled);
        gridButton.setEnabled(enabled);
        saveButton.setEnabled(enabled);
        preview.setEnabled(enabled);
        if (!enabled) {
            moveBeforeButton.setEnabled(false);
            moveAfterButton.setEnabled(false);
            resetButton.setEnabled(false);
        } else {
            int selected = preview.getSelectedIndex();
            moveBeforeButton.setEnabled(selected > 0);
            moveAfterButton.setEnabled(
                    selected >= 0 && selected < preview.getItemCount() - 1);
            resetButton.setEnabled(selected >= 0);
        }
        float alpha = enabled ? 1f : 0.5f;
        horizontalButton.setAlpha(alpha);
        verticalButton.setAlpha(alpha);
        gridButton.setAlpha(alpha);
        moveBeforeButton.setAlpha(alpha);
        moveAfterButton.setAlpha(alpha);
        resetButton.setAlpha(alpha);
        saveButton.setAlpha(alpha);
    }

    private void setNavigationEnabled(boolean enabled) {
        backButton.setEnabled(enabled);
        cancelButton.setEnabled(enabled);
        backButton.setAlpha(enabled ? 1f : 0.35f);
        cancelButton.setAlpha(enabled ? 1f : 0.5f);
    }

    private void lockNavigationForSave() {
        setNavigationEnabled(false);
        requestedOrientationBeforeSave = getRequestedOrientation();
        try {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        } catch (RuntimeException ignored) {
            // 返回入口仍已禁用；定制系统不支持方向锁定时不允许用户主动退出。
        }
    }

    private void restoreNavigationAfterFailure() {
        setNavigationEnabled(true);
        try {
            setRequestedOrientation(requestedOrientationBeforeSave);
        } catch (RuntimeException ignored) {
            // 保存失败后的编辑仍可继续，方向恢复失败不影响媒体状态。
        }
    }

    private void finishIfAllowed() {
        if (!saving) {
            finish();
        }
    }

    private void showProgress(boolean indeterminate, String status) {
        progressContainer.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(indeterminate);
        if (!indeterminate) {
            progressBar.setProgress(0);
        }
        progressStatus.setText(status);
    }

    private void hideProgress() {
        progressContainer.setVisibility(View.GONE);
        progressStatus.setText("");
    }

    @NonNull
    @SuppressWarnings("deprecation")
    private ArrayList<Uri> readSourceUris() {
        ArrayList<Uri> uris = getIntent().getParcelableArrayListExtra(EXTRA_SOURCE_URIS);
        return uris == null ? new ArrayList<>() : uris;
    }

    private void restoreEditorState(@Nullable Bundle savedInstanceState) {
        restoredTransforms = defaultTransforms(sourceUris.size());
        if (savedInstanceState == null) {
            return;
        }

        ArrayList<String> orderedUriStrings =
                savedInstanceState.getStringArrayList(STATE_ORDERED_URIS);
        if (orderedUriStrings != null && orderedUriStrings.size() == sourceUris.size()) {
            ArrayList<Uri> restoredUris = new ArrayList<>(orderedUriStrings.size());
            for (String value : orderedUriStrings) {
                if (value == null || value.trim().isEmpty()) {
                    restoredUris.clear();
                    break;
                }
                restoredUris.add(Uri.parse(value));
            }
            if (restoredUris.size() == sourceUris.size()) {
                sourceUris = restoredUris;
            }
        }

        String modeName = savedInstanceState.getString(STATE_MODE);
        if (modeName != null) {
            try {
                restoredMode = CompositionLayoutConfig.Mode.valueOf(modeName);
            } catch (IllegalArgumentException ignored) {
                restoredMode = CompositionLayoutConfig.Mode.GRID;
            }
        }

        float[] zoom = savedInstanceState.getFloatArray(STATE_ZOOM);
        float[] panX = savedInstanceState.getFloatArray(STATE_PAN_X);
        float[] panY = savedInstanceState.getFloatArray(STATE_PAN_Y);
        if (zoom != null && panX != null && panY != null
                && zoom.length == sourceUris.size()
                && panX.length == sourceUris.size()
                && panY.length == sourceUris.size()) {
            ArrayList<CompositionLayoutConfig.ItemTransform> transforms =
                    new ArrayList<>(sourceUris.size());
            for (int index = 0; index < sourceUris.size(); index++) {
                transforms.add(new CompositionLayoutConfig.ItemTransform(
                        zoom[index], panX[index], panY[index]));
            }
            restoredTransforms = transforms;
        }
        restoredSelectedIndex = Math.max(
                0,
                Math.min(
                        Math.max(0, sourceUris.size() - 1),
                        savedInstanceState.getInt(STATE_SELECTED_INDEX, 0)));
    }

    @NonNull
    private static List<CompositionLayoutConfig.ItemTransform> defaultTransforms(int count) {
        ArrayList<CompositionLayoutConfig.ItemTransform> transforms =
                new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            transforms.add(new CompositionLayoutConfig.ItemTransform(1f, 0f, 0f));
        }
        return transforms;
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        ArrayList<Uri> orderedUris;
        CompositionLayoutConfig config;
        int selectedIndex;
        if (preview != null && preview.getItemCount() == sourceUris.size()) {
            orderedUris = preview.getOrderedUris();
            config = preview.snapshotConfig();
            selectedIndex = preview.getSelectedIndex();
        } else {
            orderedUris = new ArrayList<>(sourceUris);
            config = new CompositionLayoutConfig(restoredMode, restoredTransforms);
            selectedIndex = restoredSelectedIndex;
        }

        ArrayList<String> uriStrings = new ArrayList<>(orderedUris.size());
        for (Uri uri : orderedUris) {
            uriStrings.add(uri.toString());
        }
        List<CompositionLayoutConfig.ItemTransform> transforms =
                config.getItemTransforms();
        float[] zoom = new float[transforms.size()];
        float[] panX = new float[transforms.size()];
        float[] panY = new float[transforms.size()];
        for (int index = 0; index < transforms.size(); index++) {
            CompositionLayoutConfig.ItemTransform transform = transforms.get(index);
            zoom[index] = transform.getZoom();
            panX[index] = transform.getPanX();
            panY[index] = transform.getPanY();
        }
        outState.putStringArrayList(STATE_ORDERED_URIS, uriStrings);
        outState.putString(STATE_MODE, config.getMode().name());
        outState.putFloatArray(STATE_ZOOM, zoom);
        outState.putFloatArray(STATE_PAN_X, panX);
        outState.putFloatArray(STATE_PAN_Y, panY);
        outState.putInt(STATE_SELECTED_INDEX, selectedIndex);
        super.onSaveInstanceState(outState);
    }

    @NonNull
    private Bitmap createPlaceholder(int number) {
        Bitmap bitmap = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.rgb(48, 52, 59));
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setTextSize(54f);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(
                String.valueOf(number),
                bitmap.getWidth() / 2f,
                bitmap.getHeight() / 2f - (paint.ascent() + paint.descent()) / 2f,
                paint);
        return bitmap;
    }

    private static void recycleAll(List<Bitmap> bitmaps) {
        for (Bitmap bitmap : bitmaps) {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
    }

    private static int parsePositive(@Nullable String value) {
        return Math.max(0, parseInt(value));
    }

    private static int parseInt(@Nullable String value) {
        if (value == null) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (!saving) {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (activeVideoExport != null) {
            activeVideoExport.cancel();
            activeVideoExport = null;
        }
        previewExecutor.shutdownNow();
        if (preview != null) {
            preview.release();
        }
        super.onDestroy();
    }
}
