package com.percy.typhoto;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.AppCompatButton;
import androidx.media3.common.util.UnstableApi;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** 居中的照片编辑弹窗，负责工具栏、保存与分享流程。 */
@OptIn(markerClass = UnstableApi.class)
public final class EditorDialog extends Dialog {
    public static final int REQUEST_BACKGROUND_MUSIC = 43_021;
    private final Activity activity;
    private final PhotoItem photo;
    private final Runnable onSaved;
    private final Consumer<Uri> onSavedUri;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private AnnotationEditorView editor;
    private CropOverlayView cropOverlay;
    private View cropActions;
    private View loading;
    private View toolbar;
    private AppCompatButton modifyButton;
    private AppCompatButton saveButton;
    private AppCompatButton shareButton;
    private TextView musicStatus;
    private TextView durationStatus;
    private TextView loadingText;
    private Bitmap sourceBitmap;
    private Uri lastSavedUri;
    private Uri backgroundMusicUri;
    private String backgroundMusicName;
    private VideoExportManager musicExportManager;
    private long photoDurationMs;
    private boolean musicDirty;
    private boolean durationDirty;
    private boolean croppingPhoto;
    private boolean released;
    private boolean busy;

    public EditorDialog(@NonNull Activity activity, @NonNull PhotoItem photo, Runnable onSaved) {
        this(activity, photo, onSaved, null);
    }

    public EditorDialog(
            @NonNull Activity activity,
            @NonNull PhotoItem photo,
            @Nullable Runnable onSaved,
            @Nullable Consumer<Uri> onSavedUri) {
        super(activity);
        this.activity = activity;
        this.photo = photo;
        this.onSaved = onSaved;
        this.onSavedUri = onSavedUri;
        if (!photo.getUri().equals(photo.getOriginalUri())) {
            lastSavedUri = photo.getUri();
        }
        backgroundMusicUri = PhotoMusicStore.loadMusic(activity, photo.getOriginalUri());
        photoDurationMs = PhotoMusicStore.loadDurationMs(activity, photo.getOriginalUri());
        if (backgroundMusicUri != null) {
            Uri musicOutput = PhotoMusicStore.loadOutput(activity, photo.getOriginalUri());
            if (musicOutput != null) {
                lastSavedUri = musicOutput;
            }
        }
        setOwnerActivity(activity);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_editor);
        setCanceledOnTouchOutside(false);
        UiInsets.applySafeDrawing(findViewById(R.id.editor_root));

        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = activity.getResources().getDisplayMetrics().widthPixels - dp(16);
            params.height = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.92f);
            params.gravity = Gravity.CENTER;
            params.dimAmount = 0.58f;
            window.setAttributes(params);
        }

        editor = findViewById(R.id.editor_canvas);
        cropOverlay = findViewById(R.id.photo_crop_overlay);
        cropActions = findViewById(R.id.photo_crop_actions);
        loading = findViewById(R.id.editor_loading_container);
        toolbar = findViewById(R.id.editor_toolbar);
        modifyButton = findViewById(R.id.button_modify);
        saveButton = findViewById(R.id.button_save);
        shareButton = findViewById(R.id.button_share);
        musicStatus = findViewById(R.id.editor_music_status);
        durationStatus = findViewById(R.id.editor_duration_status);
        loadingText = findViewById(R.id.editor_loading_text);
        TextView title = findViewById(R.id.editor_title);
        TextView fileName = findViewById(R.id.editor_file_name);
        fileName.setText(activity.getString(R.string.file_name, photo.getDisplayName()));
        backgroundMusicName = displayName(backgroundMusicUri);
        updateMusicStatus();
        updateDurationStatus();

        editor.setListener(new AnnotationEditorView.Listener() {
            @Override
            public void onRequestText(float imageX, float imageY) {
                showTextInput(imageX, imageY);
            }

            @Override
            public void onDirtyChanged(boolean dirty) {
                // 保存状态由 editor 自身持有，按钮保持可用。
            }
        });

        findViewById(R.id.button_editor_back).setOnClickListener(view -> handleBack());
        findViewById(R.id.button_editor_close).setOnClickListener(view -> requestClose());
        setOnKeyListener((dialog, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                handleBack();
                return true;
            }
            return false;
        });

        modifyButton.setOnClickListener(view -> {
            boolean show = toolbar.getVisibility() != View.VISIBLE;
            toolbar.setVisibility(show ? View.VISIBLE : View.GONE);
            editor.setTool(AnnotationEditorView.Tool.SELECT);
        });
        findViewById(R.id.tool_select).setOnClickListener(view ->
                editor.setTool(AnnotationEditorView.Tool.SELECT));
        findViewById(R.id.tool_rectangle).setOnClickListener(view ->
                editor.setTool(AnnotationEditorView.Tool.RECTANGLE));
        findViewById(R.id.tool_arrow).setOnClickListener(view ->
                editor.setTool(AnnotationEditorView.Tool.ARROW));
        findViewById(R.id.tool_text).setOnClickListener(view -> {
            String selectedText = editor.getSelectedText();
            if (selectedText == null) {
                editor.setTool(AnnotationEditorView.Tool.TEXT);
            } else {
                showTextInput(0f, 0f, selectedText);
            }
        });
        findViewById(R.id.tool_color).setOnClickListener(view -> showColorPicker());
        findViewById(R.id.tool_music).setOnClickListener(view -> showMusicOptions());
        findViewById(R.id.tool_mosaic).setOnClickListener(view ->
                editor.setTool(AnnotationEditorView.Tool.MOSAIC));
        findViewById(R.id.tool_duration).setOnClickListener(
                view -> showPhotoDurationDialog());
        findViewById(R.id.tool_rotate).setOnClickListener(view -> rotatePhotoClockwise());
        findViewById(R.id.tool_crop).setOnClickListener(view -> startPhotoCrop());
        findViewById(R.id.tool_undo).setOnClickListener(view -> editor.undo());
        findViewById(R.id.button_photo_crop_reset).setOnClickListener(
                view -> cropOverlay.resetCrop());
        findViewById(R.id.button_photo_crop_cancel).setOnClickListener(
                view -> finishPhotoCrop(false));
        findViewById(R.id.button_photo_crop_apply).setOnClickListener(
                view -> applyPhotoCrop());
        saveButton.setOnClickListener(view -> saveCurrent(true, null));
        shareButton.setOnClickListener(view -> showShareTargets());

        attachRenamableLabels(title);
        loadPhoto();

        setOnDismissListener(dialog -> release());
    }

    private void attachRenamableLabels(TextView title) {
        LabelRenameHelper.attach(activity, title, "editor_title");
        LabelRenameHelper.attach(activity, modifyButton, "editor_modify", 10);
        LabelRenameHelper.attach(activity, saveButton, "editor_save", 10);
        LabelRenameHelper.attach(activity, shareButton, "editor_share", 10);
        attachLabel(R.id.tool_select, "tool_select", 12);
        attachLabel(R.id.tool_rectangle, "tool_rectangle", 10);
        attachLabel(R.id.tool_arrow, "tool_arrow", 10);
        attachLabel(R.id.tool_text, "tool_text", 10);
        attachLabel(R.id.tool_color, "tool_color", 10);
        attachLabel(R.id.tool_music, "photo_tool_music", 12);
        attachLabel(R.id.tool_mosaic, "photo_tool_mosaic", 12);
        attachLabel(R.id.tool_duration, "photo_tool_duration", 12);
        attachLabel(R.id.tool_rotate, "photo_tool_rotate", 12);
        attachLabel(R.id.tool_crop, "photo_tool_crop", 12);
        attachLabel(R.id.tool_undo, "tool_undo", 10);
        attachLabel(R.id.button_photo_crop_reset, "photo_crop_reset", 10);
        attachLabel(R.id.button_photo_crop_cancel, "photo_crop_cancel", 10);
        attachLabel(R.id.button_photo_crop_apply, "photo_crop_apply", 12);
    }

    private void attachLabel(int id, String key, int maxLength) {
        TextView textView = findViewById(id);
        LabelRenameHelper.attach(activity, textView, key, maxLength);
    }

    private void loadPhoto() {
        setBusy(true);
        ioExecutor.execute(() -> {
            try {
                Bitmap loaded = PhotoRepository.loadEditableBitmap(
                        activity, photo.getOriginalUri(), 4096);
                String annotations = PhotoRepository.loadAnnotationState(
                        activity, photo.getOriginalUri());
                mainHandler.post(() -> {
                    if (released) {
                        loaded.recycle();
                        return;
                    }
                    sourceBitmap = loaded;
                    editor.setBitmap(loaded);
                    editor.importAnnotationsJson(annotations);
                    sourceBitmap = editor.getWorkingBitmap();
                    updatePhotoCropAspect();
                    setBusy(false);
                });
            } catch (IOException | RuntimeException error) {
                mainHandler.post(() -> {
                    if (released) {
                        return;
                    }
                    setBusy(false);
                    Toast.makeText(activity, R.string.load_photo_failed, Toast.LENGTH_LONG).show();
                    dismiss();
                });
            }
        });
    }

    private void showTextInput(float imageX, float imageY) {
        showTextInput(imageX, imageY, null);
    }

    private void showTextInput(float imageX, float imageY, @Nullable String existingText) {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setHint(R.string.input_text_hint);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        input.setPadding(dp(22), dp(8), dp(22), dp(8));
        if (existingText != null) {
            input.setText(existingText);
            input.selectAll();
        }
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.input_text_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                String text = input.getText().toString().trim();
                if (text.isEmpty()) {
                    Toast.makeText(activity, R.string.name_empty, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (existingText == null) {
                    editor.addText(text, imageX, imageY);
                } else {
                    editor.updateSelectedText(text);
                }
                dialog.dismiss();
            });
            input.requestFocus();
            Window window = dialog.getWindow();
            if (window != null) {
                window.setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.show();
    }

    private void showColorPicker() {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), 0);

        GridLayout swatches = new GridLayout(activity);
        swatches.setColumnCount(4);
        int[] colors = {
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.WHITE, Color.BLACK
        };
        EditText hex = new EditText(activity);
        hex.setSingleLine(true);
        hex.setHint(R.string.color_hex_hint);
        hex.setText(String.format(Locale.ROOT, "#%08X", editor.getAnnotationColor()));
        hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(9)});

        for (int color : colors) {
            View swatch = new View(activity);
            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.width = dp(54);
            params.height = dp(48);
            params.setMargins(dp(4), dp(4), dp(4), dp(4));
            swatch.setLayoutParams(params);
            swatch.setBackgroundColor(color);
            String value = String.format(Locale.ROOT, "#%08X", color);
            swatch.setContentDescription(value);
            swatch.setOnClickListener(view -> hex.setText(value));
            swatches.addView(swatch);
        }
        content.addView(swatches);
        content.addView(hex, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.choose_color)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                    try {
                        int parsed = Color.parseColor(hex.getText().toString().trim());
                        editor.setAnnotationColor(parsed);
                        dialog.dismiss();
                    } catch (IllegalArgumentException error) {
                        Toast.makeText(activity, R.string.invalid_color, Toast.LENGTH_SHORT).show();
                    }
                }));
        dialog.show();
    }

    private void rotatePhotoClockwise() {
        if (busy || sourceBitmap == null) {
            return;
        }
        editor.setTool(AnnotationEditorView.Tool.SELECT);
        try {
            if (!editor.rotateBitmapClockwise()) {
                Toast.makeText(
                        activity, R.string.photo_transform_unavailable, Toast.LENGTH_LONG).show();
                return;
            }
            sourceBitmap = editor.getWorkingBitmap();
            updatePhotoCropAspect();
            Toast.makeText(activity, R.string.photo_rotated, Toast.LENGTH_SHORT).show();
        } catch (RuntimeException | OutOfMemoryError error) {
            Toast.makeText(
                    activity,
                    activity.getString(
                            R.string.photo_transform_failed, safeMessage(error)),
                    Toast.LENGTH_LONG).show();
        } finally {
            sourceBitmap = editor.getWorkingBitmap();
        }
    }

    private void startPhotoCrop() {
        if (busy || sourceBitmap == null) {
            return;
        }
        editor.setTool(AnnotationEditorView.Tool.SELECT);
        editor.resetViewport();
        updatePhotoCropAspect();
        cropOverlay.resetCrop();
        croppingPhoto = true;
        cropOverlay.setEnabled(true);
        cropOverlay.setVisibility(View.VISIBLE);
        cropActions.setVisibility(View.VISIBLE);
        editor.setEnabled(false);
        setEnabledRecursively(toolbar, false);
        modifyButton.setEnabled(false);
        saveButton.setEnabled(false);
        shareButton.setEnabled(false);
        Toast.makeText(activity, R.string.crop_drag_hint, Toast.LENGTH_LONG).show();
    }

    private void applyPhotoCrop() {
        if (!croppingPhoto || sourceBitmap == null) {
            return;
        }
        RectF crop = cropOverlay.getCropNormalized();
        if (isFullCrop(crop)) {
            finishPhotoCrop(false);
            Toast.makeText(activity, R.string.crop_unchanged, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (!editor.cropBitmapByPercent(
                    crop.left * 100f,
                    crop.top * 100f,
                    (1f - crop.right) * 100f,
                    (1f - crop.bottom) * 100f)) {
                Toast.makeText(
                        activity, R.string.photo_crop_invalid, Toast.LENGTH_SHORT).show();
                return;
            }
            sourceBitmap = editor.getWorkingBitmap();
            updatePhotoCropAspect();
            finishPhotoCrop(true);
            Toast.makeText(
                    activity, R.string.photo_crop_applied, Toast.LENGTH_SHORT).show();
        } catch (RuntimeException | OutOfMemoryError error) {
            sourceBitmap = editor.getWorkingBitmap();
            Toast.makeText(
                    activity,
                    activity.getString(
                            R.string.photo_transform_failed, safeMessage(error)),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void finishPhotoCrop(boolean applied) {
        if (!croppingPhoto) {
            return;
        }
        croppingPhoto = false;
        cropOverlay.setEnabled(false);
        cropOverlay.setVisibility(View.GONE);
        cropActions.setVisibility(View.GONE);
        editor.setEnabled(!busy);
        setEnabledRecursively(toolbar, !busy);
        modifyButton.setEnabled(!busy);
        saveButton.setEnabled(!busy);
        shareButton.setEnabled(!busy);
        if (!applied) {
            cropOverlay.resetCrop();
        }
    }

    private void updatePhotoCropAspect() {
        Bitmap working = editor == null ? null : editor.getWorkingBitmap();
        if (cropOverlay != null && working != null && working.getHeight() > 0) {
            cropOverlay.setContentAspectRatio(
                    working.getWidth() / (float) working.getHeight());
        }
    }

    private static boolean isFullCrop(RectF crop) {
        return crop.left < 0.0005f
                && crop.top < 0.0005f
                && crop.right > 0.9995f
                && crop.bottom > 0.9995f;
    }

    private void showPhotoDurationDialog() {
        if (busy) {
            return;
        }
        TextView title = new TextView(activity);
        title.setText(R.string.photo_duration_title);
        title.setTextColor(activity.getColor(R.color.ty_text_primary));
        title.setTextSize(20f);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(24), dp(20), dp(24), dp(8));
        LabelRenameHelper.attach(activity, title, "photo_duration_title", 20);

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), dp(4));

        TextView note = new TextView(activity);
        note.setText(R.string.photo_duration_note);
        note.setTextColor(activity.getColor(R.color.ty_text_secondary));
        note.setPadding(dp(4), dp(4), dp(4), dp(10));
        content.addView(note);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView secondsLabel = new TextView(activity);
        secondsLabel.setText(R.string.photo_duration_seconds);
        secondsLabel.setTextColor(activity.getColor(R.color.ty_text_primary));
        secondsLabel.setTextSize(15f);
        LabelRenameHelper.attach(activity, secondsLabel, "photo_duration_seconds", 16);
        row.addView(secondsLabel, new LinearLayout.LayoutParams(dp(138), dp(52)));

        EditText secondsInput = new EditText(activity);
        secondsInput.setSingleLine(true);
        secondsInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        secondsInput.setSelectAllOnFocus(true);
        secondsInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(3)});
        secondsInput.setText(String.valueOf(photoDurationMs / 1_000L));
        row.addView(secondsInput, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setCustomTitle(title)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.photo_duration_save, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            TextView saveDurationButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            saveDurationButton.setOnClickListener(button -> {
                long seconds;
                try {
                    seconds = Long.parseLong(secondsInput.getText().toString().trim());
                } catch (NumberFormatException error) {
                    Toast.makeText(
                            activity, R.string.photo_duration_invalid, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (seconds < 1L || seconds > 600L) {
                    Toast.makeText(
                            activity, R.string.photo_duration_invalid, Toast.LENGTH_SHORT).show();
                    return;
                }
                long requestedDurationMs = seconds * 1_000L;
                if (requestedDurationMs != photoDurationMs) {
                    photoDurationMs = requestedDurationMs;
                    durationDirty = true;
                    updateDurationStatus();
                }
                dialog.dismiss();
                Toast.makeText(
                        activity,
                        activity.getString(R.string.photo_duration_updated, seconds),
                        Toast.LENGTH_SHORT).show();
            });
            LabelRenameHelper.attach(
                    activity, saveDurationButton, "photo_duration_save", 12);
        });
        dialog.show();
    }

    private void showMusicOptions() {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(8));

        TextView note = new TextView(activity);
        note.setText(activity.getString(
                R.string.photo_music_note_duration, photoDurationMs / 1_000L));
        note.setTextColor(activity.getColor(R.color.ty_text_secondary));
        note.setPadding(dp(8), dp(4), dp(8), dp(8));
        content.addView(note);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.background_music)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .create();
        addShareButton(
                content,
                backgroundMusicUri == null ? R.string.choose_music : R.string.replace_music,
                "photo_choose_music",
                () -> {
                    dialog.dismiss();
                    launchMusicPicker();
                });
        if (backgroundMusicUri != null) {
            addShareButton(content, R.string.remove_music, "photo_remove_music", () -> {
                dialog.dismiss();
                backgroundMusicUri = null;
                backgroundMusicName = null;
                musicDirty = true;
                updateMusicStatus();
            });
        }
        dialog.show();
    }

    private void launchMusicPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            activity.startActivityForResult(intent, REQUEST_BACKGROUND_MUSIC);
        } catch (ActivityNotFoundException | SecurityException error) {
            Toast.makeText(
                    activity, R.string.photo_music_picker_failed, Toast.LENGTH_LONG).show();
        }
    }

    /** 由宿主 GalleryActivity 转交旧式 startActivityForResult 的选择结果。 */
    public void onBackgroundMusicPicked(@Nullable Uri uri) {
        if (uri == null || released) {
            return;
        }
        backgroundMusicUri = uri;
        backgroundMusicName = displayName(uri);
        musicDirty = true;
        updateMusicStatus();
    }

    private void updateMusicStatus() {
        if (musicStatus == null) {
            return;
        }
        if (backgroundMusicUri == null) {
            musicStatus.setText(R.string.music_not_selected);
            return;
        }
        String name = TextUtils.isEmpty(backgroundMusicName)
                ? backgroundMusicUri.getLastPathSegment() : backgroundMusicName;
        musicStatus.setText(activity.getString(R.string.music_selected, name));
    }

    private void updateDurationStatus() {
        if (durationStatus == null) {
            return;
        }
        durationStatus.setText(activity.getString(
                R.string.photo_duration_status, photoDurationMs / 1_000L));
    }

    @Nullable
    private String displayName(@Nullable Uri uri) {
        if (uri == null) {
            return null;
        }
        try (Cursor cursor = activity.getContentResolver().query(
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

    private void showShareTargets() {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(8));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.share_target_title)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .create();

        addShareButton(content, R.string.save_local, "share_local", () -> {
            dialog.dismiss();
            saveCurrent(true, null);
        });
        addShareButton(content, R.string.share_bluetooth, "share_bluetooth", () -> {
            dialog.dismiss();
            sharePrepared(ShareHelper.Target.BLUETOOTH);
        });
        addShareButton(content, R.string.share_wechat, "share_wechat", () -> {
            dialog.dismiss();
            sharePrepared(ShareHelper.Target.WECHAT);
        });
        addShareButton(content, R.string.share_wecom, "share_wecom", () -> {
            dialog.dismiss();
            sharePrepared(ShareHelper.Target.WECOM);
        });
        addShareButton(content, R.string.share_other, "share_other", () -> {
            dialog.dismiss();
            sharePrepared(ShareHelper.Target.OTHER);
        });
        dialog.show();
    }

    private void addShareButton(
            LinearLayout parent,
            int textResource,
            String renameKey,
            Runnable action) {
        AppCompatButton button = new AppCompatButton(activity);
        button.setText(textResource);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setMinHeight(dp(52));
        button.setOnClickListener(view -> action.run());
        LabelRenameHelper.attach(activity, button, renameKey, 12);
        parent.addView(button, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void sharePrepared(ShareHelper.Target target) {
        if (!hasUnsavedChanges()) {
            Uri uri = lastSavedUri == null ? photo.getUri() : lastSavedUri;
            ShareHelper.share(activity, uri, target);
            return;
        }
        saveCurrent(false, uri -> ShareHelper.share(activity, uri, target));
    }

    private void saveCurrent(boolean notifyUser, Consumer<Uri> completion) {
        if (busy || sourceBitmap == null) {
            return;
        }
        String annotationsJson = editor.exportAnnotationsJson();
        long savedRevision = editor.getRevision();
        Uri selectedMusic = backgroundMusicUri;
        long selectedDurationMs = photoDurationMs;
        setBusy(true);
        ioExecutor.execute(() -> {
            Bitmap rendered = null;
            try {
                rendered = editor.renderAnnotatedBitmap();
                if (rendered == null) {
                    throw new IOException("无法生成标注图片");
                }
                Uri uri = PhotoRepository.saveEditedBitmap(
                        activity, rendered, photo.getDisplayName());
                PhotoRepository.recordEditState(
                        activity,
                        photo.getOriginalUri(),
                        uri,
                        annotationsJson);
                if (selectedMusic != null) {
                    Uri flattenedPhoto = uri;
                    mainHandler.post(() -> startPhotoMusicExport(
                            flattenedPhoto,
                            selectedMusic,
                            selectedDurationMs,
                            savedRevision,
                            notifyUser,
                            completion));
                    return;
                }
                boolean projectStored = PhotoMusicStore.clearMusic(
                        activity, photo.getOriginalUri(), selectedDurationMs);
                mainHandler.post(() -> {
                    if (released) {
                        return;
                    }
                    lastSavedUri = uri;
                    editor.markSaved(savedRevision);
                    musicDirty = !projectStored;
                    durationDirty = !projectStored;
                    setBusy(false);
                    if (notifyUser) {
                        Toast.makeText(
                                activity,
                                projectStored
                                        ? R.string.save_success
                                        : R.string.project_state_save_failed,
                                Toast.LENGTH_LONG).show();
                    }
                    if (onSaved != null) {
                        onSaved.run();
                    }
                    if (onSavedUri != null) {
                        onSavedUri.accept(uri);
                    }
                    if (completion != null) {
                        completion.accept(uri);
                    }
                });
            } catch (IOException | RuntimeException | OutOfMemoryError error) {
                mainHandler.post(() -> {
                    if (released) {
                        return;
                    }
                    setBusy(false);
                    Toast.makeText(
                            activity,
                            activity.getString(R.string.save_failed, safeMessage(error)),
                            Toast.LENGTH_LONG).show();
                });
            } finally {
                if (rendered != null && !rendered.isRecycled()) {
                    rendered.recycle();
                }
            }
        });
    }

    private void startPhotoMusicExport(
            Uri flattenedPhoto,
            Uri selectedMusic,
            long selectedDurationMs,
            long savedRevision,
            boolean notifyUser,
            @Nullable Consumer<Uri> completion) {
        if (released) {
            return;
        }
        if (loadingText != null) {
            loadingText.setText(activity.getString(
                    R.string.exporting_photo_music_duration,
                    selectedDurationMs / 1_000L,
                    0));
        }
        musicExportManager = VideoExportManager.exportPhotoWithMusic(
                activity,
                flattenedPhoto,
                photo.getDisplayName(),
                selectedMusic,
                selectedDurationMs,
                new VideoExportManager.Callback() {
                    @Override
                    public void onProgress(int percent) {
                        if (!released && loadingText != null) {
                            loadingText.setText(activity.getString(
                                    R.string.exporting_photo_music_duration,
                                    selectedDurationMs / 1_000L,
                                    percent));
                        }
                    }

                    @Override
                    public void onCompleted(@NonNull Uri uri) {
                        if (released) {
                            return;
                        }
                        musicExportManager = null;
                        boolean stored = PhotoMusicStore.save(
                                activity,
                                photo.getOriginalUri(),
                                selectedMusic,
                                uri,
                                selectedDurationMs);
                        lastSavedUri = uri;
                        editor.markSaved(savedRevision);
                        musicDirty = !stored;
                        durationDirty = !stored;
                        setBusy(false);
                        if (notifyUser) {
                            Toast.makeText(
                                    activity,
                                    stored
                                            ? activity.getString(
                                                    R.string.photo_music_save_success_duration,
                                                    selectedDurationMs / 1_000L)
                                            : activity.getString(
                                                    R.string.project_state_save_failed),
                                    Toast.LENGTH_LONG).show();
                        }
                        if (onSaved != null) {
                            onSaved.run();
                        }
                        if (onSavedUri != null) {
                            onSavedUri.accept(uri);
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
                        musicExportManager = null;
                        setBusy(false);
                        Toast.makeText(
                                activity,
                                activity.getString(
                                        R.string.export_video_failed, safeMessage(error)),
                                Toast.LENGTH_LONG).show();
                    }
                });
    }

    private boolean hasUnsavedChanges() {
        return musicDirty
                || durationDirty
                || (editor != null && editor.hasUnsavedChanges());
    }

    private void handleBack() {
        if (busy) {
            return;
        }
        if (croppingPhoto) {
            finishPhotoCrop(false);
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
        if (croppingPhoto) {
            finishPhotoCrop(false);
        }
        if (!hasUnsavedChanges()) {
            dismiss();
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.unsaved_title)
                .setMessage(R.string.unsaved_message)
                .setNegativeButton(R.string.continue_editing, null)
                .setNeutralButton(R.string.discard, (ignored, which) -> dismiss())
                .setPositiveButton(R.string.save, null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                    dialog.dismiss();
                    saveCurrent(true, uri -> dismiss());
                }));
        dialog.show();
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        if (!busy && loadingText != null) {
            loadingText.setText(R.string.loading_photo);
        }
        if (loading != null) {
            loading.setVisibility(busy ? View.VISIBLE : View.GONE);
        }
        if (modifyButton != null) {
            modifyButton.setEnabled(!busy && !croppingPhoto);
            saveButton.setEnabled(!busy && !croppingPhoto);
            shareButton.setEnabled(!busy && !croppingPhoto);
        }
        if (toolbar != null) {
            setEnabledRecursively(toolbar, !busy && !croppingPhoto);
        }
        if (editor != null) {
            editor.setEnabled(!busy && !croppingPhoto);
        }
        if (cropOverlay != null) {
            cropOverlay.setEnabled(!busy && croppingPhoto);
        }
    }

    private static void setEnabledRecursively(View view, boolean enabled) {
        view.setEnabled(enabled);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                setEnabledRecursively(group.getChildAt(index), enabled);
            }
        }
    }

    private void release() {
        if (released) {
            return;
        }
        released = true;
        if (musicExportManager != null) {
            musicExportManager.cancel();
            musicExportManager = null;
        }
        ioExecutor.shutdown();
        mainHandler.removeCallbacksAndMessages(null);
        if (editor != null) {
            editor.setListener(null);
            if (!busy) {
                editor.releaseWorkingBitmap();
            }
        }
        if (!busy) {
            sourceBitmap = null;
        }
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static String safeMessage(Throwable error) {
        return TextUtils.isEmpty(error.getMessage())
                ? error.getClass().getSimpleName() : error.getMessage();
    }
}
