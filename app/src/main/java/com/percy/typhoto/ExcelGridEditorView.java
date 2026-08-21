package com.percy.typhoto;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.util.SparseIntArray;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

/**
 * 轻量 Excel 单元格编辑器。
 *
 * <p>表格主体按可见区域绘制，只为当前选中的单元格创建一个输入框，避免大表格为每个
 * 单元格创建 View。内部数据使用 TSV（制表符分列、换行符分行）与现有文档编解码器衔接。
 */
public final class ExcelGridEditorView extends FrameLayout {
    public static final int MAX_ROWS = 50_000;
    public static final int MAX_COLUMNS = 1_024;
    public static final int MAX_CELLS = 50_000;
    public static final int MAX_TEXT_CHARS = 2_000_000;

    private static final int MIN_VISIBLE_ROWS = 18;
    private static final int MIN_VISIBLE_COLUMNS = 6;
    private static final int ROW_EXPANSION = 10;
    private static final int COLUMN_EXPANSION = 4;
    private static final int MAX_DRAW_TEXT_LENGTH = 512;

    private final int cellWidth;
    private final int cellHeight;
    private final int rowHeaderWidth;
    private final int columnHeaderHeight;

    private final SparseArray<SparseArray<String>> cells = new SparseArray<>();
    private final SparseIntArray rowLengths = new SparseIntArray();
    private final HorizontalScrollView horizontalScroll;
    private final ScrollView verticalScroll;
    private final FrameLayout sheetContainer;
    private final SheetSurface sheetSurface;
    private final EditText cellEditor;

    private int dataRowCount;
    private int totalCellSlots;
    private int totalTextChars;
    private int totalSerializedChars;
    private int visibleRows = MIN_VISIBLE_ROWS;
    private int visibleColumns = MIN_VISIBLE_COLUMNS;
    private int selectedRow = -1;
    private int selectedColumn = -1;
    private boolean syncingEditor;
    private boolean editingEnabled = true;
    private boolean darkMode;
    @Nullable
    private OnContentChangedListener contentChangedListener;
    @Nullable
    private OnLimitReachedListener limitReachedListener;

    public ExcelGridEditorView(@NonNull Context context) {
        this(context, null);
    }

    public ExcelGridEditorView(
            @NonNull Context context,
            @Nullable AttributeSet attributes) {
        this(context, attributes, 0);
    }

    public ExcelGridEditorView(
            @NonNull Context context,
            @Nullable AttributeSet attributes,
            int defStyleAttr) {
        super(context, attributes, defStyleAttr);
        cellWidth = dp(112);
        cellHeight = dp(46);
        rowHeaderWidth = dp(48);
        columnHeaderHeight = dp(38);

        setBackgroundColor(ContextCompat.getColor(context, R.color.ty_surface));

        horizontalScroll = new HorizontalScrollView(context);
        horizontalScroll.setFillViewport(false);
        horizontalScroll.setHorizontalScrollBarEnabled(true);
        horizontalScroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);

        verticalScroll = new ScrollView(context);
        verticalScroll.setFillViewport(false);
        verticalScroll.setVerticalScrollBarEnabled(true);
        verticalScroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);

        sheetContainer = new FrameLayout(context);
        sheetSurface = new SheetSurface(context);
        sheetContainer.addView(
                sheetSurface,
                new FrameLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT,
                        LayoutParams.MATCH_PARENT));

        cellEditor = new EditText(context);
        cellEditor.setSingleLine(true);
        cellEditor.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        cellEditor.setTextSize(14f);
        cellEditor.setTextColor(ContextCompat.getColor(context, R.color.ty_text_primary));
        cellEditor.setPadding(dp(7), 0, dp(7), 0);
        cellEditor.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        cellEditor.setInputType(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        cellEditor.setFilters(
                new InputFilter[]{new InputFilter.LengthFilter(MAX_TEXT_CHARS)});
        cellEditor.setBackground(selectedCellBackground());
        cellEditor.setVisibility(GONE);
        sheetContainer.addView(cellEditor);

        verticalScroll.addView(
                sheetContainer,
                new ScrollView.LayoutParams(
                        LayoutParams.WRAP_CONTENT,
                        LayoutParams.WRAP_CONTENT));
        horizontalScroll.addView(
                verticalScroll,
                new HorizontalScrollView.LayoutParams(
                        LayoutParams.WRAP_CONTENT,
                        LayoutParams.MATCH_PARENT));
        addView(
                horizontalScroll,
                new FrameLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT,
                        LayoutParams.MATCH_PARENT));

        cellEditor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(
                    CharSequence text, int start, int count, int after) {
                // 无需处理。
            }

            @Override
            public void onTextChanged(
                    CharSequence text, int start, int before, int count) {
                if (syncingEditor || selectedRow < 0 || selectedColumn < 0) {
                    return;
                }
                String value = normalizeCell(text == null ? "" : text.toString());
                if (value.equals(cellValue(selectedRow, selectedColumn))) {
                    return;
                }
                if (!setCellValue(selectedRow, selectedColumn, value)) {
                    syncingEditor = true;
                    cellEditor.setText(cellValue(selectedRow, selectedColumn));
                    cellEditor.setSelection(cellEditor.length());
                    syncingEditor = false;
                    if (limitReachedListener != null) {
                        limitReachedListener.onLimitReached();
                    }
                    return;
                }
                sheetSurface.invalidate();
                if (contentChangedListener != null) {
                    contentChangedListener.onContentChanged();
                }
            }

            @Override
            public void afterTextChanged(Editable editable) {
                // 无需处理。
            }
        });

        updateSheetSize();
    }

    /**
     * 加载 TSV 内容。输入限制与 {@link SimpleDocumentCodec} 的 XLSX 上限保持一致。
     *
     * @throws IllegalArgumentException 内容超过可编辑网格上限时抛出
     */
    public void setTsv(@Nullable String source) {
        String normalized = source == null
                ? "" : source.replace("\r\n", "\n").replace('\r', '\n');
        if (normalized.length() > MAX_TEXT_CHARS) {
            throw gridLimitException();
        }
        String[] rows = normalized.split("\n", -1);
        if (rows.length > MAX_ROWS) {
            throw gridLimitException();
        }

        SparseArray<SparseArray<String>> parsedCells = new SparseArray<>();
        SparseIntArray parsedRowLengths = new SparseIntArray();
        int parsedCellSlots = 0;
        int parsedTextChars = 0;
        for (int row = 0; row < rows.length; row++) {
            String[] rowCells = rows[row].split("\t", -1);
            if (rowCells.length > MAX_COLUMNS
                    || parsedCellSlots + rowCells.length > MAX_CELLS) {
                throw gridLimitException();
            }
            parsedRowLengths.put(row, rowCells.length);
            parsedCellSlots += rowCells.length;
            for (int column = 0; column < rowCells.length; column++) {
                String value = normalizeCell(rowCells[column]);
                if (!value.isEmpty()) {
                    if (parsedTextChars + value.length() > MAX_TEXT_CHARS) {
                        throw gridLimitException();
                    }
                    parsedTextChars += value.length();
                    SparseArray<String> values = parsedCells.get(row);
                    if (values == null) {
                        values = new SparseArray<>();
                        parsedCells.put(row, values);
                    }
                    values.put(column, value);
                }
            }
        }

        hideCellEditor();
        cells.clear();
        for (int index = 0; index < parsedCells.size(); index++) {
            cells.put(parsedCells.keyAt(index), parsedCells.valueAt(index));
        }
        rowLengths.clear();
        for (int index = 0; index < parsedRowLengths.size(); index++) {
            rowLengths.put(
                    parsedRowLengths.keyAt(index),
                    parsedRowLengths.valueAt(index));
        }
        dataRowCount = rows.length;
        totalCellSlots = parsedCellSlots;
        totalTextChars = parsedTextChars;
        totalSerializedChars = normalized.length();
        visibleRows = Math.min(
                MAX_ROWS,
                Math.max(MIN_VISIBLE_ROWS, dataRowCount + ROW_EXPANSION));
        visibleColumns = Math.min(
                MAX_COLUMNS,
                Math.max(MIN_VISIBLE_COLUMNS, maximumRowLength() + COLUMN_EXPANSION));
        updateSheetSize();
        horizontalScroll.scrollTo(0, 0);
        verticalScroll.scrollTo(0, 0);
        sheetSurface.invalidate();
    }

    /** 返回供 XLSX 编解码器保存的 TSV 内容。 */
    @NonNull
    public String toTsv() {
        StringBuilder output = new StringBuilder();
        for (int row = 0; row < dataRowCount; row++) {
            if (row > 0) {
                output.append('\n');
            }
            int length = rowLengths.get(row, 0);
            for (int column = 0; column < length; column++) {
                if (column > 0) {
                    output.append('\t');
                }
                output.append(cellValue(row, column));
            }
        }
        return output.toString();
    }

    public void setOnContentChangedListener(
            @Nullable OnContentChangedListener listener) {
        contentChangedListener = listener;
    }

    public void setOnLimitReachedListener(@Nullable OnLimitReachedListener listener) {
        limitReachedListener = listener;
    }

    public void setEditingEnabled(boolean enabled) {
        editingEnabled = enabled;
        if (!enabled) {
            hideCellEditor();
        }
        sheetSurface.setEnabled(enabled && isEnabled());
    }

    /** 将表格表面与单元格输入框切换为文档编辑页的白天/暗黑配色。 */
    public void setDarkMode(boolean enabled) {
        darkMode = enabled;
        int surface = enabled ? 0xFF171B22
                : ContextCompat.getColor(getContext(), R.color.ty_surface);
        int text = enabled ? 0xFFF4F7FB
                : ContextCompat.getColor(getContext(), R.color.ty_text_primary);
        setBackgroundColor(surface);
        cellEditor.setTextColor(text);
        cellEditor.setBackground(selectedCellBackground());
        sheetSurface.updateColors();
    }

    /** 提交当前输入并关闭软键盘，供切换到预览页时使用。 */
    public void finishEditing() {
        InputMethodManager keyboard = (InputMethodManager)
                getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) {
            keyboard.hideSoftInputFromWindow(cellEditor.getWindowToken(), 0);
        }
        hideCellEditor();
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        horizontalScroll.setEnabled(enabled);
        verticalScroll.setEnabled(enabled);
        sheetSurface.setEnabled(enabled && editingEnabled);
        cellEditor.setEnabled(enabled && editingEnabled);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (height <= 0) {
            return;
        }
        android.view.ViewGroup.LayoutParams params = verticalScroll.getLayoutParams();
        if (params != null && params.height != height) {
            params.height = height;
            verticalScroll.setLayoutParams(params);
        }
    }

    private void selectCell(int row, int column) {
        if (!editingEnabled || !isEnabled()
                || row < 0 || row >= visibleRows
                || column < 0 || column >= visibleColumns) {
            return;
        }
        selectedRow = row;
        selectedColumn = column;
        expandGridNearEdge(row, column);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                cellWidth,
                cellHeight);
        params.leftMargin = rowHeaderWidth + column * cellWidth;
        params.topMargin = columnHeaderHeight + row * cellHeight;
        cellEditor.setLayoutParams(params);
        cellEditor.setHint(columnName(column) + (row + 1));

        syncingEditor = true;
        cellEditor.setText(cellValue(row, column));
        cellEditor.setSelection(cellEditor.length());
        syncingEditor = false;
        cellEditor.setVisibility(VISIBLE);
        cellEditor.requestFocus();
        sheetSurface.invalidate();

        InputMethodManager keyboard = (InputMethodManager)
                getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) {
            keyboard.showSoftInput(cellEditor, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideCellEditor() {
        selectedRow = -1;
        selectedColumn = -1;
        cellEditor.clearFocus();
        cellEditor.setVisibility(GONE);
        sheetSurface.invalidate();
    }

    private boolean setCellValue(int row, int column, @NonNull String value) {
        String previousValue = cellValue(row, column);
        long updatedTextChars =
                (long) totalTextChars - previousValue.length() + value.length();
        if (updatedTextChars > MAX_TEXT_CHARS || updatedTextChars < 0L) {
            return false;
        }
        int previousLength = rowLengths.get(row, 0);
        if (!value.isEmpty()) {
            int updatedLength = Math.max(previousLength, column + 1);
            int updatedRows = Math.max(dataRowCount, row + 1);
            int updatedCellSlots =
                    totalCellSlots + updatedLength - previousLength;
            int updatedLengthEntries =
                    rowLengths.size() + (previousLength == 0 ? 1 : 0);
            long encodedCellSlots =
                    (long) updatedCellSlots + updatedRows - updatedLengthEntries;
            long updatedSerializedChars =
                    (long) totalSerializedChars
                            - previousValue.length()
                            + value.length()
                            + Math.max(0, updatedLength - 1)
                            - Math.max(0, previousLength - 1)
                            + updatedRows
                            - dataRowCount;
            if (encodedCellSlots > MAX_CELLS
                    || updatedSerializedChars > MAX_TEXT_CHARS) {
                return false;
            }

            SparseArray<String> rowValues = cells.get(row);
            if (rowValues == null) {
                rowValues = new SparseArray<>();
                cells.put(row, rowValues);
            }
            rowValues.put(column, value);
            if (updatedLength != previousLength) {
                rowLengths.put(row, updatedLength);
                totalCellSlots = updatedCellSlots;
            }
            dataRowCount = updatedRows;
            totalTextChars = (int) updatedTextChars;
            totalSerializedChars = (int) updatedSerializedChars;
        } else {
            SparseArray<String> rowValues = cells.get(row);
            if (rowValues != null) {
                rowValues.remove(column);
                if (rowValues.size() == 0) {
                    cells.remove(row);
                }
            }
            totalTextChars = (int) updatedTextChars;
            trimTrailingEmptyStructure(row);
            recomputeStructureTotals();
        }
        return true;
    }

    private void trimTrailingEmptyStructure(int changedRow) {
        SparseArray<String> changedValues = cells.get(changedRow);
        if (changedValues == null || changedValues.size() == 0) {
            rowLengths.delete(changedRow);
        } else {
            rowLengths.put(
                    changedRow,
                    changedValues.keyAt(changedValues.size() - 1) + 1);
        }

        int lastContentRow = cells.size() == 0
                ? -1 : cells.keyAt(cells.size() - 1);
        for (int index = rowLengths.size() - 1; index >= 0; index--) {
            if (rowLengths.keyAt(index) <= lastContentRow) {
                break;
            }
            rowLengths.removeAt(index);
        }
        dataRowCount = Math.max(1, lastContentRow + 1);
    }

    private void recomputeStructureTotals() {
        int slots = 0;
        long serializedChars =
                (long) totalTextChars + Math.max(0, dataRowCount - 1);
        for (int index = 0; index < rowLengths.size(); index++) {
            int length = rowLengths.valueAt(index);
            slots += length;
            serializedChars += Math.max(0, length - 1);
        }
        totalCellSlots = slots;
        totalSerializedChars = (int) Math.min(Integer.MAX_VALUE, serializedChars);
    }

    @NonNull
    private String cellValue(int row, int column) {
        SparseArray<String> rowValues = cells.get(row);
        if (rowValues == null) {
            return "";
        }
        String value = rowValues.get(column);
        return value == null ? "" : value;
    }

    private void expandGridNearEdge(int row, int column) {
        int updatedRows = visibleRows;
        int updatedColumns = visibleColumns;
        if (row >= visibleRows - 2) {
            updatedRows = Math.min(MAX_ROWS, visibleRows + ROW_EXPANSION);
        }
        if (column >= visibleColumns - 2) {
            updatedColumns = Math.min(MAX_COLUMNS, visibleColumns + COLUMN_EXPANSION);
        }
        if (updatedRows != visibleRows || updatedColumns != visibleColumns) {
            visibleRows = updatedRows;
            visibleColumns = updatedColumns;
            updateSheetSize();
        }
    }

    private int maximumRowLength() {
        int maximum = 0;
        for (int index = 0; index < rowLengths.size(); index++) {
            maximum = Math.max(maximum, rowLengths.valueAt(index));
        }
        return maximum;
    }

    private void updateSheetSize() {
        long requestedWidth =
                (long) rowHeaderWidth + (long) visibleColumns * cellWidth;
        long requestedHeight =
                (long) columnHeaderHeight + (long) visibleRows * cellHeight;
        int width = (int) Math.min(Integer.MAX_VALUE - 8L, requestedWidth);
        int height = (int) Math.min(Integer.MAX_VALUE - 8L, requestedHeight);
        sheetContainer.setMinimumWidth(width);
        sheetContainer.setMinimumHeight(height);
        FrameLayout.LayoutParams surfaceParams =
                (FrameLayout.LayoutParams) sheetSurface.getLayoutParams();
        surfaceParams.width = width;
        surfaceParams.height = height;
        sheetSurface.setLayoutParams(surfaceParams);
        ScrollView.LayoutParams params = new ScrollView.LayoutParams(width, height);
        sheetContainer.setLayoutParams(params);
        sheetContainer.requestLayout();
        sheetSurface.invalidate();
    }

    @NonNull
    private GradientDrawable selectedCellBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(darkMode ? 0xFF171B22
                : ContextCompat.getColor(getContext(), R.color.ty_surface));
        background.setStroke(dp(2), ContextCompat.getColor(getContext(), R.color.ty_primary));
        return background;
    }

    @NonNull
    private static String normalizeCell(@NonNull String value) {
        return value.replace('\t', ' ')
                .replace('\r', ' ')
                .replace('\n', ' ');
    }

    @NonNull
    private static IllegalArgumentException gridLimitException() {
        return new IllegalArgumentException(
                "Excel 表格超过 50000 个单元格、200 万字符、50000 行或 1024 列的编辑上限");
    }

    @NonNull
    private static String columnName(int zeroBasedColumn) {
        StringBuilder name = new StringBuilder();
        int value = zeroBasedColumn + 1;
        while (value > 0) {
            int remainder = (value - 1) % 26;
            name.append((char) ('A' + remainder));
            value = (value - 1) / 26;
        }
        return name.reverse().toString();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    public interface OnContentChangedListener {
        void onContentChanged();
    }

    public interface OnLimitReachedListener {
        void onLimitReached();
    }

    private final class SheetSurface extends View {
        private final Paint headerBackgroundPaint = new Paint();
        private final Paint gridLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selectedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint headerTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint cellTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Rect clip = new Rect();

        private SheetSurface(@NonNull Context context) {
            super(context);
            setClickable(true);
            setFocusable(true);
            setContentDescription(
                    context.getString(R.string.document_editor_excel_grid_description));

            gridLinePaint.setStyle(Paint.Style.STROKE);
            gridLinePaint.setStrokeWidth(dp(1));
            selectedPaint.setColor(
                    ContextCompat.getColor(context, R.color.ty_primary));
            selectedPaint.setStyle(Paint.Style.STROKE);
            selectedPaint.setStrokeWidth(dp(2));

            headerTextPaint.setTextSize(dp(13));
            headerTextPaint.setTypeface(
                    Typeface.create("sans-serif", Typeface.BOLD));
            cellTextPaint.setTextSize(dp(14));
            updateColors();
        }

        private void updateColors() {
            headerBackgroundPaint.setColor(darkMode ? 0xFF242A34 : 0xFFF2F4F7);
            gridLinePaint.setColor(darkMode ? 0xFF475467
                    : ContextCompat.getColor(getContext(), R.color.ty_divider));
            headerTextPaint.setColor(darkMode ? 0xFFCBD5E1
                    : ContextCompat.getColor(getContext(), R.color.ty_text_secondary));
            cellTextPaint.setColor(darkMode ? 0xFFF4F7FB
                    : ContextCompat.getColor(getContext(), R.color.ty_text_primary));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!canvas.getClipBounds(clip)) {
                return;
            }
            canvas.drawColor(darkMode ? 0xFF171B22
                    : ContextCompat.getColor(getContext(), R.color.ty_surface));

            int startColumn = Math.max(
                    0, (clip.left - rowHeaderWidth) / cellWidth);
            int endColumn = Math.min(
                    visibleColumns - 1,
                    Math.max(0, (clip.right - rowHeaderWidth) / cellWidth));
            int startRow = Math.max(
                    0, (clip.top - columnHeaderHeight) / cellHeight);
            int endRow = Math.min(
                    visibleRows - 1,
                    Math.max(0, (clip.bottom - columnHeaderHeight) / cellHeight));

            canvas.drawRect(
                    clip.left,
                    0,
                    clip.right,
                    columnHeaderHeight,
                    headerBackgroundPaint);
            canvas.drawRect(
                    0,
                    clip.top,
                    rowHeaderWidth,
                    clip.bottom,
                    headerBackgroundPaint);

            for (int column = startColumn; column <= endColumn; column++) {
                float left = rowHeaderWidth + column * cellWidth;
                drawCenteredText(
                        canvas,
                        columnName(column),
                        headerTextPaint,
                        left,
                        0,
                        cellWidth,
                        columnHeaderHeight);
                canvas.drawRect(
                        left,
                        0,
                        left + cellWidth,
                        columnHeaderHeight,
                        gridLinePaint);
            }

            for (int row = startRow; row <= endRow; row++) {
                float top = columnHeaderHeight + row * cellHeight;
                drawCenteredText(
                        canvas,
                        String.valueOf(row + 1),
                        headerTextPaint,
                        0,
                        top,
                        rowHeaderWidth,
                        cellHeight);
                canvas.drawRect(
                        0,
                        top,
                        rowHeaderWidth,
                        top + cellHeight,
                        gridLinePaint);
                for (int column = startColumn; column <= endColumn; column++) {
                    float left = rowHeaderWidth + column * cellWidth;
                    canvas.drawRect(
                            left,
                            top,
                            left + cellWidth,
                            top + cellHeight,
                            gridLinePaint);
                    if (row == selectedRow && column == selectedColumn) {
                        canvas.drawRect(
                                left + dp(1),
                                top + dp(1),
                                left + cellWidth - dp(1),
                                top + cellHeight - dp(1),
                                selectedPaint);
                        continue;
                    }
                    String value = cellValue(row, column);
                    if (!value.isEmpty()) {
                        String drawingValue = value.length() > MAX_DRAW_TEXT_LENGTH
                                ? value.substring(0, MAX_DRAW_TEXT_LENGTH)
                                : value;
                        CharSequence display = TextUtils.ellipsize(
                                drawingValue,
                                cellTextPaint,
                                cellWidth - dp(12),
                                TextUtils.TruncateAt.END);
                        Paint.FontMetrics metrics = cellTextPaint.getFontMetrics();
                        float baseline = top + cellHeight / 2f
                                - (metrics.ascent + metrics.descent) / 2f;
                        canvas.drawText(
                                display,
                                0,
                                display.length(),
                                left + dp(6),
                                baseline,
                                cellTextPaint);
                    }
                }
            }

            canvas.drawRect(
                    0,
                    0,
                    rowHeaderWidth,
                    columnHeaderHeight,
                    gridLinePaint);
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent event) {
            if (!isEnabled()) {
                return false;
            }
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                performClick();
                float x = event.getX();
                float y = event.getY();
                if (x >= rowHeaderWidth && y >= columnHeaderHeight) {
                    int column = (int) ((x - rowHeaderWidth) / cellWidth);
                    int row = (int) ((y - columnHeaderHeight) / cellHeight);
                    selectCell(row, column);
                }
            }
            return true;
        }

        private void drawCenteredText(
                Canvas canvas,
                String value,
                Paint paint,
                float left,
                float top,
                float width,
                float height) {
            Paint.FontMetrics metrics = paint.getFontMetrics();
            float x = left + (width - paint.measureText(value)) / 2f;
            float y = top + height / 2f
                    - (metrics.ascent + metrics.descent) / 2f;
            canvas.drawText(value, x, y, paint);
        }
    }
}
