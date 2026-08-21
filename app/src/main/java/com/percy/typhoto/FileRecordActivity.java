package com.percy.typhoto;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.database.sqlite.SQLiteConstraintException;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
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
import androidx.media3.common.util.UnstableApi;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 文件记录分类、筛选、新建、导入及按修改时间倒序显示的主页面。 */
@OptIn(markerClass = UnstableApi.class)
public final class FileRecordActivity extends AppCompatActivity {
    public static final String EXTRA_START_ACTION =
            "com.percy.typhoto.extra.FILE_RECORD_START_ACTION";
    public static final String ACTION_NEW_DOCUMENT = "new_document";
    public static final String ACTION_IMPORT_DOCUMENT = "import_document";
    public static final String ACTION_NEW_AUDIO = "new_audio";
    public static final String ACTION_IMPORT_AUDIO = "import_audio";
    public static final String ACTION_NEW_VIDEO = "new_video";
    public static final String ACTION_IMPORT_VIDEO = "import_video";
    public static final String ACTION_NEW_PHOTO = "new_photo";
    public static final String ACTION_IMPORT_PHOTO = "import_photo";
    public static final String ACTION_PHOTO_COLLAGE = "photo_collage";
    public static final String ACTION_VIDEO_CONCAT = "video_concat";
    public static final String EXTRA_SHARED_URIS =
            "com.percy.typhoto.extra.FILE_RECORD_SHARED_URIS";

    private static final long CATEGORY_ALL = 0L;
    private static final long CATEGORY_UNCATEGORIZED = -1L;
    private static final String STATE_SELECTED_CATEGORY = "selected_category";
    private static final String STATE_SELECTED_KIND = "selected_kind";
    private static final String STATE_CAPTURE_CATEGORY = "capture_category";
    private static final String STATE_PENDING_EXPORT_ID = "pending_export_id";
    private static final String STATE_PENDING_VIDEO_ID = "pending_video_id";
    private static final String STATE_PENDING_COMPOSITION_KIND =
            "pending_composition_kind";
    private static final String STATE_START_ACTION_HANDLED = "start_action_handled";

    private FileRecordDatabase database;
    private FileRecordAdapter adapter;
    private LinearLayout categoryTags;
    private RecyclerView recordList;
    private TextView emptyView;
    private TextView filterSummary;
    private EditText recordSearch;
    private View progress;
    private AppCompatButton[] kindButtons;
    private final List<RecordCategory> categories = new ArrayList<>();
    private final List<FileRecordEntry> loadedRecords = new ArrayList<>();
    private long selectedCategoryId = CATEGORY_ALL;
    private long captureCategoryId;
    private String selectedKind;
    private long pendingExportId = -1L;
    private long pendingVideoEditId = -1L;
    private String pendingCompositionKind;
    private EditorDialog activeEditor;
    private int loadGeneration;
    private int busyOperationCount;
    private boolean startActionHandled;
    private boolean busy;
    private boolean released;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ActivityResultLauncher<String[]> documentImportLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    uris -> importRecords(uris, FileRecordEntry.KIND_DOCUMENT));
    private final ActivityResultLauncher<String[]> audioImportLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    uris -> importRecords(uris, FileRecordEntry.KIND_AUDIO));
    private final ActivityResultLauncher<String[]> videoImportLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    uris -> importRecords(uris, FileRecordEntry.KIND_VIDEO));
    private final ActivityResultLauncher<String[]> photoImportLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    uris -> importRecords(uris, FileRecordEntry.KIND_PHOTO));
    private final ActivityResultLauncher<String[]> photoCompositionSourceLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    uris -> launchCompositionEditor(uris, FileRecordEntry.KIND_PHOTO));
    private final ActivityResultLauncher<String[]> videoCompositionSourceLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    uris -> launchCompositionEditor(uris, FileRecordEntry.KIND_VIDEO));
    private final ActivityResultLauncher<Intent> exportLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        FileRecordEntry target = database == null
                                ? null : database.getRecord(pendingExportId);
                        pendingExportId = -1L;
                        if (target == null
                                || result.getResultCode() != RESULT_OK
                                || result.getData() == null
                                || result.getData().getData() == null) {
                            return;
                        }
                        exportRecord(target, result.getData().getData());
                    });
    private final ActivityResultLauncher<Intent> voiceRecorderLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> reloadRecords());
    private final ActivityResultLauncher<Intent> videoCaptureLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        Uri outputUri = resultUri(result.getData());
                        if (result.getResultCode() != RESULT_OK || outputUri == null) {
                            captureCategoryId = 0L;
                            return;
                        }
                        importRecords(
                                java.util.Collections.singletonList(
                                        outputUri),
                                null);
                    });
    private final ActivityResultLauncher<Intent> photoCaptureLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        Uri outputUri = resultUri(result.getData());
                        if (result.getResultCode() != RESULT_OK || outputUri == null) {
                            captureCategoryId = 0L;
                            return;
                        }
                        importRecords(
                                java.util.Collections.singletonList(outputUri),
                                null);
                    });
    private final ActivityResultLauncher<Intent> compositionEditorLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        String outputKind = pendingCompositionKind;
                        pendingCompositionKind = null;
                        Uri outputUri = resultUri(result.getData());
                        if (result.getResultCode() != RESULT_OK
                                || outputUri == null
                                || TextUtils.isEmpty(outputKind)) {
                            captureCategoryId = 0L;
                            return;
                        }
                        importRecords(
                                java.util.Collections.singletonList(outputUri),
                                outputKind);
                    });
    private final ActivityResultLauncher<Intent> videoEditorLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    this::handleVideoEditorResult);

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_file_records);
        UiInsets.applySafeDrawing(findViewById(R.id.file_records_root));

        database = FileRecordDatabase.getInstance(this);
        restoreState(savedInstanceState);
        bindViews();
        bindActions();
        attachRenamableLabels();
        configureAdapter();
        reloadAll();
        Intent startIntent = getIntent();
        findViewById(R.id.file_records_root).post(
                () -> handleStartAction(startIntent));
    }

    private void restoreState(@Nullable Bundle state) {
        if (state == null) {
            return;
        }
        selectedCategoryId = state.getLong(
                STATE_SELECTED_CATEGORY,
                CATEGORY_ALL);
        selectedKind = state.getString(STATE_SELECTED_KIND);
        captureCategoryId = state.getLong(STATE_CAPTURE_CATEGORY, 0L);
        pendingExportId = state.getLong(STATE_PENDING_EXPORT_ID, -1L);
        pendingVideoEditId = state.getLong(STATE_PENDING_VIDEO_ID, -1L);
        pendingCompositionKind = state.getString(STATE_PENDING_COMPOSITION_KIND);
        startActionHandled = state.getBoolean(STATE_START_ACTION_HANDLED, true);
    }

    private void handleStartAction(@NonNull Intent startIntent) {
        if (startActionHandled || released) {
            return;
        }
        startActionHandled = true;
        ArrayList<Uri> sharedUris = extractSharedUris(startIntent);
        if (!sharedUris.isEmpty()) {
            importRecords(sharedUris, null);
        }
        String action = startIntent.getStringExtra(EXTRA_START_ACTION);
        startIntent.removeExtra(EXTRA_START_ACTION);
        if (ACTION_NEW_DOCUMENT.equals(action)) {
            chooseNewDocumentFormat();
        } else if (ACTION_IMPORT_DOCUMENT.equals(action)) {
            launchDocumentImport();
        } else if (ACTION_NEW_AUDIO.equals(action)) {
            launchVoiceRecorder();
        } else if (ACTION_IMPORT_AUDIO.equals(action)) {
            launchAudioImport();
        } else if (ACTION_NEW_VIDEO.equals(action)) {
            launchVideoRecorder();
        } else if (ACTION_IMPORT_VIDEO.equals(action)) {
            launchVideoImport();
        } else if (ACTION_NEW_PHOTO.equals(action)) {
            launchPhotoRecorder();
        } else if (ACTION_IMPORT_PHOTO.equals(action)) {
            launchPhotoImport();
        } else if (ACTION_PHOTO_COLLAGE.equals(action)) {
            launchPhotoCollage();
        } else if (ACTION_VIDEO_CONCAT.equals(action)) {
            launchVideoConcat();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        startActionHandled = false;
        handleStartAction(intent);
    }

    @NonNull
    @SuppressWarnings("deprecation")
    private static ArrayList<Uri> extractSharedUris(@NonNull Intent intent) {
        LinkedHashSet<Uri> unique = new LinkedHashSet<>();
        Uri data = intent.getData();
        if (data != null) {
            unique.add(data);
        }
        addExtraUris(intent, EXTRA_SHARED_URIS, unique);
        addExtraUris(intent, Intent.EXTRA_STREAM, unique);
        try {
            ClipData clipData = intent.getClipData();
            if (clipData != null) {
                for (int index = 0; index < clipData.getItemCount(); index++) {
                    Uri uri = clipData.getItemAt(index).getUri();
                    if (uri != null) {
                        unique.add(uri);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // 导出的分享入口必须忽略损坏或类型错误的 Parcelable，不能因此崩溃。
        }
        ArrayList<Uri> result = new ArrayList<>();
        for (Uri uri : unique) {
            if (result.size() >= 100) {
                break;
            }
            if (uri != null && "content".equalsIgnoreCase(uri.getScheme())) {
                result.add(uri);
            }
        }
        intent.removeExtra(EXTRA_SHARED_URIS);
        intent.removeExtra(Intent.EXTRA_STREAM);
        intent.setClipData(null);
        intent.setAction(null);
        return result;
    }

    @SuppressWarnings("deprecation")
    private static void addExtraUris(
            @NonNull Intent intent,
            @NonNull String key,
            @NonNull LinkedHashSet<Uri> destination) {
        try {
            Bundle extras = intent.getExtras();
            Object raw = extras == null ? null : extras.get(key);
            if (raw instanceof Uri) {
                destination.add((Uri) raw);
            } else if (raw instanceof ArrayList<?>) {
                for (Object value : (ArrayList<?>) raw) {
                    if (value instanceof Uri) {
                        destination.add((Uri) value);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // 外部 App 可能发送错误类型或无法反序列化的 Extra；跳过该字段即可。
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (database != null && !busy) {
            reloadAll();
        }
    }

    private void bindViews() {
        categoryTags = findViewById(R.id.file_records_category_tags);
        recordList = findViewById(R.id.file_records_list);
        emptyView = findViewById(R.id.file_records_empty);
        filterSummary = findViewById(R.id.file_records_filter_summary);
        recordSearch = findViewById(R.id.file_records_search);
        progress = findViewById(R.id.file_records_progress);
        kindButtons = new AppCompatButton[]{
                findViewById(R.id.filter_records_all),
                findViewById(R.id.filter_records_document),
                findViewById(R.id.filter_records_audio),
                findViewById(R.id.filter_records_video)
        };
    }

    private void bindActions() {
        findViewById(R.id.button_file_records_back).setOnClickListener(view -> finish());
        findViewById(R.id.button_file_records_add_category).setOnClickListener(
                view -> showCategoryNameDialog(null));
        kindButtons[0].setOnClickListener(view -> selectKind(null));
        kindButtons[1].setOnClickListener(
                view -> selectKind(FileRecordEntry.KIND_DOCUMENT));
        kindButtons[2].setOnClickListener(
                view -> selectKind(FileRecordEntry.KIND_AUDIO));
        kindButtons[3].setOnClickListener(
                view -> selectKind(FileRecordEntry.KIND_VIDEO));

        findViewById(R.id.button_new_document_record).setOnClickListener(
                view -> chooseNewDocumentFormat());
        findViewById(R.id.button_import_document_record).setOnClickListener(
                view -> launchDocumentImport());
        findViewById(R.id.button_new_audio_record).setOnClickListener(
                view -> launchVoiceRecorder());
        findViewById(R.id.button_import_audio_record).setOnClickListener(
                view -> launchAudioImport());
        findViewById(R.id.button_new_video_record).setOnClickListener(
                view -> launchVideoRecorder());
        findViewById(R.id.button_import_video_record).setOnClickListener(
                view -> launchVideoImport());
        findViewById(R.id.button_new_photo_record).setOnClickListener(
                view -> launchPhotoRecorder());
        findViewById(R.id.button_import_photo_record).setOnClickListener(
                view -> launchPhotoImport());
        findViewById(R.id.button_video_concat_record).setOnClickListener(
                view -> launchVideoConcat());
        findViewById(R.id.button_photo_collage_record).setOnClickListener(
                view -> launchPhotoCollage());

        recordSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence value, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence value, int start, int before, int count) {
                applyRecordSearch();
            }

            @Override
            public void afterTextChanged(Editable value) {
            }
        });
        recordSearch.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                applyRecordSearch();
                return true;
            }
            return false;
        });
        updateKindButtons();
    }

    private void launchDocumentImport() {
        documentImportLauncher.launch(new String[]{
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/pdf",
                "text/markdown",
                "text/x-markdown"
        });
    }

    private void launchAudioImport() {
        audioImportLauncher.launch(new String[]{"audio/*"});
    }

    private void launchVideoImport() {
        videoImportLauncher.launch(new String[]{"video/*"});
    }

    private void launchPhotoImport() {
        photoImportLauncher.launch(new String[]{"image/*"});
    }

    private void launchPhotoCollage() {
        photoCompositionSourceLauncher.launch(new String[]{"image/*"});
    }

    private void launchVideoConcat() {
        videoCompositionSourceLauncher.launch(new String[]{"video/*"});
    }

    private void configureAdapter() {
        adapter = new FileRecordAdapter(this, new FileRecordAdapter.Listener() {
            @Override
            public void onOpen(@NonNull FileRecordEntry entry) {
                openRecord(entry);
            }

            @Override
            public void onRename(@NonNull FileRecordEntry entry) {
                showRecordRenameDialog(entry);
            }

            @Override
            public void onCategory(@NonNull FileRecordEntry entry) {
                showAssignCategoryDialog(entry);
            }

            @Override
            public void onExport(@NonNull FileRecordEntry entry) {
                RecordExportPanel.show(
                        FileRecordActivity.this,
                        entry,
                        FileRecordActivity.this::launchExport);
            }

            @Override
            public void onDelete(@NonNull FileRecordEntry entry) {
                showDeleteConfirmation(entry);
            }
        });
        recordList.setLayoutManager(new LinearLayoutManager(this));
        recordList.setAdapter(adapter);
    }

    private void attachRenamableLabels() {
        attach(R.id.file_records_title, "file_records_title", 20);
        attach(R.id.file_records_category_title, "file_records_category_title", 20);
        attach(R.id.file_records_category_hint, "file_records_category_hint", 48);
        attach(R.id.button_file_records_add_category, "file_records_add_category", 20);
        attach(R.id.filter_records_all, "file_records_filter_all", 16);
        attach(R.id.filter_records_document, "file_records_filter_document", 16);
        attach(R.id.filter_records_audio, "file_records_filter_audio", 16);
        attach(R.id.filter_records_video, "file_records_filter_video", 16);
        attach(R.id.file_records_content_title, "file_records_content_title", 20);
        attach(R.id.button_new_document_record, "file_records_new_document", 16);
        attach(R.id.button_import_document_record, "file_records_import_document", 16);
        attach(R.id.button_new_audio_record, "file_records_new_audio", 16);
        attach(R.id.button_import_audio_record, "file_records_import_audio", 16);
        attach(R.id.button_new_video_record, "file_records_new_video", 16);
        attach(R.id.button_import_video_record, "file_records_import_video", 16);
        attach(R.id.button_new_photo_record, "file_records_new_photo", 16);
        attach(R.id.button_import_photo_record, "file_records_import_photo", 16);
        attach(R.id.button_video_concat_record, "file_records_video_concat", 16);
        attach(R.id.button_photo_collage_record, "file_records_photo_collage", 16);
    }

    private void attach(int viewId, String key, int maxLength) {
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(viewId),
                key,
                maxLength);
    }

    private void selectKind(@Nullable String kind) {
        selectedKind = kind;
        updateKindButtons();
        reloadRecords();
    }

    private void updateKindButtons() {
        kindButtons[0].setSelected(selectedKind == null);
        kindButtons[1].setSelected(FileRecordEntry.KIND_DOCUMENT.equals(selectedKind));
        kindButtons[2].setSelected(FileRecordEntry.KIND_AUDIO.equals(selectedKind));
        kindButtons[3].setSelected(FileRecordEntry.KIND_VIDEO.equals(selectedKind));
    }

    private void reloadAll() {
        int generation = ++loadGeneration;
        beginBusy();
        ioExecutor.execute(() -> {
            List<RecordCategory> loadedCategories = null;
            List<FileRecordEntry> loadedRecords = null;
            Throwable failure = null;
            try {
                RecordStorage.recoverInterruptedDeletes(this);
                loadedCategories = database.queryCategories();
                loadedRecords = database.queryRecords(selectedKind, selectedCategoryId);
            } catch (Throwable error) {
                failure = error;
            }
            List<RecordCategory> finalCategories = loadedCategories;
            List<FileRecordEntry> finalRecords = loadedRecords;
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (released) {
                    return;
                }
                endBusy();
                if (generation != loadGeneration) {
                    return;
                }
                if (finalFailure != null
                        || finalCategories == null
                        || finalRecords == null) {
                    showFailure(finalFailure);
                    return;
                }
                categories.clear();
                categories.addAll(finalCategories);
                renderCategoryTags();
                showRecords(finalRecords);
            });
        });
    }

    private void reloadRecords() {
        int generation = ++loadGeneration;
        beginBusy();
        ioExecutor.execute(() -> {
            List<FileRecordEntry> loaded = null;
            Throwable failure = null;
            try {
                loaded = database.queryRecords(selectedKind, selectedCategoryId);
            } catch (Throwable error) {
                failure = error;
            }
            List<FileRecordEntry> finalLoaded = loaded;
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (released) {
                    return;
                }
                endBusy();
                if (generation != loadGeneration) {
                    return;
                }
                if (finalFailure != null || finalLoaded == null) {
                    showFailure(finalFailure);
                    return;
                }
                showRecords(finalLoaded);
            });
        });
    }

    private void showRecords(List<FileRecordEntry> records) {
        loadedRecords.clear();
        loadedRecords.addAll(records);
        applyRecordSearch();
    }

    private void applyRecordSearch() {
        if (adapter == null || recordSearch == null) {
            return;
        }
        String query = normalizeSearchText(recordSearch.getText());
        List<FileRecordEntry> visible = new ArrayList<>();
        for (FileRecordEntry entry : loadedRecords) {
            if (query.isEmpty() || searchableRecordText(entry).contains(query)) {
                visible.add(entry);
            }
        }
        adapter.submit(visible, categories);
        boolean empty = visible.isEmpty();
        recordList.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        filterSummary.setText(buildFilterSummary());
    }

    /** 新导入、拍摄或组合结果必须立即出现在列表最上方。 */
    private void showLatestRecords() {
        selectedKind = null;
        selectedCategoryId = CATEGORY_ALL;
        updateKindButtons();
        if (recordSearch.getText().length() > 0) {
            recordSearch.setText("");
        }
        reloadAll();
    }

    @NonNull
    private String searchableRecordText(FileRecordEntry entry) {
        String categoryName = "";
        for (RecordCategory category : categories) {
            if (category.getId() == entry.getCategoryId()) {
                categoryName = category.getName();
                break;
            }
        }
        if (categoryName.isEmpty() && entry.getCategoryId() <= 0L) {
            categoryName = getString(R.string.file_records_uncategorized);
        }
        return normalizeSearchText(
                entry.getName() + " "
                        + entry.getKind() + " "
                        + entry.getFormat() + " "
                        + entry.getMimeType() + " "
                        + recordTypeSearchAliases(entry) + " "
                        + categoryName);
    }

    @NonNull
    private static String recordTypeSearchAliases(@NonNull FileRecordEntry entry) {
        if (entry.isPhoto()) {
            return "照片 图片 相片";
        }
        if (entry.isVideo()) {
            return "视频 录像";
        }
        if (entry.isAudio()) {
            return "语音 音频 录音";
        }
        if (entry.isDocument()) {
            return "文字 文档 Word Excel PDF 表格";
        }
        return "其他文件 通用文件";
    }

    @NonNull
    private static String normalizeSearchText(@Nullable CharSequence value) {
        return value == null
                ? ""
                : value.toString()
                        .toLowerCase(Locale.ROOT)
                        .replace(" ", "")
                        .replace("\n", "")
                        .trim();
    }

    private String buildFilterSummary() {
        String kindName;
        if (FileRecordEntry.KIND_DOCUMENT.equals(selectedKind)) {
            kindName = getString(R.string.file_records_documents);
        } else if (FileRecordEntry.KIND_AUDIO.equals(selectedKind)) {
            kindName = getString(R.string.file_records_audio);
        } else if (FileRecordEntry.KIND_VIDEO.equals(selectedKind)) {
            kindName = getString(R.string.file_records_video);
        } else {
            kindName = getString(R.string.file_records_all_formats);
        }
        String categoryName = getCategoryFilterName();
        return kindName + " · " + categoryName + " · "
                + getString(R.string.file_records_filter_summary);
    }

    private String getCategoryFilterName() {
        if (selectedCategoryId == CATEGORY_ALL) {
            return getString(R.string.file_records_all_categories);
        }
        if (selectedCategoryId == CATEGORY_UNCATEGORIZED) {
            return getString(R.string.file_records_uncategorized);
        }
        for (RecordCategory category : categories) {
            if (category.getId() == selectedCategoryId) {
                return category.getName();
            }
        }
        selectedCategoryId = CATEGORY_ALL;
        return getString(R.string.file_records_all_categories);
    }

    private void renderCategoryTags() {
        categoryTags.removeAllViews();
        addCategoryFilterButton(
                getString(R.string.file_records_all_categories),
                CATEGORY_ALL,
                false);
        addCategoryFilterButton(
                getString(R.string.file_records_uncategorized),
                CATEGORY_UNCATEGORIZED,
                false);
        for (RecordCategory category : categories) {
            addCategoryFilterButton(category.getName(), category.getId(), true);
        }
    }

    private void addCategoryFilterButton(
            String text,
            long categoryId,
            boolean renameable) {
        AppCompatButton button = new AppCompatButton(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(12f);
        button.setTextColor(getColorStateList(R.color.main_tab_text));
        button.setBackgroundResource(R.drawable.bg_main_tab);
        button.setMinWidth(dp(88));
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setSelected(selectedCategoryId == categoryId);
        button.setEnabled(!busy);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(24));
        params.setMarginEnd(dp(6));
        categoryTags.addView(button, params);
        HoldActionHelper.attach(
                button,
                () -> {
                    selectedCategoryId = categoryId;
                    renderCategoryTags();
                    reloadRecords();
                },
                renameable
                        ? () -> {
                            RecordCategory category = findCategory(categoryId);
                            if (category != null) {
                                showCategoryNameDialog(category);
                            }
                        }
                        : null);
    }

    @Nullable
    private RecordCategory findCategory(long categoryId) {
        for (RecordCategory category : categories) {
            if (category.getId() == categoryId) {
                return category;
            }
        }
        return null;
    }

    private void showCategoryNameDialog(@Nullable RecordCategory category) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.file_records_category_name_hint);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        if (category != null) {
            input.setText(category.getName());
            input.setSelection(input.length());
        }
        new AlertDialog.Builder(this)
                .setTitle(category == null
                        ? R.string.file_records_new_category_title
                        : R.string.file_records_rename_category_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, R.string.name_empty, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        if (category == null) {
                            database.addCategory(name);
                        } else {
                            database.renameCategory(category.getId(), name);
                        }
                        reloadAll();
                    } catch (SQLiteConstraintException error) {
                        Toast.makeText(
                                this,
                                R.string.file_records_category_exists,
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void chooseNewDocumentFormat() {
        String[] choices = new String[]{
                getString(R.string.file_records_format_word),
                getString(R.string.file_records_format_excel),
                getString(R.string.file_records_format_pdf),
                getString(R.string.file_records_format_markdown)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.file_records_select_document_format)
                .setItems(choices, (dialog, which) -> {
                    String format = which == 1
                            ? FileRecordEntry.FORMAT_XLSX
                            : which == 2
                                    ? FileRecordEntry.FORMAT_PDF
                                    : which == 3
                                            ? FileRecordEntry.FORMAT_MARKDOWN
                                            : FileRecordEntry.FORMAT_DOCX;
                    askDocumentName(format);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void askDocumentName(String format) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        input.setHint(R.string.file_records_new_document_name);
        input.setText(defaultDocumentName(format));
        input.setSelection(input.length());
        new AlertDialog.Builder(this)
                .setTitle(R.string.file_records_new_document_name)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, R.string.name_empty, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    createDocument(format, name);
                })
                .show();
    }

    private String defaultDocumentName(String format) {
        if (FileRecordEntry.FORMAT_XLSX.equals(format)) {
            return getString(R.string.file_records_default_excel);
        }
        if (FileRecordEntry.FORMAT_PDF.equals(format)) {
            return getString(R.string.file_records_default_pdf);
        }
        if (FileRecordEntry.FORMAT_MARKDOWN.equals(format)) {
            return getString(R.string.file_records_default_markdown);
        }
        return getString(R.string.file_records_default_word);
    }

    private void createDocument(String format, String name) {
        long categoryId = categoryForNewRecord();
        beginBusy();
        ioExecutor.execute(() -> {
            FileRecordEntry created = null;
            Throwable failure = null;
            try {
                created = RecordStorage.createDocument(
                        this, format, name, categoryId);
            } catch (Throwable error) {
                failure = error;
            }
            FileRecordEntry finalCreated = created;
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (released) {
                    return;
                }
                endBusy();
                if (finalCreated == null || finalFailure != null) {
                    showFailure(finalFailure);
                    return;
                }
                reloadAll();
                openRecord(finalCreated);
            });
        });
    }

    private void launchVoiceRecorder() {
        Intent intent = new Intent(this, VoiceRecorderActivity.class);
        intent.putExtra(VoiceRecorderActivity.EXTRA_CATEGORY_ID, categoryForNewRecord());
        voiceRecorderLauncher.launch(intent);
    }

    private void launchVideoRecorder() {
        captureCategoryId = categoryForNewRecord();
        Intent intent = new Intent(this, CameraActivity.class);
        intent.putExtra(
                CameraActivity.EXTRA_INITIAL_CAPTURE_MODE,
                CameraActivity.INITIAL_MODE_VIDEO);
        intent.putExtra(CameraActivity.EXTRA_RETURN_CAPTURE_RESULT, true);
        videoCaptureLauncher.launch(intent);
    }

    private void launchPhotoRecorder() {
        captureCategoryId = categoryForNewRecord();
        Intent intent = new Intent(this, CameraActivity.class);
        intent.putExtra(
                CameraActivity.EXTRA_INITIAL_CAPTURE_MODE,
                CameraActivity.INITIAL_MODE_PHOTO);
        intent.putExtra(CameraActivity.EXTRA_RETURN_CAPTURE_RESULT, true);
        photoCaptureLauncher.launch(intent);
    }

    private void launchCompositionEditor(
            @Nullable List<Uri> sourceUris,
            @NonNull String kind) {
        if (sourceUris == null || sourceUris.size() < 2) {
            Toast.makeText(
                    this,
                    FileRecordEntry.KIND_PHOTO.equals(kind)
                            ? R.string.file_records_select_two_photos
                            : R.string.file_records_select_two_videos,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (sourceUris.size() > PhotoCollageManager.MAX_PHOTO_COUNT) {
            Toast.makeText(
                    this,
                    R.string.file_records_too_many_composition_items,
                    Toast.LENGTH_LONG).show();
            return;
        }
        int count = sourceUris.size();
        ArrayList<Uri> selectedUris = new ArrayList<>(count);
        ClipData clipData = null;
        for (int index = 0; index < count; index++) {
            Uri uri = sourceUris.get(index);
            if (uri == null) {
                continue;
            }
            selectedUris.add(uri);
            if (clipData == null) {
                clipData = ClipData.newRawUri("Ty composition source", uri);
            } else {
                clipData.addItem(new ClipData.Item(uri));
            }
            try {
                getContentResolver().takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // The temporary grant remains valid while the editor is open.
            }
        }
        if (selectedUris.size() < 2) {
            Toast.makeText(
                    this,
                    FileRecordEntry.KIND_PHOTO.equals(kind)
                            ? R.string.file_records_select_two_photos
                            : R.string.file_records_select_two_videos,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        captureCategoryId = categoryForNewRecord();
        pendingCompositionKind = kind;
        Intent intent = new Intent(this, CompositionEditorActivity.class);
        intent.putParcelableArrayListExtra(
                CompositionEditorActivity.EXTRA_SOURCE_URIS,
                selectedUris);
        intent.putExtra(
                CompositionEditorActivity.EXTRA_MEDIA_KIND,
                FileRecordEntry.KIND_PHOTO.equals(kind)
                        ? CompositionEditorActivity.KIND_PHOTO
                        : CompositionEditorActivity.KIND_VIDEO);
        intent.setClipData(clipData);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        compositionEditorLauncher.launch(intent);
    }

    @Nullable
    private static Uri resultUri(@Nullable Intent data) {
        if (data == null) {
            return null;
        }
        if (data.getData() != null) {
            return data.getData();
        }
        String value = data.getStringExtra(CompositionEditorActivity.EXTRA_OUTPUT_URI);
        if (TextUtils.isEmpty(value)) {
            value = data.getStringExtra(CameraActivity.EXTRA_CAPTURED_URI);
        }
        return TextUtils.isEmpty(value) ? null : Uri.parse(value);
    }

    private long categoryForNewRecord() {
        if (selectedCategoryId > 0L) {
            return selectedCategoryId;
        }
        return 0L;
    }

    private void importRecords(
            @Nullable List<Uri> sourceUris,
            @Nullable String kind) {
        if (sourceUris == null || sourceUris.isEmpty()) {
            return;
        }
        long categoryId = captureCategoryId > 0L
                ? captureCategoryId
                : categoryForNewRecord();
        captureCategoryId = 0L;
        beginBusy();
        ioExecutor.execute(() -> {
            int imported = 0;
            List<String> failures = new ArrayList<>();
            for (Uri sourceUri : sourceUris) {
                try {
                    RecordStorage.importRecord(this, sourceUri, kind, categoryId);
                    imported++;
                } catch (Throwable error) {
                    failures.add(safeMessage(error));
                }
            }
            int finalImported = imported;
            runOnUiThread(() -> {
                if (released) {
                    return;
                }
                endBusy();
                if (finalImported > 0) {
                    Toast.makeText(
                            this,
                            getString(R.string.file_records_import_success, finalImported),
                            Toast.LENGTH_SHORT).show();
                    showLatestRecords();
                }
                if (!failures.isEmpty()) {
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.file_records_import_failed,
                                    TextUtils.join("；", failures)),
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void openRecord(FileRecordEntry entry) {
        if (entry.isDocument()) {
            Intent intent = new Intent(this, DocumentEditorActivity.class);
            intent.putExtra(DocumentEditorActivity.EXTRA_RECORD_ID, entry.getId());
            startActivity(intent);
        } else if (entry.isAudio()) {
            Intent intent = new Intent(this, RecordAudioEditorActivity.class);
            intent.putExtra(RecordAudioEditorActivity.EXTRA_RECORD_ID, entry.getId());
            startActivity(intent);
        } else if (entry.isVideo()) {
            openVideoEditor(entry);
        } else if (entry.isPhoto()) {
            openPhotoEditor(entry);
        } else {
            openWithSystemViewer(entry);
        }
    }

    private void openPhotoEditor(FileRecordEntry entry) {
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
                    savedUri -> {
                        captureCategoryId = Math.max(0L, entry.getCategoryId());
                        importRecords(
                                java.util.Collections.singletonList(savedUri),
                                null);
                    });
            activeEditor.setOnDismissListener(dialog -> activeEditor = null);
            activeEditor.show();
        } catch (Exception error) {
            showFailure(error);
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
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // The temporary grant remains valid for this editor session.
        }
        activeEditor.onBackgroundMusicPicked(uri);
    }

    private void openWithSystemViewer(FileRecordEntry entry) {
        try {
            Uri contentUri = RecordStorage.contentUri(this, entry);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(contentUri, entry.getMimeType());
            intent.setClipData(ClipData.newRawUri("Ty file record", contentUri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, R.string.file_records_open_failed, Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            showFailure(error);
        }
    }

    private void openVideoEditor(FileRecordEntry entry) {
        Uri contentUri;
        try {
            contentUri = RecordStorage.contentUri(this, entry);
        } catch (Exception error) {
            showFailure(error);
            return;
        }
        pendingVideoEditId = entry.getId();
        Intent intent = new Intent(this, VideoEditorActivity.class);
        intent.putExtra(VideoEditorActivity.EXTRA_MEDIA_URI, contentUri.toString());
        intent.putExtra(VideoEditorActivity.EXTRA_MEDIA_NAME, entry.getName());
        intent.putExtra(
                VideoEditorActivity.EXTRA_MEDIA_DURATION_MS,
                entry.getDurationMs());
        intent.putExtra(VideoEditorActivity.EXTRA_MEDIA_MIME_TYPE, entry.getMimeType());
        intent.putExtra(VideoEditorActivity.EXTRA_CALLER_RECORD_ID, entry.getId());
        intent.setClipData(android.content.ClipData.newRawUri("Ty record video", contentUri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        videoEditorLauncher.launch(intent);
    }

    private void handleVideoEditorResult(
            androidx.activity.result.ActivityResult result) {
        long recordId = pendingVideoEditId;
        pendingVideoEditId = -1L;
        if (result.getResultCode() != RESULT_OK || result.getData() == null) {
            reloadRecords();
            return;
        }
        long returnedRecordId = result.getData().getLongExtra(
                VideoEditorActivity.EXTRA_CALLER_RECORD_ID,
                -1L);
        if (returnedRecordId > 0L) {
            recordId = returnedRecordId;
        }
        if (recordId <= 0L) {
            reloadRecords();
            return;
        }
        Uri outputUri = result.getData().getData();
        if (outputUri == null) {
            String value = result.getData().getStringExtra(
                    VideoEditorActivity.EXTRA_OUTPUT_URI);
            if (!TextUtils.isEmpty(value)) {
                outputUri = Uri.parse(value);
            }
        }
        if (outputUri == null) {
            Toast.makeText(
                    this,
                    R.string.file_records_video_edit_failed,
                    Toast.LENGTH_LONG).show();
            return;
        }
        FileRecordEntry original = database.getRecord(recordId);
        if (original == null) {
            return;
        }
        Uri finalOutputUri = outputUri;
        beginBusy();
        ioExecutor.execute(() -> {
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
                if (released) {
                    return;
                }
                endBusy();
                if (finalFailure != null) {
                    showFailure(finalFailure);
                }
                reloadAll();
            });
        });
    }

    private void showRecordRenameDialog(FileRecordEntry entry) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(stripExtension(entry.getName()));
        input.setSelection(input.length());
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        new AlertDialog.Builder(this)
                .setTitle(R.string.file_records_rename_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        renameRecord(entry, name);
                    }
                })
                .show();
    }

    private void renameRecord(FileRecordEntry entry, String name) {
        beginBusy();
        ioExecutor.execute(() -> {
            Throwable failure = null;
            try {
                RecordStorage.renameRecord(this, entry, name);
            } catch (Throwable error) {
                failure = error;
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (released) {
                    return;
                }
                endBusy();
                if (finalFailure != null) {
                    showFailure(finalFailure);
                } else {
                    Toast.makeText(
                            this,
                            R.string.file_records_renamed,
                            Toast.LENGTH_SHORT).show();
                    reloadAll();
                }
            });
        });
    }

    private void showDeleteConfirmation(FileRecordEntry entry) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.file_records_delete_title)
                .setMessage(getString(
                        R.string.file_records_delete_message,
                        entry.getName()))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(
                        R.string.file_records_delete_confirm,
                        (dialog, which) -> deleteRecord(entry))
                .show();
    }

    private void deleteRecord(FileRecordEntry entry) {
        beginBusy();
        ioExecutor.execute(() -> {
            Throwable failure = null;
            try {
                RecordStorage.deleteRecord(this, entry);
            } catch (Throwable error) {
                failure = error;
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (released) {
                    return;
                }
                endBusy();
                if (finalFailure != null) {
                    showFailure(finalFailure);
                } else {
                    Toast.makeText(
                            this,
                            R.string.file_records_deleted,
                            Toast.LENGTH_SHORT).show();
                    reloadAll();
                }
            });
        });
    }

    private void showAssignCategoryDialog(FileRecordEntry entry) {
        String[] names = new String[categories.size() + 1];
        long[] ids = new long[categories.size() + 1];
        names[0] = getString(R.string.file_records_uncategorized);
        ids[0] = 0L;
        int selected = 0;
        for (int index = 0; index < categories.size(); index++) {
            RecordCategory category = categories.get(index);
            names[index + 1] = category.getName();
            ids[index + 1] = category.getId();
            if (category.getId() == entry.getCategoryId()) {
                selected = index + 1;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.file_records_assign_category)
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    database.updateRecordCategory(entry.getId(), ids[which]);
                    dialog.dismiss();
                    Toast.makeText(
                            this,
                            R.string.file_records_category_updated,
                            Toast.LENGTH_SHORT).show();
                    reloadAll();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void launchExport(FileRecordEntry entry) {
        pendingExportId = entry.getId();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(entry.getMimeType());
        intent.putExtra(Intent.EXTRA_TITLE, entry.getName());
        exportLauncher.launch(intent);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putLong(STATE_SELECTED_CATEGORY, selectedCategoryId);
        outState.putString(STATE_SELECTED_KIND, selectedKind);
        outState.putLong(STATE_CAPTURE_CATEGORY, captureCategoryId);
        outState.putLong(STATE_PENDING_EXPORT_ID, pendingExportId);
        outState.putLong(STATE_PENDING_VIDEO_ID, pendingVideoEditId);
        outState.putString(STATE_PENDING_COMPOSITION_KIND, pendingCompositionKind);
        outState.putBoolean(STATE_START_ACTION_HANDLED, startActionHandled);
    }

    private void exportRecord(FileRecordEntry entry, Uri targetUri) {
        beginBusy();
        ioExecutor.execute(() -> {
            Throwable failure = null;
            try {
                RecordStorage.exportRecord(this, entry, targetUri);
            } catch (Throwable error) {
                failure = error;
            }
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (released) {
                    return;
                }
                endBusy();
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

    private void beginBusy() {
        busyOperationCount++;
        renderBusyState();
    }

    private void endBusy() {
        if (busyOperationCount > 0) {
            busyOperationCount--;
        }
        renderBusyState();
    }

    private void renderBusyState() {
        busy = busyOperationCount > 0;
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        progress.setClickable(busy);
        int[] controls = new int[]{
                R.id.button_file_records_back,
                R.id.button_file_records_add_category,
                R.id.filter_records_all,
                R.id.filter_records_document,
                R.id.filter_records_audio,
                R.id.filter_records_video,
                R.id.button_new_document_record,
                R.id.button_import_document_record,
                R.id.button_new_audio_record,
                R.id.button_import_audio_record,
                R.id.button_new_video_record,
                R.id.button_import_video_record,
                R.id.button_new_photo_record,
                R.id.button_import_photo_record,
                R.id.button_video_concat_record,
                R.id.button_photo_collage_record,
                R.id.file_records_search
        };
        for (int controlId : controls) {
            findViewById(controlId).setEnabled(!busy);
        }
        for (int index = 0; index < categoryTags.getChildCount(); index++) {
            categoryTags.getChildAt(index).setEnabled(!busy);
        }
    }

    private void showFailure(@Nullable Throwable error) {
        Toast.makeText(
                this,
                getString(R.string.file_records_operation_failed, safeMessage(error)),
                Toast.LENGTH_LONG).show();
    }

    private static String safeMessage(@Nullable Throwable error) {
        if (error == null) {
            return "未知错误";
        }
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        if (!busy) {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        released = true;
        if (adapter != null) {
            adapter.release();
        }
        if (activeEditor != null && activeEditor.isShowing()) {
            activeEditor.dismiss();
        }
        ioExecutor.shutdownNow();
        super.onDestroy();
    }
}
