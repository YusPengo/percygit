package com.percy.typhoto;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 组合布局编辑预览。照片支持单指移动视窗内容、双指缩放；图片和视频均支持选择和排序。
 */
public final class CompositionPreviewView extends View {
    public interface SelectionListener {
        void onSelectionChanged(int selectedIndex, int itemCount);
    }

    private static final float MIN_ZOOM = 1f;
    private static final float MAX_ZOOM = 4f;

    private static final class PreviewItem {
        final android.net.Uri uri;
        Bitmap bitmap;
        float zoom = 1f;
        float panX;
        float panY;

        PreviewItem(android.net.Uri uri, @Nullable Bitmap bitmap) {
            this.uri = uri;
            this.bitmap = bitmap;
        }
    }

    private final Paint bitmapPaint = new Paint(
            Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint cellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint numberPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF contentBounds = new RectF();
    private final List<PreviewItem> items = new ArrayList<>();
    private final ScaleGestureDetector scaleDetector;
    private CompositionLayoutConfig.Mode mode = CompositionLayoutConfig.Mode.GRID;
    private SelectionListener selectionListener;
    private int selectedIndex;
    private boolean photoGridLayout;
    private float lastX;
    private float lastY;
    private boolean dragging;

    public CompositionPreviewView(Context context) {
        this(context, null);
    }

    public CompositionPreviewView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setFocusable(true);
        setClickable(true);
        cellPaint.setColor(Color.rgb(32, 35, 40));
        borderPaint.setStyle(Paint.Style.STROKE);
        numberPaint.setColor(Color.WHITE);
        numberPaint.setTextSize(dp(14));
        numberPaint.setFakeBoldText(true);
        numberPaint.setShadowLayer(dp(2), 0f, dp(1), Color.BLACK);
        scaleDetector = new ScaleGestureDetector(
                context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                        return selectedItem() != null;
                    }

                    @Override
                    public boolean onScale(@NonNull ScaleGestureDetector detector) {
                        PreviewItem item = selectedItem();
                        if (item == null) {
                            return false;
                        }
                        item.zoom = clamp(
                                item.zoom * detector.getScaleFactor(),
                                MIN_ZOOM,
                                MAX_ZOOM);
                        invalidate();
                        return true;
                    }
                });
    }

    public void setItems(
            @NonNull List<android.net.Uri> sourceUris,
            @NonNull List<Bitmap> previews,
            boolean usePhotoGridLayout,
            @NonNull CompositionLayoutConfig initialConfig,
            int initialSelectedIndex) {
        release();
        int count = Math.min(sourceUris.size(), previews.size());
        for (int index = 0; index < count; index++) {
            PreviewItem item = new PreviewItem(sourceUris.get(index), previews.get(index));
            CompositionLayoutConfig.ItemTransform transform =
                    initialConfig.getTransform(index);
            item.zoom = transform.getZoom();
            item.panX = transform.getPanX();
            item.panY = transform.getPanY();
            items.add(item);
        }
        photoGridLayout = usePhotoGridLayout;
        mode = initialConfig.getMode();
        selectedIndex = items.isEmpty()
                ? -1
                : Math.max(0, Math.min(items.size() - 1, initialSelectedIndex));
        notifySelection();
        invalidate();
    }

    public void setSelectionListener(@Nullable SelectionListener listener) {
        selectionListener = listener;
        notifySelection();
    }

    public void setMode(@NonNull CompositionLayoutConfig.Mode newMode) {
        mode = newMode;
        invalidate();
    }

    @NonNull
    public CompositionLayoutConfig.Mode getMode() {
        return mode;
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public int getItemCount() {
        return items.size();
    }

    public void moveSelected(int offset) {
        if (selectedIndex < 0 || selectedIndex >= items.size()) {
            return;
        }
        int target = selectedIndex + offset;
        if (target < 0 || target >= items.size()) {
            return;
        }
        Collections.swap(items, selectedIndex, target);
        selectedIndex = target;
        notifySelection();
        invalidate();
    }

    public void resetSelectedTransform() {
        PreviewItem item = selectedItem();
        if (item == null) {
            return;
        }
        item.zoom = 1f;
        item.panX = 0f;
        item.panY = 0f;
        invalidate();
    }

    @NonNull
    public ArrayList<android.net.Uri> getOrderedUris() {
        ArrayList<android.net.Uri> result = new ArrayList<>(items.size());
        for (PreviewItem item : items) {
            result.add(item.uri);
        }
        return result;
    }

    @NonNull
    public CompositionLayoutConfig snapshotConfig() {
        List<CompositionLayoutConfig.ItemTransform> transforms =
                new ArrayList<>(items.size());
        for (PreviewItem item : items) {
            transforms.add(new CompositionLayoutConfig.ItemTransform(
                    item.zoom, item.panX, item.panY));
        }
        return new CompositionLayoutConfig(mode, transforms);
    }

    public void release() {
        for (PreviewItem item : items) {
            if (item.bitmap != null && !item.bitmap.isRecycled()) {
                item.bitmap.recycle();
            }
            item.bitmap = null;
        }
        items.clear();
        selectedIndex = -1;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        calculateContentBounds();
        canvas.drawColor(photoGridLayout
                ? Color.WHITE
                : Color.rgb(18, 20, 24));
        Paint outputPaint = cellPaint;
        outputPaint.setColor(photoGridLayout ? Color.WHITE : Color.BLACK);
        canvas.drawRect(contentBounds, outputPaint);

        int count = items.size();
        for (int index = 0; index < count; index++) {
            RectF cell = CompositionLayoutConfig.cellRect(
                    index,
                    count,
                    mode,
                    contentBounds.left,
                    contentBounds.top,
                    contentBounds.width(),
                    contentBounds.height());
            float gap = previewCellInset();
            cell.inset(gap, gap);
            RectF mediaViewport = mediaViewport(cell);
            drawItem(canvas, items.get(index), mediaViewport);

            borderPaint.setColor(index == selectedIndex
                    ? getResources().getColor(R.color.ty_primary, getContext().getTheme())
                    : photoGridLayout
                            ? Color.argb(210, 48, 52, 59)
                            : Color.argb(210, 255, 255, 255));
            borderPaint.setStrokeWidth(index == selectedIndex ? dp(4) : dp(1.5f));
            canvas.drawRect(mediaViewport, borderPaint);
            canvas.drawText(
                    String.valueOf(index + 1),
                    mediaViewport.left + dp(8),
                    mediaViewport.top + dp(20),
                    numberPaint);
        }
    }

    private void drawItem(Canvas canvas, PreviewItem item, RectF destination) {
        cellPaint.setColor(photoGridLayout
                ? Color.WHITE
                : Color.rgb(45, 48, 54));
        canvas.drawRect(destination, cellPaint);
        Bitmap bitmap = item.bitmap;
        if (bitmap == null || bitmap.isRecycled()
                || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
            return;
        }
        CompositionLayoutConfig.ItemTransform transform =
                new CompositionLayoutConfig.ItemTransform(
                        item.zoom, item.panX, item.panY);
        RectF source = CompositionLayoutConfig.sourceCrop(
                bitmap.getWidth(),
                bitmap.getHeight(),
                destination.width(),
                destination.height(),
                transform);
        Rect sourcePixels = new Rect(
                Math.max(0, (int) Math.floor(source.left)),
                Math.max(0, (int) Math.floor(source.top)),
                Math.min(bitmap.getWidth(), (int) Math.ceil(source.right)),
                Math.min(bitmap.getHeight(), (int) Math.ceil(source.bottom)));
        int save = canvas.save();
        canvas.clipRect(destination);
        canvas.drawBitmap(bitmap, sourcePixels, destination, bitmapPaint);
        canvas.restoreToCount(save);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        scaleDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                requestFocus();
                selectedIndex = hitTest(event.getX(), event.getY());
                lastX = event.getX();
                lastY = event.getY();
                dragging = selectedIndex >= 0;
                notifySelection();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging && !scaleDetector.isInProgress()) {
                    PreviewItem item = selectedItem();
                    RectF cell = selectedCell();
                    if (item != null && cell.width() > 0f && cell.height() > 0f) {
                        float deltaX = event.getX() - lastX;
                        float deltaY = event.getY() - lastY;
                        item.panX = clamp(
                                item.panX - deltaX * 2f / cell.width() / item.zoom,
                                -1f,
                                1f);
                        item.panY = clamp(
                                item.panY - deltaY * 2f / cell.height() / item.zoom,
                                -1f,
                                1f);
                        invalidate();
                    }
                }
                lastX = event.getX();
                lastY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                performClick();
                dragging = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private int hitTest(float x, float y) {
        int count = items.size();
        for (int index = count - 1; index >= 0; index--) {
            RectF cell = CompositionLayoutConfig.cellRect(
                    index,
                    count,
                    mode,
                    contentBounds.left,
                    contentBounds.top,
                    contentBounds.width(),
                    contentBounds.height());
            if (cell.contains(x, y)) {
                return index;
            }
        }
        return -1;
    }

    @NonNull
    private RectF selectedCell() {
        if (selectedIndex < 0 || selectedIndex >= items.size()) {
            return new RectF();
        }
        RectF outerCell = CompositionLayoutConfig.cellRect(
                selectedIndex,
                items.size(),
                mode,
                contentBounds.left,
                contentBounds.top,
                contentBounds.width(),
                contentBounds.height());
        outerCell.inset(previewCellInset(), previewCellInset());
        return mediaViewport(outerCell);
    }

    @Nullable
    private PreviewItem selectedItem() {
        if (selectedIndex < 0 || selectedIndex >= items.size()) {
            return null;
        }
        return items.get(selectedIndex);
    }

    private void calculateContentBounds() {
        int outputWidth = CompositionLayoutConfig.outputWidth(mode, false);
        int outputHeight = CompositionLayoutConfig.outputHeight(mode, false);
        float availableWidth = Math.max(1f, getWidth() - getPaddingLeft() - getPaddingRight());
        float availableHeight = Math.max(1f, getHeight() - getPaddingTop() - getPaddingBottom());
        float scale = Math.min(
                availableWidth / outputWidth,
                availableHeight / outputHeight);
        float width = outputWidth * scale;
        float height = outputHeight * scale;
        float left = getPaddingLeft() + (availableWidth - width) / 2f;
        float top = getPaddingTop() + (availableHeight - height) / 2f;
        contentBounds.set(left, top, left + width, top + height);
    }

    /**
     * 照片直接使用真实拼图格。视频的外层格只负责选择和排序，内部预览严格按最终
     * 16:9、9:16 或 1:1 输出比例居中显示，使视窗裁切与导出保持一致。
     */
    @NonNull
    private RectF mediaViewport(@NonNull RectF outerCell) {
        if (photoGridLayout || outerCell.width() <= 0f || outerCell.height() <= 0f) {
            return new RectF(outerCell);
        }
        float outputWidth = CompositionLayoutConfig.outputWidth(mode, true);
        float outputHeight = CompositionLayoutConfig.outputHeight(mode, true);
        float targetAspect = outputWidth / outputHeight;
        float availableWidth = Math.max(1f, outerCell.width() - dp(6));
        float availableHeight = Math.max(1f, outerCell.height() - dp(6));
        float width = availableWidth;
        float height = width / targetAspect;
        if (height > availableHeight) {
            height = availableHeight;
            width = height * targetAspect;
        }
        float left = outerCell.centerX() - width / 2f;
        float top = outerCell.centerY() - height / 2f;
        return new RectF(left, top, left + width, top + height);
    }

    /**
     * 图片按输出 JPEG 的像素留白等比例缩放；视频外层排序卡保留固定 2dp 间隔。
     */
    private float previewCellInset() {
        if (!photoGridLayout || contentBounds.width() <= 0f
                || contentBounds.height() <= 0f) {
            return dp(2);
        }
        float outputWidth = CompositionLayoutConfig.outputWidth(mode, false);
        float outputHeight = CompositionLayoutConfig.outputHeight(mode, false);
        float outputScale = Math.min(
                contentBounds.width() / outputWidth,
                contentBounds.height() / outputHeight);
        return CompositionLayoutConfig.photoGutterPixels(getContext()) * outputScale;
    }

    private void notifySelection() {
        if (selectionListener != null) {
            selectionListener.onSelectionChanged(selectedIndex, items.size());
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
