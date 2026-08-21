package com.percy.typhoto;

import android.content.Context;
import android.graphics.RectF;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 图片和视频组合编辑器共用的布局模型。
 *
 * <p>平移值使用 -1 至 1 的归一化坐标；缩放值 1 表示填满当前视窗。</p>
 */
public final class CompositionLayoutConfig {
    public enum Mode {
        HORIZONTAL,
        VERTICAL,
        GRID
    }

    public static final class ItemTransform {
        private final float zoom;
        private final float panX;
        private final float panY;

        public ItemTransform(float zoom, float panX, float panY) {
            this.zoom = clamp(zoom, 1f, 4f);
            this.panX = clamp(panX, -1f, 1f);
            this.panY = clamp(panY, -1f, 1f);
        }

        public float getZoom() {
            return zoom;
        }

        public float getPanX() {
            return panX;
        }

        public float getPanY() {
            return panY;
        }
    }

    private final Mode mode;
    private final List<ItemTransform> itemTransforms;

    public CompositionLayoutConfig(
            @NonNull Mode mode,
            @NonNull List<ItemTransform> itemTransforms) {
        this.mode = mode;
        this.itemTransforms = Collections.unmodifiableList(
                new ArrayList<>(itemTransforms));
    }

    @NonNull
    public Mode getMode() {
        return mode;
    }

    @NonNull
    public List<ItemTransform> getItemTransforms() {
        return itemTransforms;
    }

    @NonNull
    public ItemTransform getTransform(int index) {
        if (index < 0 || index >= itemTransforms.size()) {
            return new ItemTransform(1f, 0f, 0f);
        }
        return itemTransforms.get(index);
    }

    public static int outputWidth(@NonNull Mode mode, boolean video) {
        int longEdge = video ? 1_920 : 2_048;
        int shortEdge = video ? 1_080 : 1_152;
        if (mode == Mode.VERTICAL) {
            return shortEdge;
        }
        return longEdge;
    }

    public static int outputHeight(@NonNull Mode mode, boolean video) {
        int longEdge = video ? 1_920 : 2_048;
        int shortEdge = video ? 1_080 : 1_152;
        if (mode == Mode.VERTICAL) {
            return longEdge;
        }
        if (mode == Mode.GRID) {
            return longEdge;
        }
        return shortEdge;
    }

    /**
     * 照片拼图输出文件使用的单边留白像素。预览和实际 JPEG 必须共同调用此方法。
     */
    public static int photoGutterPixels(@NonNull Context context) {
        return Math.max(
                4,
                Math.round(context.getResources().getDisplayMetrics().density * 3f));
    }

    /**
     * 计算第 index 个视窗的位置。GRID 最后一行不足时保持水平居中。
     */
    @NonNull
    public static RectF cellRect(
            int index,
            int itemCount,
            @NonNull Mode mode,
            float left,
            float top,
            float width,
            float height) {
        if (itemCount <= 0 || index < 0 || index >= itemCount
                || width <= 0f || height <= 0f) {
            return new RectF(left, top, left, top);
        }
        if (mode == Mode.HORIZONTAL) {
            float cellWidth = width / itemCount;
            return new RectF(
                    left + index * cellWidth,
                    top,
                    left + (index + 1) * cellWidth,
                    top + height);
        }
        if (mode == Mode.VERTICAL) {
            float cellHeight = height / itemCount;
            return new RectF(
                    left,
                    top + index * cellHeight,
                    left + width,
                    top + (index + 1) * cellHeight);
        }

        int columns = itemCount <= 2
                ? itemCount
                : (int) Math.ceil(Math.sqrt(itemCount));
        int rows = (int) Math.ceil(itemCount / (double) columns);
        float cellWidth = width / columns;
        float cellHeight = height / rows;
        int row = index / columns;
        int column = index % columns;
        int rowCount = row == rows - 1
                ? itemCount - row * columns
                : columns;
        float rowOffset = (columns - rowCount) * cellWidth / 2f;
        return new RectF(
                left + rowOffset + column * cellWidth,
                top + row * cellHeight,
                left + rowOffset + (column + 1) * cellWidth,
                top + (row + 1) * cellHeight);
    }

    /**
     * 计算中心裁切源区域，并叠加用户在视窗内的缩放和平移。
     */
    @NonNull
    public static RectF sourceCrop(
            int sourceWidth,
            int sourceHeight,
            float destinationWidth,
            float destinationHeight,
            @NonNull ItemTransform transform) {
        if (sourceWidth <= 0 || sourceHeight <= 0
                || destinationWidth <= 0f || destinationHeight <= 0f) {
            return new RectF();
        }
        float sourceAspect = sourceWidth / (float) sourceHeight;
        float destinationAspect = destinationWidth / destinationHeight;
        float cropWidth;
        float cropHeight;
        if (sourceAspect > destinationAspect) {
            cropHeight = sourceHeight;
            cropWidth = cropHeight * destinationAspect;
        } else {
            cropWidth = sourceWidth;
            cropHeight = cropWidth / destinationAspect;
        }

        cropWidth = Math.max(1f, cropWidth / transform.getZoom());
        cropHeight = Math.max(1f, cropHeight / transform.getZoom());
        float availableX = Math.max(0f, sourceWidth - cropWidth);
        float availableY = Math.max(0f, sourceHeight - cropHeight);
        float centerX = sourceWidth / 2f + transform.getPanX() * availableX / 2f;
        float centerY = sourceHeight / 2f + transform.getPanY() * availableY / 2f;
        float left = clamp(centerX - cropWidth / 2f, 0f, sourceWidth - cropWidth);
        float top = clamp(centerY - cropHeight / 2f, 0f, sourceHeight - cropHeight);
        return new RectF(left, top, left + cropWidth, top + cropHeight);
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
