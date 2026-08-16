package com.percy.typhoto;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.util.AtomicFile;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Word、Excel、PDF 文字记录的轻量内置编辑与预览页面。 */
public final class DocumentEditorActivity extends AppCompatActivity {
    public static final String EXTRA_RECORD_ID = "record_id";
    private static final String TAG = "DocumentEditor";
    private static final int MAX_PREVIEW_PDF_PAGES = 6;
    private static final int EXCEL_DRAFT_MAGIC = 0x5459584C;
    private static final int EXCEL_DRAFT_VERSION = 1;
    private static final long MAX_EXCEL_DRAFT_BYTES =
            (long) ExcelGridEditorView.MAX_TEXT_CHARS * 4L + 128L;

    private FileRecordDatabase database;
    private FileRecordEntry record;
    private EditText contentEditor;
    private ExcelGridEditorView excelGridEditor;
    private ScrollView previewScroll;
    private LinearLayout previewPages;
    private View progress;
    private TextView fileNameView;
    private TextView formatView;
    private TextView categoryView;
    private boolean dirty;
    private boolean busy;
    private boolean released;
    private boolean excelLoadError;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ActivityResultLauncher<Intent> exportLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() != RESULT_OK
                                || result.getData() == null
                                || result.getData().getData() == null
                                || record == null) {
                            return;
                        }
                        exportTo(result.getData().getData());
                    });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_document_editor);
        UiInsets.applySafeDrawing(findViewById(R.id.document_editor_root));

        long recordId = getIntent().getLongExtra(EXTRA_RECORD_ID, -1L);
        database = FileRecordDatabase.getInstance(this);
        record = database.getRecord(recordId);
        if (record == null || !record.isDocument()) {
            Toast.makeText(this, R.string.document_editor_load_failed, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        bindViews();
        bindActions();
        attachRenamableLabels();
        showRecord();
    }

    private void bindViews() {
        contentEditor = findViewById(R.id.document_content_editor);
        excelGridEditor = findViewById(R.id.document_excel_grid_editor);
        previewScroll = findViewById(R.id.document_preview_scroll);
        previewPages = findViewById(R.id.document_preview_pages);
        progress = findViewById(R.id.document_editor_progress);
        fileNameView = findViewById(R.id.document_file_name);
        formatView = findViewById(R.id.document_format);
        categoryView = findViewById(R.id.document_category);
    }

    private void bindActions() {
        findViewById(R.id.button_document_back).setOnClickListener(view -> handleBack());
        findViewById(R.id.button_document_edit).setOnClickListener(view -> showEditor());
        findViewById(R.id.button_document_preview).setOnClickListener(view -> showPreview());
        findViewById(R.id.button_document_rename).setOnClickListener(view -> showRenameDialog());
        findViewById(R.id.button_document_category).setOnClickListener(
                view -> showCategoryDialog());
        findViewById(R.id.button_document_save).setOnClickListener(
                view -> saveDocument(null));
        findViewById(R.id.button_document_export).setOnClickListener(view -> {
            if (dirty) {
                saveDocument(this::showExportPanel);
            } else {
                showExportPanel();
            }
        });
        contentEditor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(
                    CharSequence text, int start, int count, int after) {
                // 无需处理。
            }

            @Override
            public void onTextChanged(
                    CharSequence text, int start, int before, int count) {
                dirty = true;
            }

            @Override
            public void afterTextChanged(Editable editable) {
                // 无需处理。
            }
        });
        excelGridEditor.setOnContentChangedListener(() -> dirty = true);
        excelGridEditor.setOnLimitReachedListener(() -> Toast.makeText(
                this,
                R.string.document_editor_excel_grid_limit,
                Toast.LENGTH_LONG).show());
    }

    private void attachRenamableLabels() {
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(R.id.document_editor_title),
                "document_editor_title",
                24);
        attach(R.id.button_document_edit, "document_editor_edit", 10);
        attach(R.id.button_document_preview, "document_editor_preview", 10);
        attach(R.id.button_document_rename, "document_editor_rename", 10);
        attach(R.id.button_document_category, "document_editor_category", 10);
        attach(R.id.button_document_save, "document_editor_save", 10);
        attach(R.id.button_document_export, "document_editor_export", 10);
    }

    private void attach(int viewId, String key, int maxLength) {
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(viewId),
                key,
                maxLength);
    }

    private void showRecord() {
        fileNameView.setText(record.getName());
        excelLoadError = false;
        categoryView.setText(getString(
                R.string.document_editor_category_value,
                categoryName(record.getCategoryId())));
        contentEditor.setHint(hintForFormat(record.getFormat()));
        boolean restoredExcelDraft = false;
        boolean discardedInvalidDraft = false;
        if (isExcel()) {
            contentEditor.setText("");
            String savedContent = record.getEditableText();
            String draftContent = readExcelDraft();
            String contentToLoad = draftContent == null
                    ? savedContent : draftContent;
            try {
                excelGridEditor.setTsv(contentToLoad);
                restoredExcelDraft = draftContent != null;
            } catch (IllegalArgumentException error) {
                if (draftContent != null) {
                    deleteExcelDraft();
                    discardedInvalidDraft = true;
                    try {
                        excelGridEditor.setTsv(savedContent);
                    } catch (IllegalArgumentException savedContentError) {
                        excelLoadError = true;
                        Log.w(TAG, "Saved Excel content cannot be loaded safely",
                                savedContentError);
                    }
                } else {
                    excelLoadError = true;
                    Log.w(TAG, "Excel content cannot be loaded safely", error);
                }
            }
        } else {
            contentEditor.setText(record.getEditableText());
            contentEditor.setSelection(contentEditor.length());
        }
        dirty = restoredExcelDraft && !excelLoadError;
        updateFormatAndReadOnlyControls();
        if (excelLoadError) {
            showExcelLoadError();
            Toast.makeText(
                    this,
                    R.string.document_editor_excel_read_only_error,
                    Toast.LENGTH_LONG).show();
        } else if (isImportedPdfReadOnly()) {
            showPreview();
            Toast.makeText(
                    this,
                    R.string.document_editor_pdf_import_notice,
                    Toast.LENGTH_LONG).show();
        } else {
            showEditor();
        }
        if (restoredExcelDraft && !excelLoadError) {
            Toast.makeText(
                    this,
                    R.string.document_editor_excel_draft_restored,
                    Toast.LENGTH_LONG).show();
        } else if (discardedInvalidDraft && !excelLoadError) {
            Toast.makeText(
                    this,
                    R.string.document_editor_excel_draft_discarded,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void updateFormatAndReadOnlyControls() {
        if (excelLoadError) {
            formatView.setText(R.string.document_editor_format_excel_read_only);
        } else if (isImportedPdfReadOnly()) {
            formatView.setText(R.string.document_editor_format_pdf_read_only);
        } else {
            formatView.setText(getString(
                    R.string.document_editor_format,
                    record.getFormat().toUpperCase(Locale.ROOT)));
        }
        boolean readOnly = isImportedPdfReadOnly() || excelLoadError;
        findViewById(R.id.button_document_edit).setVisibility(
                readOnly ? View.GONE : View.VISIBLE);
        findViewById(R.id.button_document_save).setVisibility(
                readOnly ? View.GONE : View.VISIBLE);
        excelGridEditor.setEditingEnabled(!readOnly);
    }

    private int hintForFormat(String format) {
        if (FileRecordEntry.FORMAT_XLSX.equals(format)) {
            return R.string.document_editor_excel_hint;
        }
        if (FileRecordEntry.FORMAT_PDF.equals(format)) {
            return R.string.document_editor_pdf_hint;
        }
        return R.string.document_editor_word_hint;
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

    private void showEditor() {
        if (excelLoadError) {
            showExcelLoadError();
            return;
        }
        if (isImportedPdfReadOnly()) {
            showPreview();
            return;
        }
        previewScroll.setVisibility(View.GONE);
        contentEditor.setVisibility(isExcel() ? View.GONE : View.VISIBLE);
        excelGridEditor.setVisibility(isExcel() ? View.VISIBLE : View.GONE);
    }

    private void showPreview() {
        finishDocumentInput();
        if (excelLoadError) {
            showExcelLoadError();
            return;
        }
        contentEditor.setVisibility(View.GONE);
        excelGridEditor.setVisibility(View.GONE);
        previewScroll.setVisibility(View.VISIBLE);
        previewPages.removeAllViews();
        if (FileRecordEntry.FORMAT_PDF.equals(record.getFormat()) && !dirty) {
            renderPdfPreview();
        } else {
            addTextPreview(currentContent());
        }
    }

    private void showExcelLoadError() {
        finishDocumentInput();
        contentEditor.setVisibility(View.GONE);
        excelGridEditor.setVisibility(View.GONE);
        previewScroll.setVisibility(View.VISIBLE);
        previewPages.removeAllViews();
        TextView message = new TextView(this);
        message.setText(R.string.document_editor_excel_read_only_error);
        message.setTextColor(getColor(R.color.ty_text_primary));
        message.setTextSize(16f);
        message.setLineSpacing(dp(4), 1f);
        message.setPadding(dp(14), dp(14), dp(14), dp(14));
        message.setBackgroundColor(Color.WHITE);
        previewPages.addView(message, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void finishDocumentInput() {
        View focused = getCurrentFocus();
        excelGridEditor.finishEditing();
        contentEditor.clearFocus();
        InputMethodManager keyboard = (InputMethodManager)
                getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) {
            View tokenView = focused == null
                    ? findViewById(R.id.document_editor_root) : focused;
            keyboard.hideSoftInputFromWindow(tokenView.getWindowToken(), 0);
        }
    }

    private void addTextPreview(String content) {
        TextView preview = new TextView(this);
        preview.setText(FileRecordEntry.FORMAT_XLSX.equals(record.getFormat())
                ? excelPreview(content) : content);
        preview.setTextColor(getColor(R.color.ty_text_primary));
        preview.setTextSize(16f);
        preview.setLineSpacing(dp(4), 1f);
        preview.setPadding(dp(14), dp(14), dp(14), dp(14));
        preview.setBackgroundColor(Color.WHITE);
        if (FileRecordEntry.FORMAT_XLSX.equals(record.getFormat())) {
            preview.setTypeface(android.graphics.Typeface.MONOSPACE);
            preview.setTextSize(14f);
        }
        previewPages.addView(preview, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private static String excelPreview(String source) {
        String[] rows = source.split("\\r?\\n", -1);
        StringBuilder result = new StringBuilder();
        for (int row = 0; row < rows.length; row++) {
            if (row > 0) {
                result.append('\n');
            }
            String[] cells = rows[row].split("\\t", -1);
            for (int column = 0; column < cells.length; column++) {
                if (column > 0) {
                    result.append("  │  ");
                }
                result.append(cells[column]);
            }
        }
        return result.toString();
    }

    private void renderPdfPreview() {
        setBusy(true);
        File file = new File(record.getFilePath());
        int targetWidth = Math.max(dp(280),
                getResources().getDisplayMetrics().widthPixels - dp(56));
        ioExecutor.execute(() -> {
            List<Bitmap> pages = new ArrayList<>();
            int totalPages = 0;
            Throwable failure = null;
            try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(
                    file, ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer renderer = new PdfRenderer(descriptor)) {
                totalPages = renderer.getPageCount();
                int count = Math.min(MAX_PREVIEW_PDF_PAGES, totalPages);
                for (int index = 0; index < count; index++) {
                    try (PdfRenderer.Page page = renderer.openPage(index)) {
                        int height = Math.max(1,
                                Math.round(targetWidth
                                        * (page.getHeight() / (float) page.getWidth())));
                        Bitmap bitmap = Bitmap.createBitmap(
                                targetWidth, height, Bitmap.Config.ARGB_8888);
                        bitmap.eraseColor(Color.WHITE);
                        page.render(
                                bitmap,
                                null,
                                null,
                                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        pages.add(bitmap);
                    }
                }
            } catch (Throwable error) {
                failure = error;
            }
            int finalTotalPages = totalPages;
            Throwable finalFailure = failure;
            runOnUiThread(() -> {
                if (released) {
                    recycle(pages);
                    return;
                }
                setBusy(false);
                if (finalFailure != null || pages.isEmpty()) {
                    recycle(pages);
                    addTextPreview(currentContent());
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.document_editor_preview_failed,
                                    safeMessage(finalFailure)),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                for (Bitmap bitmap : pages) {
                    ImageView image = new ImageView(this);
                    image.setAdjustViewBounds(true);
                    image.setBackgroundColor(Color.WHITE);
                    image.setImageBitmap(bitmap);
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
                    params.bottomMargin = dp(10);
                    previewPages.addView(image, params);
                }
                if (finalTotalPages > MAX_PREVIEW_PDF_PAGES) {
                    TextView limit = new TextView(this);
                    limit.setText(getString(
                            R.string.document_editor_pdf_preview_limit,
                            MAX_PREVIEW_PDF_PAGES));
                    limit.setGravity(android.view.Gravity.CENTER);
                    limit.setTextColor(getColor(R.color.ty_text_secondary));
                    limit.setPadding(0, dp(8), 0, dp(16));
                    previewPages.addView(limit);
                }
            });
        });
    }

    private void saveDocument(@Nullable Runnable completion) {
        if (excelLoadError) {
            Toast.makeText(
                    this,
                    R.string.document_editor_excel_read_only,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (isImportedPdfReadOnly()) {
            Toast.makeText(
                    this,
                    R.string.document_editor_pdf_read_only,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        FileRecordEntry snapshot = record;
        String content = currentContent();
        setBusy(true);
        ioExecutor.execute(() -> {
            FileRecordEntry updated = null;
            Throwable failure = null;
            try {
                updated = RecordStorage.saveDocument(
                        this,
                        snapshot,
                        content);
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
                if (finalFailure != null) {
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.document_editor_save_failed,
                                    safeMessage(finalFailure)),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                if (finalUpdated != null) {
                    record = finalUpdated;
                }
                dirty = false;
                deleteExcelDraft();
                Toast.makeText(
                        this,
                        R.string.document_editor_saved,
                        Toast.LENGTH_SHORT).show();
                if (completion != null) {
                    completion.run();
                }
            });
        });
    }

    private void showRenameDialog() {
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
                if (finalFailure != null || finalUpdated == null) {
                    Toast.makeText(
                            this,
                            getString(
                                    R.string.file_records_operation_failed,
                                    safeMessage(finalFailure)),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                record = finalUpdated;
                fileNameView.setText(record.getName());
                Toast.makeText(
                        this,
                        R.string.file_records_renamed,
                        Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void showCategoryDialog() {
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
        final int initialSelection = selected;
        new AlertDialog.Builder(this)
                .setTitle(R.string.file_records_assign_category)
                .setSingleChoiceItems(names, initialSelection, (dialog, which) -> {
                    database.updateRecordCategory(record.getId(), ids[which]);
                    FileRecordEntry updated = database.getRecord(record.getId());
                    if (updated != null) {
                        record = updated;
                        categoryView.setText(getString(
                                R.string.document_editor_category_value,
                                categoryName(record.getCategoryId())));
                    }
                    dialog.dismiss();
                    Toast.makeText(
                            this,
                            R.string.file_records_category_updated,
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void launchExport() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(record.getMimeType());
        intent.putExtra(Intent.EXTRA_TITLE, record.getName());
        exportLauncher.launch(intent);
    }

    private void showExportPanel() {
        RecordExportPanel.show(this, record, ignored -> launchExport());
    }

    private void exportTo(android.net.Uri targetUri) {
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

    private void handleBack() {
        if (busy) {
            return;
        }
        if (!dirty) {
            deleteExcelDraft();
            finish();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.document_editor_unsaved_title)
                .setMessage(R.string.document_editor_unsaved_message)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(
                        R.string.document_editor_discard,
                        (dialog, which) -> {
                            dirty = false;
                            deleteExcelDraft();
                            finish();
                        })
                .setPositiveButton(
                        R.string.document_editor_save_and_exit,
                        (dialog, which) -> saveDocument(this::finish))
                .show();
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        progress.setClickable(busy);
        int[] controls = new int[]{
                R.id.button_document_back,
                R.id.button_document_edit,
                R.id.button_document_preview,
                R.id.button_document_rename,
                R.id.button_document_category,
                R.id.button_document_save,
                R.id.button_document_export
        };
        for (int controlId : controls) {
            findViewById(controlId).setEnabled(!busy);
        }
        contentEditor.setEnabled(!busy);
        excelGridEditor.setEnabled(!busy);
    }

    private boolean isExcel() {
        return record != null
                && FileRecordEntry.FORMAT_XLSX.equals(record.getFormat());
    }

    private boolean isImportedPdfReadOnly() {
        return record != null
                && record.isImported()
                && FileRecordEntry.FORMAT_PDF.equals(record.getFormat());
    }

    @NonNull
    private String currentContent() {
        return isExcel()
                ? excelGridEditor.toTsv()
                : contentEditor.getText().toString();
    }

    @Nullable
    private String readExcelDraft() {
        if (!isExcel() || record == null) {
            return null;
        }
        File draftFile = excelDraftFile(false);
        if (draftFile == null || !draftFile.isFile()) {
            return null;
        }
        if (draftFile.length() <= 0L || draftFile.length() > MAX_EXCEL_DRAFT_BYTES) {
            deleteExcelDraft();
            return null;
        }
        AtomicFile atomicFile = new AtomicFile(draftFile);
        try (DataInputStream input =
                     new DataInputStream(atomicFile.openRead())) {
            int magic = input.readInt();
            int version = input.readInt();
            long recordId = input.readLong();
            long modifiedAt = input.readLong();
            int byteLength = input.readInt();
            if (magic != EXCEL_DRAFT_MAGIC
                    || version != EXCEL_DRAFT_VERSION
                    || recordId != record.getId()
                    || modifiedAt != record.getModifiedAt()
                    || byteLength < 0
                    || byteLength > MAX_EXCEL_DRAFT_BYTES) {
                deleteExcelDraft();
                return null;
            }
            byte[] bytes = new byte[byteLength];
            input.readFully(bytes);
            String content = new String(bytes, StandardCharsets.UTF_8);
            if (content.length() > ExcelGridEditorView.MAX_TEXT_CHARS) {
                deleteExcelDraft();
                return null;
            }
            return content;
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "Discarding unreadable Excel draft", error);
            deleteExcelDraft();
            return null;
        }
    }

    private void persistExcelDraftIfNeeded() {
        if (!isExcel() || excelLoadError || record == null) {
            return;
        }
        if (!dirty) {
            deleteExcelDraft();
            return;
        }
        String content = excelGridEditor.toTsv();
        if (content.length() > ExcelGridEditorView.MAX_TEXT_CHARS) {
            Log.e(TAG, "Excel draft exceeds the editor character limit");
            return;
        }
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_EXCEL_DRAFT_BYTES) {
            Log.e(TAG, "Excel draft exceeds the private draft file limit");
            return;
        }
        File draftFile = excelDraftFile(true);
        if (draftFile == null) {
            Log.e(TAG, "Cannot create the private Excel draft directory");
            return;
        }
        AtomicFile atomicFile = new AtomicFile(draftFile);
        FileOutputStream output = null;
        try {
            output = atomicFile.startWrite();
            DataOutputStream data = new DataOutputStream(output);
            data.writeInt(EXCEL_DRAFT_MAGIC);
            data.writeInt(EXCEL_DRAFT_VERSION);
            data.writeLong(record.getId());
            data.writeLong(record.getModifiedAt());
            data.writeInt(bytes.length);
            data.write(bytes);
            data.flush();
            atomicFile.finishWrite(output);
            output = null;
        } catch (IOException | RuntimeException error) {
            if (output != null) {
                atomicFile.failWrite(output);
            }
            Log.e(TAG, "Cannot persist the private Excel draft", error);
        }
    }

    @Nullable
    private File excelDraftFile(boolean createDirectory) {
        if (record == null) {
            return null;
        }
        File directory = new File(getNoBackupFilesDir(), "document-drafts");
        if (createDirectory
                && !directory.isDirectory()
                && !directory.mkdirs()
                && !directory.isDirectory()) {
            return null;
        }
        return new File(directory, "excel-" + record.getId() + ".draft");
    }

    private void deleteExcelDraft() {
        File draftFile = excelDraftFile(false);
        if (draftFile != null) {
            new AtomicFile(draftFile).delete();
        }
    }

    private static void recycle(List<Bitmap> bitmaps) {
        for (Bitmap bitmap : bitmaps) {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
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
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        persistExcelDraftIfNeeded();
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onStop() {
        persistExcelDraftIfNeeded();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        released = true;
        ioExecutor.shutdownNow();
        super.onDestroy();
    }
}
