package com.percy.typhoto;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.LongSparseArray;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 拍摄页最近结果列表：缩略图进入编辑，正文支持长按多选。 */
final class CameraRecentRecordAdapter
        extends RecyclerView.Adapter<CameraRecentRecordAdapter.RecordHolder> {
    enum RecordFilter {
        ALL,
        PHOTO,
        VIDEO
    }

    interface Listener {
        void onOpenRecord(@NonNull FileRecordEntry entry);

        void onOpenEditor(@NonNull FileRecordEntry entry);

        void onSelectionChanged(boolean selectionMode, int selectedCount);
    }

    private static final Comparator<FileRecordEntry> NEWEST_FIRST = (left, right) -> {
        int byTime = Long.compare(right.getModifiedAt(), left.getModifiedAt());
        return byTime != 0 ? byTime : Long.compare(right.getId(), left.getId());
    };

    private final Context context;
    private final Listener listener;
    private final boolean screenCaptureLabels;
    private final List<FileRecordEntry> allRecords = new ArrayList<>();
    private final List<FileRecordEntry> visibleRecords = new ArrayList<>();
    private final Set<Long> selectedIds = new HashSet<>();
    private final LongSparseArray<String> categoryNames = new LongSparseArray<>();
    private final SimpleDateFormat dateFormat =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
    private final ExecutorService thumbnailExecutor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> thumbnailCache =
            new LruCache<String, Bitmap>(8 * 1024) {
                @Override
                protected int sizeOf(@NonNull String key, @NonNull Bitmap value) {
                    return Math.max(1, value.getAllocationByteCount() / 1024);
                }
            };
    private boolean released;
    private boolean selectionMode;
    private RecordFilter filter = RecordFilter.ALL;

    CameraRecentRecordAdapter(
            @NonNull Context context,
            @NonNull Listener listener) {
        this(context, listener, false);
    }

    CameraRecentRecordAdapter(
            @NonNull Context context,
            @NonNull Listener listener,
            boolean screenCaptureLabels) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.screenCaptureLabels = screenCaptureLabels;
        setHasStableIds(true);
    }

    void submit(
            @NonNull List<FileRecordEntry> newRecords,
            @NonNull List<RecordCategory> categories) {
        categoryNames.clear();
        for (RecordCategory category : categories) {
            categoryNames.put(category.getId(), category.getName());
        }
        allRecords.clear();
        allRecords.addAll(newRecords);
        Collections.sort(allRecords, NEWEST_FIRST);
        Set<Long> validIds = new HashSet<>();
        for (FileRecordEntry record : allRecords) {
            validIds.add(record.getId());
        }
        selectedIds.retainAll(validIds);
        rebuildVisibleRecords();
        if (selectedIds.isEmpty() && !selectionMode) {
            selectionMode = false;
        }
        notifyDataSetChanged();
        notifySelectionChanged();
    }

    void setFilter(@NonNull RecordFilter requestedFilter) {
        filter = requestedFilter;
        rebuildVisibleRecords();
        notifyDataSetChanged();
    }

    @NonNull
    RecordFilter getFilter() {
        return filter;
    }

    void sortNewestFirst() {
        Collections.sort(allRecords, NEWEST_FIRST);
        rebuildVisibleRecords();
        notifyDataSetChanged();
    }

    void enterSelectionMode() {
        if (!selectionMode) {
            selectionMode = true;
            notifyDataSetChanged();
            notifySelectionChanged();
        }
    }

    void selectAllVisible() {
        selectionMode = true;
        for (FileRecordEntry entry : visibleRecords) {
            selectedIds.add(entry.getId());
        }
        notifyDataSetChanged();
        notifySelectionChanged();
    }

    void clearSelection(boolean exitSelectionMode) {
        selectedIds.clear();
        if (exitSelectionMode) {
            selectionMode = false;
        }
        notifyDataSetChanged();
        notifySelectionChanged();
    }

    boolean isSelectionMode() {
        return selectionMode;
    }

    int getSelectedCount() {
        return selectedIds.size();
    }

    @NonNull
    List<FileRecordEntry> getSelectedRecords() {
        List<FileRecordEntry> selected = new ArrayList<>();
        for (FileRecordEntry entry : allRecords) {
            if (selectedIds.contains(entry.getId())) {
                selected.add(entry);
            }
        }
        Collections.sort(selected, NEWEST_FIRST);
        return selected;
    }

    @NonNull
    List<FileRecordEntry> getVisibleRecords() {
        return new ArrayList<>(visibleRecords);
    }

    @Override
    public long getItemId(int position) {
        return visibleRecords.get(position).getId();
    }

    @NonNull
    @Override
    public RecordHolder onCreateViewHolder(
            @NonNull ViewGroup parent,
            int viewType) {
        return new RecordHolder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_camera_recent_record, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecordHolder holder, int position) {
        FileRecordEntry entry = visibleRecords.get(position);
        boolean video = entry.isVideo();
        holder.format.setText(video
                ? (screenCaptureLabels
                ? R.string.screen_capture_item_recording
                : R.string.camera_recent_video)
                : (screenCaptureLabels
                ? R.string.screen_capture_item_screenshot
                : R.string.camera_recent_photo));
        holder.name.setText(entry.getName());
        holder.thumbnailLabel.setText(video
                ? (screenCaptureLabels
                ? R.string.screen_capture_item_recording
                : R.string.camera_recent_video)
                : (screenCaptureLabels
                ? R.string.screen_capture_item_screenshot
                : R.string.camera_recent_photo));

        String category = entry.getCategoryId() <= 0L
                ? context.getString(R.string.file_record_uncategorized)
                : categoryNames.get(entry.getCategoryId());
        if (category == null || category.trim().isEmpty()) {
            category = context.getString(R.string.file_record_uncategorized);
        }
        holder.category.setText(context.getString(
                R.string.camera_recent_category, category));
        holder.modified.setText(context.getString(
                R.string.camera_recent_modified,
                dateFormat.format(new Date(Math.max(0L, entry.getModifiedAt())))));
        if (video) {
            holder.duration.setVisibility(View.VISIBLE);
            holder.duration.setText(context.getString(
                    R.string.camera_recent_duration,
                    formatDuration(entry.getDurationMs())));
        } else {
            holder.duration.setText("");
            holder.duration.setVisibility(View.GONE);
        }

        bindThumbnail(holder, entry);
        boolean selected = selectedIds.contains(entry.getId());
        holder.itemView.setContentDescription(entry.getName());
        holder.selected.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        holder.selected.setOnCheckedChangeListener(null);
        holder.selected.setChecked(selected);
        holder.selected.setOnCheckedChangeListener((button, checked) -> {
            if (checked != selectedIds.contains(entry.getId())) {
                toggleSelection(entry);
            }
        });
        holder.thumbnailContainer.setOnClickListener(
                ignored -> listener.onOpenEditor(entry));
        holder.content.setOnLongClickListener(ignored -> {
            selectionMode = true;
            toggleSelection(entry);
            return true;
        });
        holder.content.setOnClickListener(ignored -> {
            if (selectionMode) {
                toggleSelection(entry);
            } else {
                listener.onOpenRecord(entry);
            }
        });
    }

    @Override
    public int getItemCount() {
        return visibleRecords.size();
    }

    @Override
    public void onViewRecycled(@NonNull RecordHolder holder) {
        holder.thumbnail.setTag(null);
        holder.thumbnail.setImageDrawable(null);
        holder.thumbnailLabel.setVisibility(View.VISIBLE);
        holder.thumbnailContainer.setOnClickListener(null);
        holder.content.setOnClickListener(null);
        holder.content.setOnLongClickListener(null);
        holder.selected.setOnCheckedChangeListener(null);
        super.onViewRecycled(holder);
    }

    void release() {
        released = true;
        thumbnailExecutor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        thumbnailCache.evictAll();
    }

    private void bindThumbnail(RecordHolder holder, FileRecordEntry entry) {
        String key = entry.getFilePath() + ':' + entry.getModifiedAt();
        holder.thumbnail.setTag(key);
        holder.thumbnail.setImageDrawable(null);
        holder.thumbnailLabel.setVisibility(View.VISIBLE);
        Bitmap cached = thumbnailCache.get(key);
        if (cached != null) {
            holder.thumbnail.setImageBitmap(cached);
            holder.thumbnailLabel.setVisibility(View.GONE);
            return;
        }
        if (released) {
            return;
        }
        int widthPx = Math.max(180, Math.round(
                82f * context.getResources().getDisplayMetrics().density));
        int heightPx = Math.max(120, Math.round(
                72f * context.getResources().getDisplayMetrics().density));
        thumbnailExecutor.execute(() -> {
            Bitmap bitmap = FileRecordThumbnailLoader.load(
                    context, entry, widthPx, heightPx);
            if (bitmap == null || released) {
                return;
            }
            thumbnailCache.put(key, bitmap);
            mainHandler.post(() -> {
                if (released || !key.equals(holder.thumbnail.getTag())) {
                    return;
                }
                holder.thumbnail.setImageBitmap(bitmap);
                holder.thumbnailLabel.setVisibility(View.GONE);
            });
        });
    }

    private void rebuildVisibleRecords() {
        visibleRecords.clear();
        for (FileRecordEntry entry : allRecords) {
            if (filter == RecordFilter.ALL
                    || (filter == RecordFilter.PHOTO && entry.isPhoto())
                    || (filter == RecordFilter.VIDEO && entry.isVideo())) {
                visibleRecords.add(entry);
            }
        }
        Collections.sort(visibleRecords, NEWEST_FIRST);
    }

    private void toggleSelection(FileRecordEntry entry) {
        selectionMode = true;
        if (!selectedIds.add(entry.getId())) {
            selectedIds.remove(entry.getId());
        }
        notifyDataSetChanged();
        notifySelectionChanged();
    }

    private void notifySelectionChanged() {
        listener.onSelectionChanged(selectionMode, selectedIds.size());
    }

    @NonNull
    private static String formatDuration(long durationMs) {
        long totalSeconds = Math.max(0L, durationMs / 1_000L);
        long hours = totalSeconds / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;
        long seconds = totalSeconds % 60L;
        return hours > 0L
                ? String.format(Locale.CHINA, "%02d:%02d:%02d", hours, minutes, seconds)
                : String.format(Locale.CHINA, "%02d:%02d", minutes, seconds);
    }

    static final class RecordHolder extends RecyclerView.ViewHolder {
        final ImageView thumbnail;
        final View thumbnailContainer;
        final View content;
        final TextView thumbnailLabel;
        final TextView format;
        final TextView duration;
        final TextView name;
        final TextView category;
        final TextView modified;
        final CheckBox selected;

        RecordHolder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.camera_recent_thumbnail);
            thumbnailContainer = itemView.findViewById(
                    R.id.camera_recent_thumbnail_container);
            content = itemView.findViewById(R.id.camera_recent_content);
            thumbnailLabel = itemView.findViewById(R.id.camera_recent_thumbnail_label);
            format = itemView.findViewById(R.id.camera_recent_format);
            duration = itemView.findViewById(R.id.camera_recent_duration);
            name = itemView.findViewById(R.id.camera_recent_name);
            category = itemView.findViewById(R.id.camera_recent_category);
            modified = itemView.findViewById(R.id.camera_recent_modified);
            selected = itemView.findViewById(R.id.camera_recent_selected);
        }
    }
}
