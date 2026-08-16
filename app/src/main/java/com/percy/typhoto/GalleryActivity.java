package com.percy.typhoto;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.util.UnstableApi;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@OptIn(markerClass = UnstableApi.class)
public final class GalleryActivity extends AppCompatActivity {
    private static final String TAG = "TyGallery";
    public static final String EXTRA_MEDIA_URI = "media_uri";
    public static final String EXTRA_MEDIA_NAME = "media_name";
    public static final String EXTRA_MEDIA_DURATION_MS = "media_duration_ms";
    public static final String EXTRA_MEDIA_MIME_TYPE = "media_mime_type";
    public static final String EXTRA_START_ACTION = "start_action";
    public static final String ACTION_IMPORT_PHOTO = "import_photo";
    public static final String ACTION_IMPORT_VIDEO = "import_video";
    public static final String ACTION_PHOTO_COLLAGE = "photo_collage";
    public static final String ACTION_VIDEO_CONCAT = "video_concat";

    private final ExecutorService mediaExecutor = Executors.newSingleThreadExecutor();

    private MediaAdapter adapter;
    private View progressContainer;
    private ProgressBar loading;
    private TextView operationStatus;
    private TextView empty;
    private TextView importPhotoButton;
    private TextView importVideoButton;
    private TextView photoCollageButton;
    private TextView videoConcatButton;
    private EditorDialog activeEditor;
    private VideoConcatManager activeConcat;
    private ActivityResultLauncher<String[]> photoImportLauncher;
    private ActivityResultLauncher<String[]> videoImportLauncher;
    private ActivityResultLauncher<String[]> photoCollageLauncher;
    private ActivityResultLauncher<String[]> videoConcatLauncher;
    private ActivityResultLauncher<Intent> compositionEditorLauncher;
    private ActivityResultLauncher<Intent> videoEditorLauncher;
    private RecyclerView mediaList;
    private volatile boolean destroyed;
    private boolean operationInProgress;
    private boolean scrollToLatestOnNextLoad;
    private int queryGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gallery);
        UiInsets.applySafeDrawing(findViewById(R.id.gallery_root));

        photoImportLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenMultipleDocuments(),
                uris -> importSelected(uris, MediaImportManager.ImportType.PHOTO));
        videoImportLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenMultipleDocuments(),
                uris -> importSelected(uris, MediaImportManager.ImportType.VIDEO));
        photoCollageLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenMultipleDocuments(),
                this::startPhotoCollage);
        videoConcatLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenMultipleDocuments(),
                this::startVideoConcat);
        compositionEditorLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK) {
                        scrollToLatestOnNextLoad = true;
                    }
                    if (!operationInProgress) {
                        loadMedia();
                    }
                });
        videoEditorLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK) {
                        scrollToLatestOnNextLoad = true;
                    }
                    if (!operationInProgress) {
                        loadMedia();
                    }
                });

        mediaList = findViewById(R.id.photo_list);
        progressContainer = findViewById(R.id.gallery_progress_container);
        loading = findViewById(R.id.gallery_loading);
        operationStatus = findViewById(R.id.gallery_operation_status);
        empty = findViewById(R.id.gallery_empty);
        TextView title = findViewById(R.id.gallery_title);
        importPhotoButton = findViewById(R.id.button_import_photo);
        importVideoButton = findViewById(R.id.button_import_video);
        photoCollageButton = findViewById(R.id.button_photo_collage);
        videoConcatButton = findViewById(R.id.button_video_concat);

        adapter = new MediaAdapter(
                this,
                this::openMedia,
                this::showMediaRenameDialog);
        mediaList.setLayoutManager(new LinearLayoutManager(this));
        mediaList.setAdapter(adapter);

        findViewById(R.id.button_gallery_back).setOnClickListener(view -> finish());
        importPhotoButton.setOnClickListener(
                view -> photoImportLauncher.launch(new String[]{"image/*"}));
        importVideoButton.setOnClickListener(
                view -> videoImportLauncher.launch(new String[]{"video/*"}));
        photoCollageButton.setOnClickListener(
                view -> photoCollageLauncher.launch(new String[]{"image/*"}));
        videoConcatButton.setOnClickListener(
                view -> videoConcatLauncher.launch(new String[]{"video/*"}));

        LabelRenameHelper.attach(this, title, "media_gallery_title");
        LabelRenameHelper.attach(this, importPhotoButton, "media_import_photo");
        LabelRenameHelper.attach(this, importVideoButton, "media_import_video");
        LabelRenameHelper.attach(this, photoCollageButton, "media_photo_collage");
        LabelRenameHelper.attach(this, videoConcatButton, "media_video_concat");
        LabelRenameHelper.attach(this, empty, "media_gallery_empty", 20);

        if (savedInstanceState == null) {
            String startAction = getIntent().getStringExtra(EXTRA_START_ACTION);
            getIntent().removeExtra(EXTRA_START_ACTION);
            postStartAction(startAction);
        }
    }

    private void postStartAction(String startAction) {
        View actionButton;
        if (ACTION_IMPORT_PHOTO.equals(startAction)) {
            actionButton = importPhotoButton;
        } else if (ACTION_IMPORT_VIDEO.equals(startAction)) {
            actionButton = importVideoButton;
        } else if (ACTION_PHOTO_COLLAGE.equals(startAction)) {
            actionButton = photoCollageButton;
        } else if (ACTION_VIDEO_CONCAT.equals(startAction)) {
            actionButton = videoConcatButton;
        } else {
            return;
        }
        actionButton.post(actionButton::performClick);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!operationInProgress) {
            loadMedia();
        }
    }

    private void loadMedia() {
        if (destroyed || operationInProgress) {
            return;
        }
        int generation = ++queryGeneration;
        showProgress(true, null);
        empty.setVisibility(View.GONE);
        mediaExecutor.execute(() -> {
            List<MediaEntry> media;
            try {
                media = MediaRepository.queryMedia(this);
            } catch (RuntimeException | OutOfMemoryError error) {
                runOnUiThread(() -> handleQueryFailure(generation));
                return;
            }
            runOnUiThread(() -> {
                if (destroyed || generation != queryGeneration || operationInProgress) {
                    return;
                }
                hideProgress();
                adapter.submitList(media);
                if (scrollToLatestOnNextLoad && !media.isEmpty()) {
                    scrollToLatestOnNextLoad = false;
                    mediaList.scrollToPosition(0);
                }
                empty.setVisibility(media.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
    }

    private void handleQueryFailure(int generation) {
        if (destroyed || generation != queryGeneration || operationInProgress) {
            return;
        }
        hideProgress();
        adapter.submitList(java.util.Collections.emptyList());
        empty.setVisibility(View.VISIBLE);
        Toast.makeText(this, R.string.load_media_failed, Toast.LENGTH_LONG).show();
    }

    private void importSelected(
            List<Uri> uris,
            MediaImportManager.ImportType type) {
        if (destroyed || uris == null || uris.isEmpty()) {
            return;
        }
        operationInProgress = true;
        queryGeneration++;
        setToolControlsEnabled(false);
        showProgress(true, getString(R.string.media_import_running));
        empty.setVisibility(View.GONE);
        Toast.makeText(this, R.string.media_import_running, Toast.LENGTH_SHORT).show();

        mediaExecutor.execute(() -> {
            MediaImportManager.ImportResult result;
            try {
                result = MediaImportManager.importMedia(this, uris, type);
            } catch (RuntimeException | OutOfMemoryError error) {
                result = MediaImportManager.ImportResult.failed("导入任务异常终止");
            }
            MediaImportManager.ImportResult completed = result;
            runOnUiThread(() -> {
                if (destroyed) {
                    return;
                }
                operationInProgress = false;
                setToolControlsEnabled(true);
                showImportResult(completed);
                if (completed.getImportedCount() > 0) {
                    scrollToLatestOnNextLoad = true;
                }
                loadMedia();
            });
        });
    }

    private void showImportResult(MediaImportManager.ImportResult result) {
        int imported = result.getImportedCount();
        int failed = result.getFailureCount();
        String message;
        if (failed == 0) {
            message = getString(R.string.media_import_success, imported);
        } else if (imported > 0) {
            message = getString(
                    R.string.media_import_partial,
                    imported,
                    failed,
                    result.getFailureSummary(2));
        } else {
            message = getString(
                    R.string.media_import_failed,
                    result.getFailureSummary(2));
        }
        Toast.makeText(this, message, failed == 0 ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG)
                .show();
    }

    private void setToolControlsEnabled(boolean enabled) {
        importPhotoButton.setEnabled(enabled);
        importVideoButton.setEnabled(enabled);
        photoCollageButton.setEnabled(enabled);
        videoConcatButton.setEnabled(enabled);
        importPhotoButton.setAlpha(enabled ? 1.0f : 0.5f);
        importVideoButton.setAlpha(enabled ? 1.0f : 0.5f);
        photoCollageButton.setAlpha(enabled ? 1.0f : 0.5f);
        videoConcatButton.setAlpha(enabled ? 1.0f : 0.5f);
    }

    private void startPhotoCollage(List<Uri> selectedUris) {
        if (destroyed || operationInProgress
                || selectedUris == null || selectedUris.isEmpty()) {
            return;
        }
        if (selectedUris.size() < PhotoCollageManager.MIN_PHOTO_COUNT
                || selectedUris.size() > PhotoCollageManager.MAX_PHOTO_COUNT) {
            Toast.makeText(
                    this, R.string.photo_collage_count_error, Toast.LENGTH_LONG).show();
            return;
        }
        ArrayList<Uri> orderedUris = new ArrayList<>(selectedUris);
        retainReadPermissions(orderedUris);
        openCompositionEditor(orderedUris, CompositionEditorActivity.KIND_PHOTO);
    }

    private void startVideoConcat(List<Uri> selectedUris) {
        if (destroyed || operationInProgress
                || selectedUris == null || selectedUris.isEmpty()) {
            return;
        }
        if (selectedUris.size() < 2
                || selectedUris.size() > PhotoCollageManager.MAX_PHOTO_COUNT) {
            Toast.makeText(
                    this, R.string.composition_video_count_error, Toast.LENGTH_LONG).show();
            return;
        }
        ArrayList<Uri> orderedUris = new ArrayList<>(selectedUris);
        retainReadPermissions(orderedUris);
        openCompositionEditor(orderedUris, CompositionEditorActivity.KIND_VIDEO);
    }

    private void openCompositionEditor(
            @NonNull ArrayList<Uri> orderedUris,
            @NonNull String mediaKind) {
        Intent intent = new Intent(this, CompositionEditorActivity.class);
        intent.putParcelableArrayListExtra(
                CompositionEditorActivity.EXTRA_SOURCE_URIS,
                orderedUris);
        intent.putExtra(CompositionEditorActivity.EXTRA_MEDIA_KIND, mediaKind);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!orderedUris.isEmpty()) {
            ClipData clipData = ClipData.newRawUri(
                    "Ty composition",
                    orderedUris.get(0));
            for (int index = 1; index < orderedUris.size(); index++) {
                clipData.addItem(new ClipData.Item(orderedUris.get(index)));
            }
            intent.setClipData(clipData);
        }
        try {
            compositionEditorLauncher.launch(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            Toast.makeText(
                    this,
                    R.string.composition_editor_unavailable,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void completeToolOperation(int messageResource, Throwable error) {
        if (destroyed) {
            return;
        }
        if (error != null) {
            Log.e(TAG, "媒体工具执行失败", error);
        }
        operationInProgress = false;
        setToolControlsEnabled(true);
        String message = error == null
                ? getString(messageResource)
                : getString(messageResource, readableError(error));
        Toast.makeText(
                this,
                message,
                error == null ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
        loadMedia();
    }

    private void showMediaRenameDialog(MediaEntry media) {
        if (destroyed || operationInProgress) {
            return;
        }
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.media_rename_hint);
        input.setText(MediaRenameManager.editableBaseName(media));
        input.setSelection(input.length());
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(88)});
        int horizontalPadding = Math.round(
                22f * getResources().getDisplayMetrics().density);
        input.setPadding(horizontalPadding, input.getPaddingTop(),
                horizontalPadding, input.getPaddingBottom());

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.media_rename_title)
                .setMessage(getString(
                        R.string.media_rename_extension,
                        MediaRenameManager.correctExtension(media)))
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                MediaRenameManager.ValidationResult validation =
                        MediaRenameManager.validate(
                                media, input.getText().toString());
                if (!validation.isValid()) {
                    input.setError(validation.getError());
                    return;
                }
                dialog.dismiss();
                renameMedia(media, validation.getDisplayName());
            });
            input.requestFocus();
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.show();
    }

    private void renameMedia(MediaEntry media, String displayName) {
        operationInProgress = true;
        queryGeneration++;
        setToolControlsEnabled(false);
        showProgress(true, getString(R.string.media_rename_running));
        empty.setVisibility(View.GONE);
        mediaExecutor.execute(() -> {
            try {
                MediaRenameManager.rename(this, media, displayName);
                runOnUiThread(() -> completeToolOperation(
                        R.string.media_rename_success, null));
            } catch (Exception error) {
                runOnUiThread(() -> completeToolOperation(
                        R.string.media_rename_failed, error));
            }
        });
    }

    private void showProgress(boolean indeterminate, String status) {
        progressContainer.setVisibility(View.VISIBLE);
        loading.setIndeterminate(indeterminate);
        if (!indeterminate) {
            loading.setProgress(0);
        }
        if (status == null || status.trim().isEmpty()) {
            operationStatus.setText("");
            operationStatus.setVisibility(View.GONE);
        } else {
            operationStatus.setText(status);
            operationStatus.setVisibility(View.VISIBLE);
        }
    }

    private void hideProgress() {
        progressContainer.setVisibility(View.GONE);
        operationStatus.setText("");
        operationStatus.setVisibility(View.GONE);
    }

    private void retainReadPermissions(List<Uri> uris) {
        for (Uri uri : uris) {
            try {
                getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // 当前 Activity 生命周期内的临时读取授权仍然有效。
            }
        }
    }

    @NonNull
    private static String readableError(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return error.getClass().getSimpleName();
        }
        return message;
    }

    private void openMedia(MediaEntry media) {
        if (media.getKind() == MediaEntry.Kind.PHOTO) {
            PhotoItem photo;
            if (media instanceof PhotoItem) {
                photo = (PhotoItem) media;
            } else {
                photo = new PhotoItem(
                        media.getOriginalUri(),
                        media.getUri(),
                        media.getDisplayName(),
                        media.getCapturedAtMillis(),
                        media.getMimeType());
            }
            activeEditor = new EditorDialog(this, photo, () -> {
                scrollToLatestOnNextLoad = true;
                loadMedia();
            });
            activeEditor.show();
            return;
        }

        Intent intent = new Intent();
        intent.setClassName(this, getPackageName() + ".VideoEditorActivity");
        intent.setData(media.getOriginalUri());
        intent.setClipData(ClipData.newRawUri("Ty video", media.getOriginalUri()));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.putExtra(EXTRA_MEDIA_URI, media.getOriginalUri().toString());
        intent.putExtra(EXTRA_MEDIA_NAME, media.getDisplayName());
        intent.putExtra(EXTRA_MEDIA_DURATION_MS, media.getDurationMs());
        intent.putExtra(EXTRA_MEDIA_MIME_TYPE, media.getMimeType());
        try {
            videoEditorLauncher.launch(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            Toast.makeText(this, R.string.video_editor_unavailable, Toast.LENGTH_LONG).show();
        }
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
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // 部分文件提供器不支持持久授权，当前会话仍可使用该 URI。
        }
        activeEditor.onBackgroundMusicPicked(uri);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        queryGeneration++;
        if (activeEditor != null && activeEditor.isShowing()) {
            activeEditor.dismiss();
        }
        activeEditor = null;
        if (activeConcat != null) {
            activeConcat.cancel();
            activeConcat = null;
        }
        mediaExecutor.shutdownNow();
        if (adapter != null) {
            adapter.release();
        }
        super.onDestroy();
    }
}
