package com.percy.typhoto;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 轻量照片标注画布。所有标注使用图片坐标保存，预览缩放和平移不会改变导出位置。
 */
public final class AnnotationEditorView extends View {
    public static final long DEFAULT_VIDEO_ANNOTATION_DURATION_MS = 3_000L;
    public static final long TIME_UNBOUNDED = -1L;

    public enum Tool {
        SELECT,
        RECTANGLE,
        ARROW,
        TEXT,
        MOSAIC
    }

    public interface Listener {
        void onRequestText(float imageX, float imageY);

        void onDirtyChanged(boolean dirty);
    }

    /** 不可变的标注有效时间段；结束时间采用左闭右开规则 [startMs, endMs)。 */
    public static final class AnnotationTimeRange {
        private final long startMs;
        private final long endMs;

        private AnnotationTimeRange(long startMs, long endMs) {
            this.startMs = startMs;
            this.endMs = endMs;
        }

        public long getStartMs() {
            return startMs;
        }

        public long getEndMs() {
            return endMs;
        }
    }

    /**
     * 导出线程使用的不可变标注快照。坐标基于源图片/视频帧，绘制时映射到目标分辨率。
     */
    public static final class AnnotationSnapshot {
        private final int sourceWidth;
        private final int sourceHeight;
        private final List<Annotation> items;

        private AnnotationSnapshot(int sourceWidth, int sourceHeight, List<Annotation> items) {
            this.sourceWidth = sourceWidth;
            this.sourceHeight = sourceHeight;
            this.items = Collections.unmodifiableList(items);
        }

        public int getSourceWidth() {
            return sourceWidth;
        }

        public int getSourceHeight() {
            return sourceHeight;
        }

        /**
         * 将指定时刻有效的标注叠加到现有 Canvas，不清除 Canvas 原内容。
         */
        public void drawAtTime(
                @NonNull Canvas canvas,
                long timeMs,
                int outputWidth,
                int outputHeight) {
            validateRenderArguments(timeMs, outputWidth, outputHeight);
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                return;
            }
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            int saveCount = canvas.save();
            canvas.scale(
                    outputWidth / (float) sourceWidth,
                    outputHeight / (float) sourceHeight);
            for (Annotation annotation : items) {
                if (annotation.isActiveAt(timeMs)) {
                    annotation.draw(canvas, paint, 1f);
                }
            }
            canvas.restoreToCount(saveCount);
        }

        /**
         * 生成仅含指定时刻标注的透明 ARGB 图层。
         */
        @NonNull
        public Bitmap renderTransparentLayerAtTime(
                long timeMs,
                int outputWidth,
                int outputHeight) {
            validateRenderArguments(timeMs, outputWidth, outputHeight);
            Bitmap layer = Bitmap.createBitmap(
                    outputWidth, outputHeight, Bitmap.Config.ARGB_8888);
            drawAtTime(new Canvas(layer), timeMs, outputWidth, outputHeight);
            return layer;
        }

        private static void validateRenderArguments(
                long timeMs, int outputWidth, int outputHeight) {
            if (timeMs < 0L) {
                throw new IllegalArgumentException("timeMs must be >= 0");
            }
            if (outputWidth <= 0 || outputHeight <= 0) {
                throw new IllegalArgumentException(
                        "outputWidth and outputHeight must be > 0");
            }
        }
    }

    private enum DragMode {
        NONE,
        PAN_IMAGE,
        MOVE_ANNOTATION,
        RESIZE_CORNER,
        RESIZE_START,
        RESIZE_END,
        CREATE
    }

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint annotationPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix imageMatrix = new Matrix();
    private final Matrix inverseMatrix = new Matrix();
    private final List<Annotation> annotations = new ArrayList<>();
    private final List<ImageOperation> imageOperations = new ArrayList<>();
    private final ScaleGestureDetector scaleDetector;
    private final float density;

    private Bitmap bitmap;
    private Bitmap mosaicSource;
    private boolean mosaicSourceUnavailable;
    private Tool tool = Tool.SELECT;
    private int currentColor = Color.RED;
    private Annotation selected;
    private Annotation activeCreation;
    private DragMode dragMode = DragMode.NONE;
    private Listener listener;
    private float zoom = 1f;
    private float panX;
    private float panY;
    private float matrixScale = 1f;
    private float lastScreenX;
    private float lastScreenY;
    private PointF lastImagePoint;
    private boolean dirty;
    private boolean scalingAnnotation;
    private long revision;
    private boolean videoTimelineEnabled;
    private long videoDurationMs;
    private long currentTimeMs;

    public AnnotationEditorView(Context context) {
        this(context, null);
    }

    public AnnotationEditorView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AnnotationEditorView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        setFocusable(true);
        setClickable(true);
        scaleDetector = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                        PointF focus = screenToImage(detector.getFocusX(), detector.getFocusY());
                        scalingAnnotation = selected != null
                                && selected.hitTest(focus.x, focus.y, touchToleranceImage());
                        dragMode = DragMode.NONE;
                        return bitmap != null;
                    }

                    @Override
                    public boolean onScale(@NonNull ScaleGestureDetector detector) {
                        float factor = detector.getScaleFactor();
                        if (!Float.isFinite(factor) || factor <= 0f) {
                            return false;
                        }
                        if (scalingAnnotation && selected != null) {
                            selected.scale(clamp(factor, 0.75f, 1.35f));
                            markDirty();
                        } else {
                            PointF imageFocus = screenToImage(
                                    detector.getFocusX(), detector.getFocusY());
                            float oldZoom = zoom;
                            zoom = clamp(zoom * factor, 1f, 6f);
                            if (oldZoom != zoom) {
                                updateImageMatrix();
                                PointF moved = imageToScreen(imageFocus.x, imageFocus.y);
                                panX += detector.getFocusX() - moved.x;
                                panY += detector.getFocusY() - moved.y;
                            }
                        }
                        invalidate();
                        return true;
                    }

                    @Override
                    public void onScaleEnd(@NonNull ScaleGestureDetector detector) {
                        scalingAnnotation = false;
                    }
                });
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    public void setBitmap(@NonNull Bitmap bitmap) {
        clearMosaicSource();
        this.bitmap = bitmap;
        annotations.clear();
        imageOperations.clear();
        selected = null;
        activeCreation = null;
        dirty = false;
        revision = 0L;
        videoTimelineEnabled = false;
        videoDurationMs = 0L;
        currentTimeMs = 0L;
        zoom = 1f;
        panX = 0f;
        panY = 0f;
        updateImageMatrix();
        invalidate();
    }

    /**
     * 返回当前经过旋转/裁剪后的工作位图。调用方只借用该对象，不应自行回收。
     */
    @Nullable
    public Bitmap getWorkingBitmap() {
        return bitmap;
    }

    /**
     * 释放画布持有的工作位图和马赛克采样图。照片编辑弹窗关闭后调用。
     */
    public void releaseWorkingBitmap() {
        clearMosaicSource();
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
        bitmap = null;
        annotations.clear();
        imageOperations.clear();
        selected = null;
        activeCreation = null;
    }

    /**
     * 将工作图片顺时针旋转 90°，并同步变换现有标注坐标。
     */
    public boolean rotateBitmapClockwise() {
        return rotateBitmapClockwise(true, true);
    }

    /**
     * 按四边裁去百分比。参数表示需要从对应边裁掉的比例，取值范围为 [0, 100)。
     */
    public boolean cropBitmapByPercent(
            float leftPercent,
            float topPercent,
            float rightPercent,
            float bottomPercent) {
        if (bitmap == null
                || !Float.isFinite(leftPercent)
                || !Float.isFinite(topPercent)
                || !Float.isFinite(rightPercent)
                || !Float.isFinite(bottomPercent)
                || leftPercent < 0f
                || topPercent < 0f
                || rightPercent < 0f
                || bottomPercent < 0f
                || leftPercent + rightPercent >= 100f
                || topPercent + bottomPercent >= 100f) {
            return false;
        }
        int sourceWidth = bitmap.getWidth();
        int sourceHeight = bitmap.getHeight();
        int left = Math.round(sourceWidth * leftPercent / 100f);
        int top = Math.round(sourceHeight * topPercent / 100f);
        int right = sourceWidth - Math.round(sourceWidth * rightPercent / 100f);
        int bottom = sourceHeight - Math.round(sourceHeight * bottomPercent / 100f);
        if (left == 0 && top == 0 && right == sourceWidth && bottom == sourceHeight) {
            return false;
        }
        return cropBitmapPixels(left, top, right, bottom, true, true);
    }

    /**
     * 将图片恢复为适应画布的完整视图，不改变图片或标注内容。
     * 可视化裁剪开始前调用，确保裁剪框与实际像素坐标一致。
     */
    public void resetViewport() {
        zoom = 1f;
        panX = 0f;
        panY = 0f;
        dragMode = DragMode.NONE;
        lastImagePoint = null;
        updateImageMatrix();
        invalidate();
    }

    public void setTool(@NonNull Tool tool) {
        this.tool = tool;
        if (tool != Tool.SELECT) {
            selected = null;
        }
        invalidate();
    }

    public Tool getTool() {
        return tool;
    }

    public void setAnnotationColor(int color) {
        currentColor = color;
        if (selected != null) {
            selected.color = color;
            markDirty();
            invalidate();
        }
    }

    public int getAnnotationColor() {
        return currentColor;
    }

    /**
     * 启用视频时间轴。durationMs 必须大于0，currentTimeMs 必须位于 [0, durationMs]。
     */
    public void setVideoTimeline(long durationMs, long currentTimeMs) {
        validateTimeline(durationMs, currentTimeMs);
        videoTimelineEnabled = true;
        videoDurationMs = durationMs;
        this.currentTimeMs = currentTimeMs;
        boolean timingChanged = false;
        for (Annotation annotation : annotations) {
            long originalStartMs = annotation.startMs;
            long originalEndMs = annotation.endMs;
            normalizeTimingForVideo(annotation);
            timingChanged |= originalStartMs != annotation.startMs
                    || originalEndMs != annotation.endMs;
        }
        if (timingChanged) {
            markDirty();
        }
        if (selected != null && !selected.isActiveAt(currentTimeMs)) {
            selected = null;
        }
        invalidate();
    }

    /** 切换回照片模式；已有标注的时间字段保留，但照片模式始终绘制全部标注。 */
    public void clearVideoTimeline() {
        videoTimelineEnabled = false;
        videoDurationMs = 0L;
        currentTimeMs = 0L;
        selected = null;
        invalidate();
    }

    public boolean isVideoTimelineEnabled() {
        return videoTimelineEnabled;
    }

    public long getVideoDurationMs() {
        return videoDurationMs;
    }

    public long getCurrentTimeMs() {
        return currentTimeMs;
    }

    /**
     * 更新视频预览时间；照片模式下调用属于使用错误。
     */
    public void setCurrentTimeMs(long currentTimeMs) {
        if (!videoTimelineEnabled) {
            throw new IllegalStateException("Video timeline is not enabled");
        }
        validateTimeline(videoDurationMs, currentTimeMs);
        this.currentTimeMs = currentTimeMs;
        if (selected != null && !selected.isActiveAt(currentTimeMs)) {
            selected = null;
        }
        invalidate();
    }

    public boolean hasSelectedAnnotation() {
        return selected != null && isVisibleAtCurrentTime(selected);
    }

    @Nullable
    public AnnotationTimeRange getSelectedTimeRange() {
        return hasSelectedAnnotation()
                ? new AnnotationTimeRange(selected.startMs, selected.endMs)
                : null;
    }

    /**
     * 设置选中标注的有效时间。视频模式要求 0 <= startMs < endMs <= durationMs。
     */
    public boolean setSelectedTimeRange(long startMs, long endMs) {
        if (!videoTimelineEnabled
                || selected == null
                || !isValidVideoRange(startMs, endMs)) {
            return false;
        }
        if (selected.startMs == startMs && selected.endMs == endMs) {
            return true;
        }
        selected.startMs = startMs;
        selected.endMs = endMs;
        markDirty();
        if (!selected.isActiveAt(currentTimeMs)) {
            selected = null;
        }
        invalidate();
        return true;
    }

    public void addText(@NonNull String text, float imageX, float imageY) {
        if (bitmap == null || text.trim().isEmpty()) {
            return;
        }
        float textSize = clamp(bitmap.getWidth() * 0.055f, 28f, 180f);
        TextAnnotation annotation = new TextAnnotation(
                clamp(imageX, 0f, bitmap.getWidth() - 1f),
                clamp(imageY, textSize, bitmap.getHeight() - 1f),
                text.trim(),
                textSize,
                currentColor);
        applyDefaultTiming(annotation);
        annotations.add(annotation);
        selected = annotation;
        tool = Tool.SELECT;
        markDirty();
        invalidate();
    }

    public boolean hasSelectedText() {
        return selected instanceof TextAnnotation;
    }

    @Nullable
    public String getSelectedText() {
        return selected instanceof TextAnnotation ? ((TextAnnotation) selected).text : null;
    }

    public boolean updateSelectedText(@NonNull String text) {
        String value = text.trim();
        if (!(selected instanceof TextAnnotation) || value.isEmpty()) {
            return false;
        }
        TextAnnotation annotation = (TextAnnotation) selected;
        if (value.equals(annotation.text)) {
            return true;
        }
        annotation.text = value;
        markDirty();
        invalidate();
        return true;
    }

    public boolean undo() {
        if (annotations.isEmpty()) {
            return false;
        }
        Annotation removed = annotations.remove(annotations.size() - 1);
        if (selected == removed) {
            selected = null;
        }
        markDirty();
        invalidate();
        return true;
    }

    public boolean hasUnsavedChanges() {
        return dirty;
    }

    public long getRevision() {
        return revision;
    }

    public boolean markSaved(long savedRevision) {
        if (revision != savedRevision) {
            return false;
        }
        dirty = false;
        if (listener != null) {
            listener.onDirtyChanged(false);
        }
        return true;
    }

    /** 将标注图层独立保存，避免重新编辑时只能处理已压平的 JPEG。 */
    @NonNull
    public String exportAnnotationsJson() {
        JSONObject root = new JSONObject();
        JSONArray items = new JSONArray();
        try {
            root.put("version", 3);
            root.put("imageWidth", bitmap == null ? 0 : bitmap.getWidth());
            root.put("imageHeight", bitmap == null ? 0 : bitmap.getHeight());
            root.put("videoTimelineEnabled", videoTimelineEnabled);
            root.put("videoDurationMs", videoTimelineEnabled ? videoDurationMs : 0L);
            JSONArray operations = new JSONArray();
            for (ImageOperation operation : imageOperations) {
                operations.put(operation.toJson());
            }
            root.put("imageOperations", operations);
            for (Annotation annotation : annotations) {
                JSONObject item = new JSONObject();
                item.put("color", annotation.color);
                item.put("stroke", annotation.strokeWidth);
                item.put("startMs", annotation.startMs);
                item.put("endMs", annotation.endMs);
                if (annotation instanceof MosaicAnnotation) {
                    MosaicAnnotation mosaic = (MosaicAnnotation) annotation;
                    item.put("type", "mosaic");
                    item.put("x1", mosaic.x1);
                    item.put("y1", mosaic.y1);
                    item.put("x2", mosaic.x2);
                    item.put("y2", mosaic.y2);
                    RectF mosaicBounds = mosaic.bounds();
                    item.put(
                            "blockSize",
                            Math.max(
                                    8f,
                                    Math.min(
                                            mosaicBounds.width(),
                                            mosaicBounds.height()) / 12f));
                } else if (annotation instanceof RectAnnotation) {
                    RectAnnotation rectangle = (RectAnnotation) annotation;
                    item.put("type", "rectangle");
                    item.put("x1", rectangle.x1);
                    item.put("y1", rectangle.y1);
                    item.put("x2", rectangle.x2);
                    item.put("y2", rectangle.y2);
                } else if (annotation instanceof ArrowAnnotation) {
                    ArrowAnnotation arrow = (ArrowAnnotation) annotation;
                    item.put("type", "arrow");
                    item.put("x1", arrow.startX);
                    item.put("y1", arrow.startY);
                    item.put("x2", arrow.endX);
                    item.put("y2", arrow.endY);
                } else if (annotation instanceof TextAnnotation) {
                    TextAnnotation text = (TextAnnotation) annotation;
                    item.put("type", "text");
                    item.put("x", text.x);
                    item.put("y", text.baselineY);
                    item.put("text", text.text);
                    item.put("textSize", text.textSize);
                }
                items.put(item);
            }
            root.put("items", items);
        } catch (JSONException impossible) {
            // JSONObject 写入基础类型不会失败，保留兜底以满足 API 签名。
        }
        return root.toString();
    }

    public void importAnnotationsJson(@Nullable String json) {
        if (bitmap == null || json == null || json.trim().isEmpty()) {
            return;
        }
        try {
            JSONObject root = new JSONObject(json);
            JSONArray items = root.optJSONArray("items");
            if (items == null) {
                return;
            }
            annotations.clear();
            selected = null;
            activeCreation = null;
            imageOperations.clear();
            applyImportedImageOperations(root.optJSONArray("imageOperations"));
            if (root.optBoolean("videoTimelineEnabled", false)) {
                long importedDurationMs = root.optLong("videoDurationMs", 0L);
                if (importedDurationMs > 0L) {
                    videoTimelineEnabled = true;
                    videoDurationMs = importedDurationMs;
                    currentTimeMs = Math.min(currentTimeMs, importedDurationMs);
                }
            }
            float savedWidth = (float) root.optDouble("imageWidth", bitmap.getWidth());
            float savedHeight = (float) root.optDouble("imageHeight", bitmap.getHeight());
            float scaleX = savedWidth <= 0f ? 1f : bitmap.getWidth() / savedWidth;
            float scaleY = savedHeight <= 0f ? 1f : bitmap.getHeight() / savedHeight;
            float strokeScale = (scaleX + scaleY) / 2f;
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null) {
                    continue;
                }
                String type = item.optString("type", "");
                int color = item.optInt("color", Color.RED);
                float stroke = (float) item.optDouble("stroke", defaultStrokeWidth()) * strokeScale;
                Annotation annotation = null;
                if ("mosaic".equals(type)) {
                    annotation = new MosaicAnnotation(
                            value(item, "x1") * scaleX,
                            value(item, "y1") * scaleY,
                            value(item, "x2") * scaleX,
                            value(item, "y2") * scaleY,
                            color,
                            stroke);
                } else if ("rectangle".equals(type)) {
                    annotation = new RectAnnotation(
                            value(item, "x1") * scaleX,
                            value(item, "y1") * scaleY,
                            value(item, "x2") * scaleX,
                            value(item, "y2") * scaleY,
                            color,
                            stroke);
                } else if ("arrow".equals(type)) {
                    annotation = new ArrowAnnotation(
                            value(item, "x1") * scaleX,
                            value(item, "y1") * scaleY,
                            value(item, "x2") * scaleX,
                            value(item, "y2") * scaleY,
                            color,
                            stroke);
                } else if ("text".equals(type)) {
                    String text = item.optString("text", "");
                    if (!text.isEmpty()) {
                        annotation = new TextAnnotation(
                                value(item, "x") * scaleX,
                                value(item, "y") * scaleY,
                                text,
                                (float) item.optDouble("textSize", 48f) * strokeScale,
                                color);
                    }
                }
                if (annotation != null) {
                    applyImportedTiming(annotation, item);
                    annotations.add(annotation);
                }
            }
            selected = null;
            dirty = false;
            revision = 0L;
            tool = Tool.SELECT;
            if (listener != null) {
                listener.onDirtyChanged(false);
            }
            invalidate();
        } catch (JSONException ignored) {
            // 损坏的侧车数据不影响原图打开。
        }
    }

    private static float value(JSONObject object, String key) {
        return (float) object.optDouble(key, 0d);
    }

    private void applyImportedImageOperations(@Nullable JSONArray operations) {
        if (operations == null || bitmap == null) {
            return;
        }
        for (int index = 0; index < operations.length(); index++) {
            JSONObject object = operations.optJSONObject(index);
            if (object == null) {
                continue;
            }
            try {
                String type = object.optString("type", "");
                if (ImageOperation.TYPE_ROTATE_90.equals(type)) {
                    if (!rotateBitmapClockwise(true, false)) {
                        break;
                    }
                } else if (ImageOperation.TYPE_CROP.equals(type)) {
                    int storedWidth = object.optInt("sourceWidth", 0);
                    int storedHeight = object.optInt("sourceHeight", 0);
                    if (storedWidth <= 0 || storedHeight <= 0 || bitmap == null) {
                        continue;
                    }
                    float scaleX = bitmap.getWidth() / (float) storedWidth;
                    float scaleY = bitmap.getHeight() / (float) storedHeight;
                    int left = Math.round(object.optInt("left", 0) * scaleX);
                    int top = Math.round(object.optInt("top", 0) * scaleY);
                    int right = Math.round(
                            object.optInt("right", storedWidth) * scaleX);
                    int bottom = Math.round(
                            object.optInt("bottom", storedHeight) * scaleY);
                    if (!cropBitmapPixels(left, top, right, bottom, true, false)) {
                        break;
                    }
                }
            } catch (RuntimeException | OutOfMemoryError ignored) {
                // 单个损坏或过大的历史变换不应导致照片页面崩溃。
                break;
            }
        }
    }

    private boolean rotateBitmapClockwise(boolean record, boolean dirtyChange) {
        if (bitmap == null) {
            return false;
        }
        Bitmap previous = bitmap;
        int sourceHeight = previous.getHeight();
        Matrix rotation = new Matrix();
        rotation.postRotate(90f);
        Bitmap rotated = Bitmap.createBitmap(
                previous,
                0,
                0,
                previous.getWidth(),
                previous.getHeight(),
                rotation,
                true);
        if (rotated == previous) {
            return false;
        }
        for (Annotation annotation : annotations) {
            annotation.rotateClockwise(sourceHeight);
        }
        clearMosaicSource();
        bitmap = rotated;
        if (record) {
            imageOperations.add(ImageOperation.rotation());
        }
        resetViewportAfterImageChange();
        if (!previous.isRecycled()) {
            previous.recycle();
        }
        if (dirtyChange) {
            markDirty();
        }
        invalidate();
        return true;
    }

    private boolean cropBitmapPixels(
            int left,
            int top,
            int right,
            int bottom,
            boolean record,
            boolean dirtyChange) {
        if (bitmap == null) {
            return false;
        }
        Bitmap previous = bitmap;
        int sourceWidth = previous.getWidth();
        int sourceHeight = previous.getHeight();
        left = Math.max(0, Math.min(left, sourceWidth - 1));
        top = Math.max(0, Math.min(top, sourceHeight - 1));
        right = Math.max(left + 1, Math.min(right, sourceWidth));
        bottom = Math.max(top + 1, Math.min(bottom, sourceHeight));
        int outputWidth = right - left;
        int outputHeight = bottom - top;
        if ((left == 0 && top == 0 && right == sourceWidth && bottom == sourceHeight)
                || outputWidth < 16
                || outputHeight < 16) {
            return false;
        }

        Bitmap cropped = Bitmap.createBitmap(
                previous, left, top, outputWidth, outputHeight);
        if (cropped == previous) {
            return false;
        }
        for (Annotation annotation : annotations) {
            annotation.translate(-left, -top);
        }
        RectF imageBounds = new RectF(0f, 0f, outputWidth, outputHeight);
        annotations.removeIf(annotation ->
                !RectF.intersects(annotation.visualBounds(), imageBounds));
        if (selected != null && !annotations.contains(selected)) {
            selected = null;
        }
        if (activeCreation != null && !annotations.contains(activeCreation)) {
            activeCreation = null;
        }

        clearMosaicSource();
        bitmap = cropped;
        if (record) {
            imageOperations.add(ImageOperation.crop(
                    sourceWidth, sourceHeight, left, top, right, bottom));
        }
        resetViewportAfterImageChange();
        if (!previous.isRecycled()) {
            previous.recycle();
        }
        if (dirtyChange) {
            markDirty();
        }
        invalidate();
        return true;
    }

    private void resetViewportAfterImageChange() {
        zoom = 1f;
        panX = 0f;
        panY = 0f;
        dragMode = DragMode.NONE;
        lastImagePoint = null;
        updateImageMatrix();
    }

    @Nullable
    private synchronized Bitmap getMosaicSource() {
        if (bitmap == null) {
            return null;
        }
        if (mosaicSourceUnavailable) {
            return null;
        }
        if (mosaicSource != null && !mosaicSource.isRecycled()) {
            return mosaicSource;
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int maxDimension = Math.max(width, height);
        float scale = Math.min(160f / maxDimension, 1f / 18f);
        int targetWidth = Math.max(1, Math.round(width * scale));
        int targetHeight = Math.max(1, Math.round(height * scale));
        mosaicSource = Bitmap.createScaledBitmap(
                bitmap, targetWidth, targetHeight, false);
        if (mosaicSource == bitmap) {
            mosaicSource = bitmap.copy(
                    bitmap.getConfig() == null
                            ? Bitmap.Config.ARGB_8888 : bitmap.getConfig(),
                    false);
        }
        if (!containsVisiblePixel(mosaicSource)) {
            if (mosaicSource != bitmap && !mosaicSource.isRecycled()) {
                mosaicSource.recycle();
            }
            mosaicSource = null;
            mosaicSourceUnavailable = true;
        }
        return mosaicSource;
    }

    private synchronized void clearMosaicSource() {
        if (mosaicSource != null
                && mosaicSource != bitmap
                && !mosaicSource.isRecycled()) {
            mosaicSource.recycle();
        }
        mosaicSource = null;
        mosaicSourceUnavailable = false;
    }

    private static boolean containsVisiblePixel(Bitmap source) {
        int width = source.getWidth();
        int height = source.getHeight();
        int stepX = Math.max(1, width / 16);
        int stepY = Math.max(1, height / 16);
        for (int y = 0; y < height; y += stepY) {
            for (int x = 0; x < width; x += stepX) {
                if (Color.alpha(source.getPixel(x, y)) >= 32) {
                    return true;
                }
            }
        }
        return Color.alpha(source.getPixel(width - 1, height - 1)) >= 32;
    }

    /**
     * 创建可安全交给视频导出线程重复使用的不可变快照。
     */
    @NonNull
    public AnnotationSnapshot createAnnotationSnapshot() {
        int sourceWidth = bitmap == null ? 0 : bitmap.getWidth();
        int sourceHeight = bitmap == null ? 0 : bitmap.getHeight();
        List<Annotation> copies = new ArrayList<>(annotations.size());
        for (Annotation annotation : annotations) {
            copies.add(annotation.copy());
        }
        return new AnnotationSnapshot(sourceWidth, sourceHeight, copies);
    }

    /**
     * 生成指定时刻的透明标注图层。视频导出应优先复用 createAnnotationSnapshot() 的结果。
     */
    @Nullable
    public Bitmap renderAnnotationLayerAtTime(
            long timeMs, int outputWidth, int outputHeight) {
        if (bitmap == null) {
            return null;
        }
        return createAnnotationSnapshot().renderTransparentLayerAtTime(
                timeMs, outputWidth, outputHeight);
    }

    /**
     * 将指定时刻有效的标注叠加到现有 Canvas，不清除 Canvas 原内容。
     */
    public boolean drawAnnotationsAtTime(
            @NonNull Canvas canvas,
            long timeMs,
            int outputWidth,
            int outputHeight) {
        if (bitmap == null) {
            return false;
        }
        createAnnotationSnapshot().drawAtTime(
                canvas, timeMs, outputWidth, outputHeight);
        return true;
    }

    @Nullable
    public Bitmap renderAnnotatedBitmap() {
        if (bitmap == null) {
            return null;
        }
        Bitmap output = Bitmap.createBitmap(
                bitmap.getWidth(), bitmap.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        canvas.drawColor(Color.WHITE);
        Paint outputBitmapPaint = new Paint(
                Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Paint outputAnnotationPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        canvas.drawBitmap(bitmap, 0f, 0f, outputBitmapPaint);
        drawAnnotations(
                canvas,
                1f,
                false,
                outputAnnotationPaint,
                videoTimelineEnabled ? currentTimeMs : 0L,
                videoTimelineEnabled);
        return output;
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateImageMatrix();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null) {
            return;
        }
        updateImageMatrix();
        canvas.drawBitmap(bitmap, imageMatrix, bitmapPaint);
        canvas.save();
        canvas.concat(imageMatrix);
        drawAnnotations(canvas, matrixScale, true);
        canvas.restore();
    }

    private void drawAnnotations(Canvas canvas, float displayScale, boolean drawSelection) {
        drawAnnotations(canvas, displayScale, drawSelection, annotationPaint);
    }

    private void drawAnnotations(
            Canvas canvas,
            float displayScale,
            boolean drawSelection,
            Paint paint) {
        drawAnnotations(
                canvas,
                displayScale,
                drawSelection,
                paint,
                currentTimeMs,
                videoTimelineEnabled);
    }

    private void drawAnnotations(
            Canvas canvas,
            float displayScale,
            boolean drawSelection,
            Paint paint,
            long timeMs,
            boolean filterByTime) {
        for (Annotation annotation : annotations) {
            if (!filterByTime || annotation.isActiveAt(timeMs)) {
                if (annotation instanceof MosaicAnnotation) {
                    Bitmap pixelSource = getMosaicSource();
                    if (pixelSource != null && bitmap != null) {
                        ((MosaicAnnotation) annotation).drawWithSource(
                                canvas,
                                paint,
                                pixelSource,
                                bitmap.getWidth(),
                                bitmap.getHeight());
                    } else {
                        annotation.draw(canvas, paint, displayScale);
                    }
                } else {
                    annotation.draw(canvas, paint, displayScale);
                }
            }
        }
        if (drawSelection
                && selected != null
                && (!filterByTime || selected.isActiveAt(timeMs))) {
            drawSelectionHandles(canvas, selected, displayScale);
        }
    }

    private void drawSelectionHandles(Canvas canvas, Annotation annotation, float displayScale) {
        float radius = (10f * density) / Math.max(displayScale, 0.001f);
        handlePaint.setStyle(Paint.Style.FILL);
        handlePaint.setColor(Color.WHITE);
        List<PointF> handles = annotation.handles();
        for (PointF handle : handles) {
            canvas.drawCircle(handle.x, handle.y, radius, handlePaint);
        }
        handlePaint.setStyle(Paint.Style.STROKE);
        handlePaint.setStrokeWidth((2f * density) / Math.max(displayScale, 0.001f));
        handlePaint.setColor(Color.rgb(21, 94, 239));
        for (PointF handle : handles) {
            canvas.drawCircle(handle.x, handle.y, radius, handlePaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (bitmap == null) {
            return false;
        }
        getParent().requestDisallowInterceptTouchEvent(true);
        scaleDetector.onTouchEvent(event);
        if (event.getPointerCount() > 1 || scaleDetector.isInProgress()) {
            return true;
        }

        PointF point = screenToImage(event.getX(), event.getY());
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastScreenX = event.getX();
                lastScreenY = event.getY();
                lastImagePoint = point;
                handleDown(point);
                return true;
            case MotionEvent.ACTION_MOVE:
                handleMove(point, event.getX(), event.getY());
                lastImagePoint = point;
                lastScreenX = event.getX();
                lastScreenY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                finishGesture();
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                finishGesture();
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

    private void handleDown(PointF point) {
        if (!isInsideImage(point)) {
            selected = null;
            // 新建标注时，黑色留边不是图片坐标，忽略触摸以免误移动照片。
            dragMode = tool == Tool.SELECT ? DragMode.PAN_IMAGE : DragMode.NONE;
            invalidate();
            return;
        }
        if (tool == Tool.RECTANGLE) {
            float stroke = defaultStrokeWidth();
            RectAnnotation rectangle = new RectAnnotation(
                    point.x, point.y, point.x, point.y, currentColor, stroke);
            applyDefaultTiming(rectangle);
            annotations.add(rectangle);
            activeCreation = rectangle;
            selected = rectangle;
            dragMode = DragMode.CREATE;
            return;
        }
        if (tool == Tool.MOSAIC) {
            float stroke = defaultStrokeWidth();
            MosaicAnnotation mosaic = new MosaicAnnotation(
                    point.x, point.y, point.x, point.y, currentColor, stroke);
            applyDefaultTiming(mosaic);
            annotations.add(mosaic);
            activeCreation = mosaic;
            selected = mosaic;
            dragMode = DragMode.CREATE;
            return;
        }
        if (tool == Tool.ARROW) {
            float stroke = defaultStrokeWidth();
            ArrowAnnotation arrow = new ArrowAnnotation(
                    point.x, point.y, point.x, point.y, currentColor, stroke);
            applyDefaultTiming(arrow);
            annotations.add(arrow);
            activeCreation = arrow;
            selected = arrow;
            dragMode = DragMode.CREATE;
            return;
        }
        if (tool == Tool.TEXT) {
            if (listener != null) {
                listener.onRequestText(point.x, point.y);
            }
            dragMode = DragMode.NONE;
            return;
        }

        selected = findHit(point.x, point.y);
        if (selected == null) {
            dragMode = DragMode.PAN_IMAGE;
        } else {
            dragMode = selected.handleAt(point.x, point.y, handleToleranceImage());
            if (dragMode == DragMode.NONE) {
                dragMode = DragMode.MOVE_ANNOTATION;
            }
        }
        invalidate();
    }

    private void handleMove(PointF point, float screenX, float screenY) {
        if (dragMode == DragMode.PAN_IMAGE) {
            panX += screenX - lastScreenX;
            panY += screenY - lastScreenY;
            invalidate();
            return;
        }
        if (dragMode == DragMode.CREATE && activeCreation != null) {
            activeCreation.resizeCreation(clampToImage(point));
            markDirty();
            invalidate();
            return;
        }
        if (selected == null || lastImagePoint == null) {
            return;
        }
        if (dragMode == DragMode.MOVE_ANNOTATION) {
            selected.translate(point.x - lastImagePoint.x, point.y - lastImagePoint.y);
        } else {
            selected.resizeHandle(dragMode, clampToImage(point));
        }
        markDirty();
        invalidate();
    }

    private void finishGesture() {
        if (activeCreation != null) {
            if (activeCreation.isTooSmall(minimumAnnotationSize())) {
                annotations.remove(activeCreation);
                selected = null;
            } else {
                markDirty();
                tool = Tool.SELECT;
            }
            activeCreation = null;
        }
        dragMode = DragMode.NONE;
        lastImagePoint = null;
        invalidate();
    }

    @Nullable
    private Annotation findHit(float x, float y) {
        float tolerance = touchToleranceImage();
        for (int index = annotations.size() - 1; index >= 0; index--) {
            Annotation annotation = annotations.get(index);
            if (isVisibleAtCurrentTime(annotation)
                    && annotation.hitTest(x, y, tolerance)) {
                return annotation;
            }
        }
        return null;
    }

    private boolean isVisibleAtCurrentTime(Annotation annotation) {
        return !videoTimelineEnabled || annotation.isActiveAt(currentTimeMs);
    }

    private void applyDefaultTiming(Annotation annotation) {
        if (!videoTimelineEnabled) {
            annotation.startMs = 0L;
            annotation.endMs = TIME_UNBOUNDED;
            return;
        }
        long startMs = Math.min(currentTimeMs, Math.max(0L, videoDurationMs - 1L));
        long endMs = Math.min(
                videoDurationMs,
                startMs + DEFAULT_VIDEO_ANNOTATION_DURATION_MS);
        annotation.startMs = startMs;
        annotation.endMs = Math.max(startMs + 1L, endMs);
    }

    private void applyImportedTiming(Annotation annotation, JSONObject item) {
        long defaultEndMs = videoTimelineEnabled ? videoDurationMs : TIME_UNBOUNDED;
        long startMs = item.has("startMs") ? item.optLong("startMs", 0L) : 0L;
        long endMs = item.has("endMs")
                ? item.optLong("endMs", defaultEndMs)
                : defaultEndMs;

        if (!videoTimelineEnabled) {
            annotation.startMs = Math.max(0L, startMs);
            annotation.endMs = endMs == TIME_UNBOUNDED
                    ? TIME_UNBOUNDED
                    : Math.max(annotation.startMs + 1L, endMs);
            return;
        }

        annotation.startMs = startMs;
        annotation.endMs = endMs;
        normalizeTimingForVideo(annotation);
    }

    private void normalizeTimingForVideo(Annotation annotation) {
        long startMs = Math.max(
                0L,
                Math.min(annotation.startMs, Math.max(0L, videoDurationMs - 1L)));
        long endMs = annotation.endMs == TIME_UNBOUNDED
                ? videoDurationMs
                : annotation.endMs;
        endMs = Math.max(startMs + 1L, Math.min(endMs, videoDurationMs));
        annotation.startMs = startMs;
        annotation.endMs = endMs;
    }

    private boolean isValidVideoRange(long startMs, long endMs) {
        return startMs >= 0L
                && endMs > startMs
                && endMs <= videoDurationMs;
    }

    private static void validateTimeline(long durationMs, long currentTimeMs) {
        if (durationMs <= 0L) {
            throw new IllegalArgumentException("durationMs must be > 0");
        }
        if (currentTimeMs < 0L || currentTimeMs > durationMs) {
            throw new IllegalArgumentException(
                    "currentTimeMs must be in [0, durationMs]");
        }
    }

    private void markDirty() {
        revision++;
        if (!dirty) {
            dirty = true;
            if (listener != null) {
                listener.onDirtyChanged(true);
            }
        }
    }

    private void updateImageMatrix() {
        if (bitmap == null || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        float fit = Math.min(
                getWidth() / (float) bitmap.getWidth(),
                getHeight() / (float) bitmap.getHeight());
        matrixScale = fit * zoom;
        float translateX = (getWidth() - bitmap.getWidth() * matrixScale) / 2f + panX;
        float translateY = (getHeight() - bitmap.getHeight() * matrixScale) / 2f + panY;
        float[] values = {
                matrixScale, 0f, translateX,
                0f, matrixScale, translateY,
                0f, 0f, 1f
        };
        imageMatrix.setValues(values);
        imageMatrix.invert(inverseMatrix);
    }

    private PointF screenToImage(float x, float y) {
        updateImageMatrix();
        float[] points = {x, y};
        inverseMatrix.mapPoints(points);
        return new PointF(points[0], points[1]);
    }

    private PointF imageToScreen(float x, float y) {
        updateImageMatrix();
        float[] points = {x, y};
        imageMatrix.mapPoints(points);
        return new PointF(points[0], points[1]);
    }

    private boolean isInsideImage(PointF point) {
        return bitmap != null
                && point.x >= 0f && point.y >= 0f
                && point.x <= bitmap.getWidth() && point.y <= bitmap.getHeight();
    }

    private PointF clampToImage(PointF point) {
        if (bitmap == null) {
            return point;
        }
        return new PointF(
                clamp(point.x, 0f, bitmap.getWidth()),
                clamp(point.y, 0f, bitmap.getHeight()));
    }

    private float touchToleranceImage() {
        return (18f * density) / Math.max(matrixScale, 0.001f);
    }

    private float handleToleranceImage() {
        return (26f * density) / Math.max(matrixScale, 0.001f);
    }

    private float defaultStrokeWidth() {
        return bitmap == null ? 6f : clamp(bitmap.getWidth() * 0.004f, 4f, 22f);
    }

    private float minimumAnnotationSize() {
        return bitmap == null ? 10f : Math.max(10f, bitmap.getWidth() * 0.015f);
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private abstract static class Annotation {
        int color;
        final float strokeWidth;
        long startMs = 0L;
        long endMs = TIME_UNBOUNDED;

        Annotation(int color, float strokeWidth) {
            this.color = color;
            this.strokeWidth = strokeWidth;
        }

        abstract void draw(Canvas canvas, Paint paint, float displayScale);

        abstract boolean hitTest(float x, float y, float tolerance);

        abstract void translate(float dx, float dy);

        abstract void scale(float factor);

        abstract List<PointF> handles();

        abstract DragMode handleAt(float x, float y, float tolerance);

        abstract void resizeHandle(DragMode mode, PointF point);

        abstract void resizeCreation(PointF point);

        abstract boolean isTooSmall(float minimum);

        abstract void rotateClockwise(float sourceHeight);

        abstract RectF visualBounds();

        abstract Annotation copy();

        final boolean isActiveAt(long timeMs) {
            return timeMs >= startMs
                    && (endMs == TIME_UNBOUNDED || timeMs < endMs);
        }

        final <T extends Annotation> T copyTimingTo(T copy) {
            copy.startMs = startMs;
            copy.endMs = endMs;
            return copy;
        }
    }

    private static class RectAnnotation extends Annotation {
        float x1;
        float y1;
        float x2;
        float y2;
        int activeCorner = 3;

        RectAnnotation(float x1, float y1, float x2, float y2, int color, float strokeWidth) {
            super(color, strokeWidth);
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
        }

        RectF bounds() {
            return new RectF(
                    Math.min(x1, x2), Math.min(y1, y2),
                    Math.max(x1, x2), Math.max(y1, y2));
        }

        @Override
        void draw(Canvas canvas, Paint paint, float displayScale) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
            paint.setStrokeWidth(strokeWidth);
            canvas.drawRect(bounds(), paint);
        }

        @Override
        boolean hitTest(float x, float y, float tolerance) {
            RectF bounds = bounds();
            RectF expanded = new RectF(bounds);
            expanded.inset(-tolerance, -tolerance);
            return expanded.contains(x, y);
        }

        @Override
        void translate(float dx, float dy) {
            x1 += dx;
            x2 += dx;
            y1 += dy;
            y2 += dy;
        }

        @Override
        void scale(float factor) {
            RectF bounds = bounds();
            float cx = bounds.centerX();
            float cy = bounds.centerY();
            float halfWidth = bounds.width() * factor / 2f;
            float halfHeight = bounds.height() * factor / 2f;
            x1 = cx - halfWidth;
            y1 = cy - halfHeight;
            x2 = cx + halfWidth;
            y2 = cy + halfHeight;
        }

        @Override
        List<PointF> handles() {
            RectF bounds = bounds();
            List<PointF> result = new ArrayList<>(4);
            result.add(new PointF(bounds.left, bounds.top));
            result.add(new PointF(bounds.right, bounds.top));
            result.add(new PointF(bounds.left, bounds.bottom));
            result.add(new PointF(bounds.right, bounds.bottom));
            return result;
        }

        @Override
        DragMode handleAt(float x, float y, float tolerance) {
            RectF bounds = bounds();
            PointF[] corners = {
                    new PointF(bounds.left, bounds.top),
                    new PointF(bounds.right, bounds.top),
                    new PointF(bounds.left, bounds.bottom),
                    new PointF(bounds.right, bounds.bottom)
            };
            for (int index = 0; index < corners.length; index++) {
                PointF corner = corners[index];
                if (distance(x, y, corner.x, corner.y) <= tolerance) {
                    activeCorner = index;
                    return DragMode.RESIZE_CORNER;
                }
            }
            return DragMode.NONE;
        }

        @Override
        void resizeHandle(DragMode mode, PointF point) {
            if (mode == DragMode.RESIZE_CORNER) {
                RectF bounds = bounds();
                if (activeCorner == 0) {
                    x1 = point.x;
                    y1 = point.y;
                    x2 = bounds.right;
                    y2 = bounds.bottom;
                } else if (activeCorner == 1) {
                    x1 = bounds.left;
                    y1 = point.y;
                    x2 = point.x;
                    y2 = bounds.bottom;
                } else if (activeCorner == 2) {
                    x1 = point.x;
                    y1 = bounds.top;
                    x2 = bounds.right;
                    y2 = point.y;
                } else {
                    x1 = bounds.left;
                    y1 = bounds.top;
                    x2 = point.x;
                    y2 = point.y;
                }
            }
        }

        @Override
        void resizeCreation(PointF point) {
            x2 = point.x;
            y2 = point.y;
        }

        @Override
        boolean isTooSmall(float minimum) {
            RectF bounds = bounds();
            return bounds.width() < minimum || bounds.height() < minimum;
        }

        @Override
        void rotateClockwise(float sourceHeight) {
            float rotatedX1 = sourceHeight - y1;
            float rotatedY1 = x1;
            float rotatedX2 = sourceHeight - y2;
            float rotatedY2 = x2;
            x1 = rotatedX1;
            y1 = rotatedY1;
            x2 = rotatedX2;
            y2 = rotatedY2;
        }

        @Override
        RectF visualBounds() {
            return bounds();
        }

        @Override
        Annotation copy() {
            return copyTimingTo(new RectAnnotation(
                    x1, y1, x2, y2, color, strokeWidth));
        }
    }

    /**
     * 可移动、可缩放的矩形像素遮挡。照片画布会使用源图的低分辨率副本实现真实像素化，
     * 不提供底图的渲染环境则回退为不透明像素块，确保敏感内容仍被遮挡。
     */
    private static final class MosaicAnnotation extends RectAnnotation {
        MosaicAnnotation(
                float x1,
                float y1,
                float x2,
                float y2,
                int color,
                float strokeWidth) {
            super(x1, y1, x2, y2, color, strokeWidth);
        }

        @Override
        void draw(Canvas canvas, Paint paint, float displayScale) {
            RectF area = bounds();
            float tile = Math.max(8f, Math.min(area.width(), area.height()) / 12f);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
            int row = 0;
            for (float top = area.top; top < area.bottom; top += tile, row++) {
                int column = 0;
                for (float left = area.left; left < area.right; left += tile, column++) {
                    int shade = 72 + Math.floorMod(
                            row * 37 + column * 53 + Math.round(area.left + area.top),
                            112);
                    paint.setColor(Color.rgb(shade, shade, shade));
                    canvas.drawRect(
                            left,
                            top,
                            Math.min(left + tile, area.right),
                            Math.min(top + tile, area.bottom),
                            paint);
                }
            }
        }

        void drawWithSource(
                Canvas canvas,
                Paint paint,
                Bitmap pixelSource,
                int sourceWidth,
                int sourceHeight) {
            RectF destination = bounds();
            RectF clipped = new RectF(destination);
            if (!clipped.intersect(0f, 0f, sourceWidth, sourceHeight)) {
                return;
            }
            int sourceLeft = clampInt(
                    (int) Math.floor(clipped.left * pixelSource.getWidth() / sourceWidth),
                    0,
                    pixelSource.getWidth() - 1);
            int sourceTop = clampInt(
                    (int) Math.floor(clipped.top * pixelSource.getHeight() / sourceHeight),
                    0,
                    pixelSource.getHeight() - 1);
            int sourceRight = clampInt(
                    (int) Math.ceil(clipped.right * pixelSource.getWidth() / sourceWidth),
                    sourceLeft + 1,
                    pixelSource.getWidth());
            int sourceBottom = clampInt(
                    (int) Math.ceil(clipped.bottom * pixelSource.getHeight() / sourceHeight),
                    sourceTop + 1,
                    pixelSource.getHeight());
            boolean previousFilter = paint.isFilterBitmap();
            int previousAlpha = paint.getAlpha();
            paint.setFilterBitmap(false);
            paint.setAlpha(255);
            canvas.drawBitmap(
                    pixelSource,
                    new Rect(sourceLeft, sourceTop, sourceRight, sourceBottom),
                    clipped,
                    paint);
            paint.setFilterBitmap(previousFilter);
            paint.setAlpha(previousAlpha);
        }

        @Override
        Annotation copy() {
            return copyTimingTo(new MosaicAnnotation(
                    x1, y1, x2, y2, color, strokeWidth));
        }
    }

    private static final class ArrowAnnotation extends Annotation {
        float startX;
        float startY;
        float endX;
        float endY;

        ArrowAnnotation(float startX, float startY, float endX, float endY,
                        int color, float strokeWidth) {
            super(color, strokeWidth);
            this.startX = startX;
            this.startY = startY;
            this.endX = endX;
            this.endY = endY;
        }

        @Override
        void draw(Canvas canvas, Paint paint, float displayScale) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(strokeWidth);
            paint.setColor(color);
            canvas.drawLine(startX, startY, endX, endY, paint);

            float angle = (float) Math.atan2(endY - startY, endX - startX);
            float length = Math.max(strokeWidth * 5f,
                    Math.min(distance(startX, startY, endX, endY) * 0.28f, strokeWidth * 12f));
            float wing = (float) Math.toRadians(28);
            Path head = new Path();
            head.moveTo(
                    endX - length * (float) Math.cos(angle - wing),
                    endY - length * (float) Math.sin(angle - wing));
            head.lineTo(endX, endY);
            head.lineTo(
                    endX - length * (float) Math.cos(angle + wing),
                    endY - length * (float) Math.sin(angle + wing));
            canvas.drawPath(head, paint);
        }

        @Override
        boolean hitTest(float x, float y, float tolerance) {
            return distanceToSegment(x, y, startX, startY, endX, endY) <= tolerance;
        }

        @Override
        void translate(float dx, float dy) {
            startX += dx;
            startY += dy;
            endX += dx;
            endY += dy;
        }

        @Override
        void scale(float factor) {
            float cx = (startX + endX) / 2f;
            float cy = (startY + endY) / 2f;
            startX = cx + (startX - cx) * factor;
            startY = cy + (startY - cy) * factor;
            endX = cx + (endX - cx) * factor;
            endY = cy + (endY - cy) * factor;
        }

        @Override
        List<PointF> handles() {
            List<PointF> result = new ArrayList<>(2);
            result.add(new PointF(startX, startY));
            result.add(new PointF(endX, endY));
            return result;
        }

        @Override
        DragMode handleAt(float x, float y, float tolerance) {
            if (distance(x, y, startX, startY) <= tolerance) {
                return DragMode.RESIZE_START;
            }
            if (distance(x, y, endX, endY) <= tolerance) {
                return DragMode.RESIZE_END;
            }
            return DragMode.NONE;
        }

        @Override
        void resizeHandle(DragMode mode, PointF point) {
            if (mode == DragMode.RESIZE_START) {
                startX = point.x;
                startY = point.y;
            } else if (mode == DragMode.RESIZE_END) {
                endX = point.x;
                endY = point.y;
            }
        }

        @Override
        void resizeCreation(PointF point) {
            endX = point.x;
            endY = point.y;
        }

        @Override
        boolean isTooSmall(float minimum) {
            return distance(startX, startY, endX, endY) < minimum;
        }

        @Override
        void rotateClockwise(float sourceHeight) {
            float rotatedStartX = sourceHeight - startY;
            float rotatedStartY = startX;
            float rotatedEndX = sourceHeight - endY;
            float rotatedEndY = endX;
            startX = rotatedStartX;
            startY = rotatedStartY;
            endX = rotatedEndX;
            endY = rotatedEndY;
        }

        @Override
        RectF visualBounds() {
            float padding = Math.max(1f, strokeWidth * 6f);
            return new RectF(
                    Math.min(startX, endX) - padding,
                    Math.min(startY, endY) - padding,
                    Math.max(startX, endX) + padding,
                    Math.max(startY, endY) + padding);
        }

        @Override
        Annotation copy() {
            return copyTimingTo(new ArrowAnnotation(
                    startX, startY, endX, endY, color, strokeWidth));
        }
    }

    private static final class TextAnnotation extends Annotation {
        float x;
        float baselineY;
        String text;
        float textSize;

        TextAnnotation(float x, float baselineY, String text, float textSize, int color) {
            super(color, 0f);
            this.x = x;
            this.baselineY = baselineY;
            this.text = text;
            this.textSize = textSize;
        }

        RectF bounds(Paint paint) {
            paint.setTextSize(textSize);
            paint.setTypeface(android.graphics.Typeface.create(
                    android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD));
            Paint.FontMetrics metrics = paint.getFontMetrics();
            return new RectF(
                    x,
                    baselineY + metrics.top,
                    x + paint.measureText(text),
                    baselineY + metrics.bottom);
        }

        @Override
        void draw(Canvas canvas, Paint paint, float displayScale) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setTextSize(textSize);
            paint.setTypeface(android.graphics.Typeface.create(
                    android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD));
            canvas.drawText(text, x, baselineY, paint);
        }

        @Override
        boolean hitTest(float hitX, float hitY, float tolerance) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            RectF bounds = bounds(paint);
            bounds.inset(-tolerance, -tolerance);
            return bounds.contains(hitX, hitY);
        }

        @Override
        void translate(float dx, float dy) {
            x += dx;
            baselineY += dy;
        }

        @Override
        void scale(float factor) {
            textSize = clamp(textSize * factor, 12f, 400f);
        }

        @Override
        List<PointF> handles() {
            RectF bounds = bounds(new Paint(Paint.ANTI_ALIAS_FLAG));
            List<PointF> result = new ArrayList<>(1);
            result.add(new PointF(bounds.right, bounds.bottom));
            return result;
        }

        @Override
        DragMode handleAt(float hitX, float hitY, float tolerance) {
            RectF bounds = bounds(new Paint(Paint.ANTI_ALIAS_FLAG));
            return distance(hitX, hitY, bounds.right, bounds.bottom) <= tolerance
                    ? DragMode.RESIZE_CORNER : DragMode.NONE;
        }

        @Override
        void resizeHandle(DragMode mode, PointF point) {
            if (mode != DragMode.RESIZE_CORNER) {
                return;
            }
            RectF bounds = bounds(new Paint(Paint.ANTI_ALIAS_FLAG));
            float oldDiagonal = Math.max(1f,
                    distance(bounds.left, bounds.top, bounds.right, bounds.bottom));
            float newDiagonal = Math.max(1f,
                    distance(bounds.left, bounds.top, point.x, point.y));
            scale(clamp(newDiagonal / oldDiagonal, 0.7f, 1.4f));
        }

        @Override
        void resizeCreation(PointF point) {
            // 文本通过输入框创建，不使用拖拽创建。
        }

        @Override
        boolean isTooSmall(float minimum) {
            return text.isEmpty();
        }

        @Override
        void rotateClockwise(float sourceHeight) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            RectF oldBounds = bounds(paint);
            float centerX = sourceHeight - oldBounds.centerY();
            float centerY = oldBounds.centerX();
            paint.setTextSize(textSize);
            paint.setTypeface(android.graphics.Typeface.create(
                    android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD));
            Paint.FontMetrics metrics = paint.getFontMetrics();
            float width = paint.measureText(text);
            x = centerX - width / 2f;
            baselineY = centerY - (metrics.top + metrics.bottom) / 2f;
        }

        @Override
        RectF visualBounds() {
            return bounds(new Paint(Paint.ANTI_ALIAS_FLAG));
        }

        @Override
        Annotation copy() {
            return copyTimingTo(new TextAnnotation(
                    x, baselineY, text, textSize, color));
        }
    }

    private static float distance(float x1, float y1, float x2, float y2) {
        return (float) Math.hypot(x2 - x1, y2 - y1);
    }

    private static int clampInt(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static float distanceToSegment(
            float px, float py,
            float x1, float y1,
            float x2, float y2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float lengthSquared = dx * dx + dy * dy;
        if (lengthSquared <= 0.0001f) {
            return distance(px, py, x1, y1);
        }
        float t = ((px - x1) * dx + (py - y1) * dy) / lengthSquared;
        t = clamp(t, 0f, 1f);
        return distance(px, py, x1 + t * dx, y1 + t * dy);
    }

    private static final class ImageOperation {
        static final String TYPE_ROTATE_90 = "rotate90";
        static final String TYPE_CROP = "crop";

        final String type;
        final int sourceWidth;
        final int sourceHeight;
        final int left;
        final int top;
        final int right;
        final int bottom;

        private ImageOperation(
                String type,
                int sourceWidth,
                int sourceHeight,
                int left,
                int top,
                int right,
                int bottom) {
            this.type = type;
            this.sourceWidth = sourceWidth;
            this.sourceHeight = sourceHeight;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        static ImageOperation rotation() {
            return new ImageOperation(TYPE_ROTATE_90, 0, 0, 0, 0, 0, 0);
        }

        static ImageOperation crop(
                int sourceWidth,
                int sourceHeight,
                int left,
                int top,
                int right,
                int bottom) {
            return new ImageOperation(
                    TYPE_CROP,
                    sourceWidth,
                    sourceHeight,
                    left,
                    top,
                    right,
                    bottom);
        }

        JSONObject toJson() {
            JSONObject object = new JSONObject();
            try {
                object.put("type", type);
                if (TYPE_CROP.equals(type)) {
                    object.put("sourceWidth", sourceWidth);
                    object.put("sourceHeight", sourceHeight);
                    object.put("left", left);
                    object.put("top", top);
                    object.put("right", right);
                    object.put("bottom", bottom);
                }
            } catch (JSONException impossible) {
                // JSONObject 写入基础类型不会失败。
            }
            return object;
        }
    }
}
