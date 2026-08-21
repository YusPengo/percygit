package com.percy.typhoto;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.AlignmentSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.BulletSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.util.AtomicFile;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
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
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Word、Excel、PDF、Markdown 文字记录的内置编辑与预览页面。 */
public final class DocumentEditorActivity extends AppCompatActivity {
    public static final String EXTRA_RECORD_ID = "record_id";
    private static final String TAG = "DocumentEditor";
    private static final int MAX_PREVIEW_PDF_PAGES = 6;
    private static final int EXCEL_DRAFT_MAGIC = 0x5459584C;
    private static final int EXCEL_DRAFT_VERSION = 1;
    private static final long MAX_EXCEL_DRAFT_BYTES =
            (long) ExcelGridEditorView.MAX_TEXT_CHARS * 4L + 128L;
    private static final String UI_PREFERENCES = "document_editor_ui";
    private static final String KEY_DARK_MODE = "dark_mode";
    private static final int MAX_UNDO_STEPS = 50;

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
    private HorizontalScrollView formatToolbar;
    private View moreToolbar;
    private View rootView;
    private View workspaceView;
    private boolean darkMode;
    private boolean loadingContent;
    private boolean restoringHistory;
    private boolean formatToolsExpanded;
    private boolean moreToolsExpanded;
    private final ArrayDeque<Spanned> undoStack = new ArrayDeque<>();
    private final ArrayDeque<Spanned> redoStack = new ArrayDeque<>();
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
        SharedPreferences preferences = getSharedPreferences(UI_PREFERENCES, MODE_PRIVATE);
        darkMode = preferences.getBoolean(KEY_DARK_MODE, false);
        applyDocumentTheme();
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
        formatToolbar = findViewById(R.id.document_format_toolbar);
        moreToolbar = findViewById(R.id.document_more_toolbar);
        rootView = findViewById(R.id.document_editor_root);
        workspaceView = findViewById(R.id.document_editor_workspace);
    }

    private void bindActions() {
        findViewById(R.id.button_document_back).setOnClickListener(view -> handleBack());
        findViewById(R.id.button_document_edit).setOnClickListener(view -> showEditor());
        findViewById(R.id.button_document_preview).setOnClickListener(view -> showPreview());
        findViewById(R.id.button_document_save).setOnClickListener(
                view -> saveDocument(null));
        findViewById(R.id.button_document_format_tools).setOnClickListener(
                view -> toggleFormatToolbar());
        findViewById(R.id.button_document_more).setOnClickListener(
                view -> toggleMoreToolbar());
        findViewById(R.id.button_document_theme).setOnClickListener(view -> toggleTheme());
        findViewById(R.id.button_document_rename).setOnClickListener(
                view -> showRenameDialog());
        findViewById(R.id.button_document_category).setOnClickListener(
                view -> showCategoryDialog());
        findViewById(R.id.button_document_export).setOnClickListener(view -> {
            if (dirty) {
                saveDocument(this::showExportPanel);
            } else {
                showExportPanel();
            }
        });
        bindWordFormattingActions();
        contentEditor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(
                    CharSequence text, int start, int count, int after) {
                if (!loadingContent && !restoringHistory) {
                    pushUndoSnapshot();
                    redoStack.clear();
                }
            }

            @Override
            public void onTextChanged(
                    CharSequence text, int start, int before, int count) {
                if (!loadingContent) {
                    dirty = true;
                }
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

    private void bindWordFormattingActions() {
        findViewById(R.id.button_document_undo).setOnClickListener(view -> undoEdit());
        findViewById(R.id.button_document_redo).setOnClickListener(view -> redoEdit());
        findViewById(R.id.button_document_style).setOnClickListener(this::showStyleMenu);
        findViewById(R.id.button_document_bold).setOnClickListener(
                view -> toggleStyle(Typeface.BOLD));
        findViewById(R.id.button_document_italic).setOnClickListener(
                view -> toggleStyle(Typeface.ITALIC));
        findViewById(R.id.button_document_underline).setOnClickListener(
                view -> toggleSimpleSpan(UnderlineSpan.class));
        findViewById(R.id.button_document_strike).setOnClickListener(
                view -> toggleSimpleSpan(StrikethroughSpan.class));
        findViewById(R.id.button_document_font_size).setOnClickListener(this::showFontSizeMenu);
        findViewById(R.id.button_document_text_color).setOnClickListener(this::showTextColorMenu);
        findViewById(R.id.button_document_highlight).setOnClickListener(this::showHighlightMenu);
        findViewById(R.id.button_document_alignment).setOnClickListener(this::showAlignmentMenu);
        findViewById(R.id.button_document_bullet).setOnClickListener(view -> toggleBullet());
        findViewById(R.id.button_document_indent_less).setOnClickListener(
                view -> changeIndent(-32));
        findViewById(R.id.button_document_indent_more).setOnClickListener(
                view -> changeIndent(32));
    }

    private void toggleFormatToolbar() {
        if (!isWord()) {
            return;
        }
        formatToolsExpanded = !formatToolsExpanded;
        formatToolbar.setVisibility(formatToolsExpanded ? View.VISIBLE : View.GONE);
    }

    private void toggleMoreToolbar() {
        moreToolsExpanded = !moreToolsExpanded;
        moreToolbar.setVisibility(moreToolsExpanded ? View.VISIBLE : View.GONE);
    }

    private void toggleTheme() {
        darkMode = !darkMode;
        getSharedPreferences(UI_PREFERENCES, MODE_PRIVATE)
                .edit().putBoolean(KEY_DARK_MODE, darkMode).apply();
        applyDocumentTheme();
        if (previewScroll.getVisibility() == View.VISIBLE && !isImportedPdfReadOnly()) {
            showPreview();
        }
    }

    private void applyDocumentTheme() {
        int background = darkMode ? 0xFF101318 : getColor(R.color.ty_background);
        int surface = themeSurface();
        int primary = themePrimaryText();
        int secondary = themeSecondaryText();
        rootView.setBackgroundColor(background);
        int[] surfaceViews = new int[]{
                R.id.document_editor_app_bar,
                R.id.document_editor_file_info,
                R.id.document_editor_primary_actions,
                R.id.document_format_toolbar,
                R.id.document_more_toolbar
        };
        for (int viewId : surfaceViews) {
            findViewById(viewId).setBackgroundColor(surface);
        }
        workspaceView.setBackground(roundedBackground(surface,
                darkMode ? 0xFF3B4554 : 0xFFD0D5DD, dp(16)));
        ((TextView) findViewById(R.id.document_editor_title)).setTextColor(primary);
        fileNameView.setTextColor(primary);
        formatView.setTextColor(secondary);
        categoryView.setTextColor(secondary);
        ((TextView) findViewById(R.id.document_editor_progress_text)).setTextColor(secondary);
        contentEditor.setTextColor(primary);
        contentEditor.setHintTextColor(secondary);
        contentEditor.setBackgroundColor(surface);
        previewScroll.setBackgroundColor(surface);
        previewPages.setBackgroundColor(surface);
        excelGridEditor.setDarkMode(darkMode);
        TextView themeButton = findViewById(R.id.button_document_theme);
        themeButton.setText(darkMode
                ? R.string.document_editor_light_mode
                : R.string.document_editor_dark_mode);
        int[] toolButtons = new int[]{
                R.id.button_document_undo, R.id.button_document_redo,
                R.id.button_document_style, R.id.button_document_bold,
                R.id.button_document_italic, R.id.button_document_underline,
                R.id.button_document_strike, R.id.button_document_font_size,
                R.id.button_document_text_color, R.id.button_document_highlight,
                R.id.button_document_alignment, R.id.button_document_bullet,
                R.id.button_document_indent_less, R.id.button_document_indent_more
        };
        for (int viewId : toolButtons) {
            TextView button = findViewById(viewId);
            button.setTextColor(primary);
            button.setBackground(roundedBackground(
                    darkMode ? 0xFF242A34 : 0xFFF7F8FA,
                    darkMode ? 0xFF475467 : 0xFFD0D5DD,
                    dp(10)));
        }
        if (findViewById(R.id.button_document_back) instanceof android.widget.ImageButton) {
            android.widget.ImageButton back = findViewById(R.id.button_document_back);
            if (back.getDrawable() != null) {
                back.getDrawable().mutate().setTint(primary);
            }
        }
        getWindow().setStatusBarColor(surface);
        getWindow().setNavigationBarColor(surface);
        int systemUi = getWindow().getDecorView().getSystemUiVisibility();
        int lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(
                darkMode ? systemUi & ~lightFlags : systemUi | lightFlags);
    }

    private GradientDrawable roundedBackground(int color, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private int themeSurface() {
        return darkMode ? 0xFF171B22 : Color.WHITE;
    }

    private int themePrimaryText() {
        return darkMode ? 0xFFF4F7FB : getColor(R.color.ty_text_primary);
    }

    private int themeSecondaryText() {
        return darkMode ? 0xFFB7C0CE : getColor(R.color.ty_text_secondary);
    }

    private void showStyleMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 0, 0, R.string.document_editor_style_body);
        menu.getMenu().add(0, 1, 1, R.string.document_editor_style_heading_1);
        menu.getMenu().add(0, 2, 2, R.string.document_editor_style_heading_2);
        menu.getMenu().add(0, 3, 3, R.string.document_editor_style_heading_3);
        menu.setOnMenuItemClickListener(item -> {
            int size = item.getItemId() == 1 ? 28
                    : item.getItemId() == 2 ? 23
                    : item.getItemId() == 3 ? 19 : 16;
            applyParagraphStyle(size, item.getItemId() != 0);
            return true;
        });
        menu.show();
    }

    private void showFontSizeMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        int[] sizes = new int[]{10, 12, 14, 16, 18, 24, 32, 48};
        for (int index = 0; index < sizes.length; index++) {
            menu.getMenu().add(0, sizes[index], index, sizes[index] + " sp");
        }
        menu.setOnMenuItemClickListener(item -> {
            int[] range = selectedCharacterRange();
            if (range == null) return true;
            pushFormattingSnapshot();
            removeSpans(AbsoluteSizeSpan.class, range[0], range[1]);
            contentEditor.getText().setSpan(
                    new AbsoluteSizeSpan(item.getItemId(), true), range[0], range[1],
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            finishFormatting(range);
            return true;
        });
        menu.show();
    }

    private void showTextColorMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 0, 0, R.string.document_editor_color_black);
        menu.getMenu().add(0, 1, 1, R.string.document_editor_color_red);
        menu.getMenu().add(0, 2, 2, R.string.document_editor_color_blue);
        menu.getMenu().add(0, 3, 3, R.string.document_editor_color_green);
        menu.setOnMenuItemClickListener(item -> {
            int[] range = selectedCharacterRange();
            if (range == null) return true;
            int[] colors = new int[]{darkMode ? Color.WHITE : Color.BLACK,
                    0xFFD92D20, 0xFF155EEF, 0xFF039855};
            pushFormattingSnapshot();
            removeSpans(ForegroundColorSpan.class, range[0], range[1]);
            contentEditor.getText().setSpan(new ForegroundColorSpan(colors[item.getItemId()]),
                    range[0], range[1], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            finishFormatting(range);
            return true;
        });
        menu.show();
    }

    private void showHighlightMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 0, 0, R.string.document_editor_highlight_none);
        menu.getMenu().add(0, 1, 1, R.string.document_editor_highlight_yellow);
        menu.getMenu().add(0, 2, 2, R.string.document_editor_highlight_green);
        menu.getMenu().add(0, 3, 3, R.string.document_editor_highlight_cyan);
        menu.setOnMenuItemClickListener(item -> {
            int[] range = selectedCharacterRange();
            if (range == null) return true;
            pushFormattingSnapshot();
            removeSpans(BackgroundColorSpan.class, range[0], range[1]);
            int[] colors = new int[]{Color.TRANSPARENT, 0xFFFFE66D, 0xFFB7EB8F, 0xFF87E8DE};
            if (item.getItemId() != 0) {
                contentEditor.getText().setSpan(
                        new BackgroundColorSpan(colors[item.getItemId()]),
                        range[0], range[1], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            finishFormatting(range);
            return true;
        });
        menu.show();
    }

    private void showAlignmentMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 0, 0, R.string.document_editor_align_left);
        menu.getMenu().add(0, 1, 1, R.string.document_editor_align_center);
        menu.getMenu().add(0, 2, 2, R.string.document_editor_align_right);
        menu.setOnMenuItemClickListener(item -> {
            int[] range = selectedParagraphRange();
            if (!hasParagraphContent(range)) return true;
            pushFormattingSnapshot();
            removeSpans(AlignmentSpan.class, range[0], range[1]);
            Layout.Alignment alignment = item.getItemId() == 1
                    ? Layout.Alignment.ALIGN_CENTER
                    : item.getItemId() == 2
                            ? Layout.Alignment.ALIGN_OPPOSITE
                            : Layout.Alignment.ALIGN_NORMAL;
            contentEditor.getText().setSpan(new AlignmentSpan.Standard(alignment),
                    range[0], range[1], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            finishFormatting(range);
            return true;
        });
        menu.show();
    }

    private void toggleStyle(int targetStyle) {
        int[] range = selectedCharacterRange();
        if (range == null) return;
        pushFormattingSnapshot();
        Editable editable = contentEditor.getText();
        boolean found = false;
        for (StyleSpan span : editable.getSpans(range[0], range[1], StyleSpan.class)) {
            int style = span.getStyle();
            if ((style & targetStyle) != 0) {
                found = true;
                editable.removeSpan(span);
                int remainder = style & ~targetStyle;
                if (remainder != Typeface.NORMAL) {
                    editable.setSpan(new StyleSpan(remainder), range[0], range[1],
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        if (!found) {
            editable.setSpan(new StyleSpan(targetStyle), range[0], range[1],
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        finishFormatting(range);
    }

    private void toggleSimpleSpan(Class<?> type) {
        int[] range = selectedCharacterRange();
        if (range == null) return;
        pushFormattingSnapshot();
        Editable editable = contentEditor.getText();
        Object[] spans = editable.getSpans(range[0], range[1], type);
        for (Object span : spans) editable.removeSpan(span);
        if (spans.length == 0) {
            Object span = type == UnderlineSpan.class
                    ? new UnderlineSpan() : new StrikethroughSpan();
            editable.setSpan(span, range[0], range[1], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        finishFormatting(range);
    }

    private void applyParagraphStyle(int size, boolean bold) {
        int[] range = selectedParagraphRange();
        if (!hasParagraphContent(range)) return;
        pushFormattingSnapshot();
        removeSpans(AbsoluteSizeSpan.class, range[0], range[1]);
        removeSpans(StyleSpan.class, range[0], range[1]);
        Editable editable = contentEditor.getText();
        editable.setSpan(new AbsoluteSizeSpan(size, true), range[0], range[1],
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (bold) {
            editable.setSpan(new StyleSpan(Typeface.BOLD), range[0], range[1],
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        finishFormatting(range);
    }

    private void toggleBullet() {
        int[] range = selectedParagraphRange();
        if (!hasParagraphContent(range)) return;
        pushFormattingSnapshot();
        Editable editable = contentEditor.getText();
        BulletSpan[] spans = editable.getSpans(range[0], range[1], BulletSpan.class);
        for (BulletSpan span : spans) editable.removeSpan(span);
        if (spans.length == 0) {
            editable.setSpan(new BulletSpan(dp(18)), range[0], range[1],
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        finishFormatting(range);
    }

    private void changeIndent(int delta) {
        int[] range = selectedParagraphRange();
        if (!hasParagraphContent(range)) return;
        pushFormattingSnapshot();
        Editable editable = contentEditor.getText();
        int margin = 0;
        for (LeadingMarginSpan span : editable.getSpans(
                range[0], range[1], LeadingMarginSpan.class)) {
            if (span instanceof BulletSpan) {
                continue;
            }
            margin = Math.max(margin, span.getLeadingMargin(true));
            editable.removeSpan(span);
        }
        margin = Math.max(0, Math.min(dp(240), margin + dp(delta)));
        if (margin > 0) {
            editable.setSpan(new LeadingMarginSpan.Standard(margin), range[0], range[1],
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        finishFormatting(range);
    }

    private int[] selectedCharacterRange() {
        int start = Math.min(contentEditor.getSelectionStart(), contentEditor.getSelectionEnd());
        int end = Math.max(contentEditor.getSelectionStart(), contentEditor.getSelectionEnd());
        if (start < 0 || end <= start) {
            Toast.makeText(this, R.string.document_editor_select_text, Toast.LENGTH_SHORT).show();
            return null;
        }
        return new int[]{start, end};
    }

    private int[] selectedParagraphRange() {
        Editable text = contentEditor.getText();
        int start = Math.max(0, Math.min(contentEditor.getSelectionStart(), text.length()));
        int end = Math.max(start, Math.min(contentEditor.getSelectionEnd(), text.length()));
        while (start > 0 && text.charAt(start - 1) != '\n') start--;
        while (end < text.length() && text.charAt(end) != '\n') end++;
        if (end == start && end < text.length()) end++;
        return new int[]{start, end};
    }

    private boolean hasParagraphContent(int[] range) {
        if (range[1] > range[0]) {
            return true;
        }
        Toast.makeText(this, R.string.document_editor_select_text, Toast.LENGTH_SHORT).show();
        return false;
    }

    private void removeSpans(Class<?> type, int start, int end) {
        Editable editable = contentEditor.getText();
        for (Object span : editable.getSpans(start, end, type)) {
            editable.removeSpan(span);
        }
    }

    private void finishFormatting(int[] range) {
        dirty = true;
        contentEditor.setSelection(range[0], range[1]);
        contentEditor.invalidate();
    }

    private void pushFormattingSnapshot() {
        pushUndoSnapshot();
        redoStack.clear();
    }

    private void pushUndoSnapshot() {
        if (contentEditor == null) return;
        undoStack.push(new SpannableString(contentEditor.getText()));
        while (undoStack.size() > MAX_UNDO_STEPS) {
            undoStack.removeLast();
        }
    }

    private void undoEdit() {
        if (undoStack.isEmpty()) return;
        redoStack.push(new SpannableString(contentEditor.getText()));
        restoreEditorSnapshot(undoStack.pop());
    }

    private void redoEdit() {
        if (redoStack.isEmpty()) return;
        undoStack.push(new SpannableString(contentEditor.getText()));
        restoreEditorSnapshot(redoStack.pop());
    }

    private void restoreEditorSnapshot(Spanned snapshot) {
        restoringHistory = true;
        contentEditor.setText(snapshot);
        contentEditor.setSelection(contentEditor.length());
        restoringHistory = false;
        dirty = true;
    }

    private void attachRenamableLabels() {
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(R.id.document_editor_title),
                "document_editor_title",
                24);
        attach(R.id.button_document_edit, "document_editor_edit", 10);
        attach(R.id.button_document_preview, "document_editor_preview", 10);
        attach(R.id.button_document_format_tools, "document_editor_format_tools", 10);
        attach(R.id.button_document_save, "document_editor_save", 10);
        attach(R.id.button_document_more, "document_editor_more", 10);
        attach(R.id.button_document_rename, "document_editor_rename", 10);
        attach(R.id.button_document_category, "document_editor_category", 10);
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
        loadingContent = true;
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
            contentEditor.setText(isWord()
                    ? DocumentRichText.decode(record.getEditableText())
                    : record.getEditableText());
            contentEditor.setSelection(contentEditor.length());
        }
        loadingContent = false;
        undoStack.clear();
        redoStack.clear();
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
        findViewById(R.id.button_document_format_tools).setVisibility(
                isWord() && !readOnly ? View.VISIBLE : View.GONE);
        if (!isWord() || readOnly) {
            formatToolsExpanded = false;
            formatToolbar.setVisibility(View.GONE);
        }
        excelGridEditor.setEditingEnabled(!readOnly);
    }

    private int hintForFormat(String format) {
        if (FileRecordEntry.FORMAT_XLSX.equals(format)) {
            return R.string.document_editor_excel_hint;
        }
        if (FileRecordEntry.FORMAT_PDF.equals(format)) {
            return R.string.document_editor_pdf_hint;
        }
        if (FileRecordEntry.FORMAT_MARKDOWN.equals(format)) {
            return R.string.document_editor_markdown_hint;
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
        formatToolbar.setVisibility(isWord() && formatToolsExpanded ? View.VISIBLE : View.GONE);
        moreToolbar.setVisibility(moreToolsExpanded ? View.VISIBLE : View.GONE);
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
        formatToolbar.setVisibility(View.GONE);
        moreToolbar.setVisibility(View.GONE);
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
        message.setTextColor(themePrimaryText());
        message.setTextSize(16f);
        message.setLineSpacing(dp(4), 1f);
        message.setPadding(dp(14), dp(14), dp(14), dp(14));
        message.setBackgroundColor(themeSurface());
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
        if (isExcel()) {
            preview.setText(excelPreview(content));
        } else if (isWord()) {
            preview.setText(DocumentRichText.decode(content));
        } else if (isMarkdown()) {
            preview.setText(MarkdownRenderer.render(content, darkMode));
        } else {
            preview.setText(content);
        }
        preview.setTextColor(themePrimaryText());
        preview.setTextSize(16f);
        preview.setLineSpacing(dp(4), 1f);
        preview.setPadding(dp(14), dp(14), dp(14), dp(14));
        preview.setBackgroundColor(themeSurface());
        if (isExcel()) {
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
                    limit.setTextColor(themeSecondaryText());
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
                R.id.button_document_format_tools,
                R.id.button_document_save,
                R.id.button_document_more,
                R.id.button_document_theme,
                R.id.button_document_rename,
                R.id.button_document_category,
                R.id.button_document_export,
                R.id.button_document_undo,
                R.id.button_document_redo,
                R.id.button_document_style,
                R.id.button_document_bold,
                R.id.button_document_italic,
                R.id.button_document_underline,
                R.id.button_document_strike,
                R.id.button_document_font_size,
                R.id.button_document_text_color,
                R.id.button_document_highlight,
                R.id.button_document_alignment,
                R.id.button_document_bullet,
                R.id.button_document_indent_less,
                R.id.button_document_indent_more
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

    private boolean isWord() {
        return record != null
                && FileRecordEntry.FORMAT_DOCX.equals(record.getFormat());
    }

    private boolean isMarkdown() {
        return record != null
                && FileRecordEntry.FORMAT_MARKDOWN.equals(record.getFormat());
    }

    private boolean isImportedPdfReadOnly() {
        return record != null
                && record.isImported()
                && FileRecordEntry.FORMAT_PDF.equals(record.getFormat());
    }

    @NonNull
    private String currentContent() {
        if (isExcel()) {
            return excelGridEditor.toTsv();
        }
        if (isWord()) {
            return DocumentRichText.encode(contentEditor.getText());
        }
        return contentEditor.getText().toString();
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
