package com.percy.typhoto;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.LongSparseArray;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatButton;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 文件记录列表；防御性地按修改时间倒序，并为每行提供明确操作入口。 */
public final class FileRecordAdapter
        extends RecyclerView.Adapter<FileRecordAdapter.RecordHolder> {
    public interface Listener {
        void onOpen(@NonNull FileRecordEntry entry);

        void onRename(@NonNull FileRecordEntry entry);

        void onCategory(@NonNull FileRecordEntry entry);

        void onExport(@NonNull FileRecordEntry entry);

        void onDelete(@NonNull FileRecordEntry entry);
    }

    private static final Comparator<FileRecordEntry> NEWEST_FIRST = (left, right) -> {
        int byTime = Long.compare(right.getModifiedAt(), left.getModifiedAt());
        return byTime != 0 ? byTime : Long.compare(right.getId(), left.getId());
    };

    private final Listener listener;
    private Context context;
    private Activity labelActivity;
    private final List<FileRecordEntry> records = new ArrayList<>();
    private final LongSparseArray<String> categoryNames = new LongSparseArray<>();
    private final SimpleDateFormat modifiedFormatter =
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

    public FileRecordAdapter(@NonNull Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public FileRecordAdapter(
            @NonNull Context context,
            @NonNull Listener listener) {
        this(listener);
        this.context = context.getApplicationContext();
        if (context instanceof Activity) {
            labelActivity = (Activity) context;
        }
    }

    public void submit(
            @NonNull List<FileRecordEntry> newRecords,
            @NonNull List<RecordCategory> categories) {
        submitList(newRecords, categories);
    }

    public void submitList(
            @NonNull List<FileRecordEntry> newRecords,
            @NonNull List<RecordCategory> categories) {
        categoryNames.clear();
        for (RecordCategory category : categories) {
            categoryNames.put(category.getId(), category.getName());
        }
        records.clear();
        records.addAll(newRecords);
        Collections.sort(records, NEWEST_FIRST);
        notifyDataSetChanged();
    }

    public void submitList(@NonNull List<FileRecordEntry> newRecords) {
        records.clear();
        records.addAll(newRecords);
        Collections.sort(records, NEWEST_FIRST);
        notifyDataSetChanged();
    }

    public void setCategories(@NonNull List<RecordCategory> categories) {
        categoryNames.clear();
        for (RecordCategory category : categories) {
            categoryNames.put(category.getId(), category.getName());
        }
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        return records.get(position).getId();
    }

    @NonNull
    @Override
    public RecordHolder onCreateViewHolder(
            @NonNull ViewGroup parent,
            int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_file_record, parent, false);
        RecordHolder holder = new RecordHolder(view);
        if (labelActivity != null) {
            LabelRenameHelper.attach(
                    labelActivity,
                    holder.rename,
                    "file_record_action_rename",
                    10);
            LabelRenameHelper.attach(
                    labelActivity,
                    holder.categoryAction,
                    "file_record_action_category",
                    10);
            LabelRenameHelper.attach(
                    labelActivity,
                    holder.export,
                    "file_record_action_export",
                    10);
            LabelRenameHelper.attach(
                    labelActivity,
                    holder.delete,
                    "file_record_action_delete",
                    10);
        }
        return holder;
    }

    @Override
    public void onBindViewHolder(
            @NonNull RecordHolder holder,
            int position) {
        FileRecordEntry entry = records.get(position);
        holder.format.setText(formatLabel(holder.itemView, entry));
        holder.name.setText(entry.getName());
        bindThumbnail(holder, entry);

        String categoryName = entry.getCategoryId() <= 0L
                ? null : categoryNames.get(entry.getCategoryId());
        if (categoryName == null || categoryName.trim().isEmpty()) {
            categoryName = holder.itemView.getContext()
                    .getString(R.string.file_record_uncategorized);
        }
        holder.category.setText(holder.itemView.getContext().getString(
                R.string.file_record_category_value, categoryName));

        long safeTime = Math.max(0L, entry.getModifiedAt());
        holder.modified.setText(holder.itemView.getContext().getString(
                R.string.file_record_modified_value,
                modifiedFormatter.format(new Date(safeTime))));

        if (entry.isAudio() || entry.isVideo()) {
            String duration = entry.getDurationMs() > 0L
                    ? formatDuration(entry.getDurationMs())
                    : holder.itemView.getContext()
                    .getString(R.string.file_record_duration_unknown);
            holder.duration.setText(holder.itemView.getContext().getString(
                    R.string.file_record_duration_value, duration));
            holder.duration.setVisibility(View.VISIBLE);
        } else {
            holder.duration.setText("");
            holder.duration.setVisibility(View.GONE);
        }

        holder.itemView.setOnClickListener(ignored -> listener.onOpen(entry));
        holder.nameHold.setActions(
                () -> listener.onOpen(entry),
                () -> listener.onRename(entry));
        holder.rename.setOnClickListener(ignored -> listener.onRename(entry));
        holder.categoryAction.setOnClickListener(ignored -> listener.onCategory(entry));
        holder.export.setOnClickListener(ignored -> listener.onExport(entry));
        holder.delete.setOnClickListener(ignored -> listener.onDelete(entry));

        holder.name.setContentDescription(holder.itemView.getContext().getString(
                entry.isImported()
                                && FileRecordEntry.FORMAT_PDF.equals(entry.getFormat())
                        ? R.string.file_record_name_description_read_only
                        : R.string.file_record_name_description,
                entry.getName()));
        setActionDescription(holder.rename, entry);
        setActionDescription(holder.categoryAction, entry);
        setActionDescription(holder.export, entry);
        setActionDescription(holder.delete, entry);
    }

    @Override
    public int getItemCount() {
        return records.size();
    }

    @Override
    public void onViewRecycled(@NonNull RecordHolder holder) {
        holder.nameHold.cancel();
        holder.thumbnail.setTag(null);
        holder.thumbnail.setImageDrawable(null);
        holder.thumbnailLabel.setVisibility(View.VISIBLE);
        holder.itemView.setOnClickListener(null);
        holder.rename.setOnClickListener(null);
        holder.categoryAction.setOnClickListener(null);
        holder.export.setOnClickListener(null);
        holder.delete.setOnClickListener(null);
        super.onViewRecycled(holder);
    }

    public void release() {
        released = true;
        thumbnailExecutor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        thumbnailCache.evictAll();
    }

    private void bindThumbnail(RecordHolder holder, FileRecordEntry entry) {
        String key = entry.getFilePath() + ':' + entry.getModifiedAt();
        holder.thumbnail.setTag(key);
        holder.thumbnail.setImageDrawable(null);
        holder.thumbnailLabel.setText(thumbnailLabel(entry));
        holder.thumbnailLabel.setVisibility(View.VISIBLE);
        Bitmap cached = thumbnailCache.get(key);
        if (cached != null) {
            holder.thumbnail.setImageBitmap(cached);
            holder.thumbnailLabel.setVisibility(View.GONE);
            return;
        }
        Context loaderContext = context;
        if (loaderContext == null || released) {
            return;
        }
        int sizePx = Math.max(180, Math.round(
                90f * loaderContext.getResources().getDisplayMetrics().density));
        thumbnailExecutor.execute(() -> {
            Bitmap bitmap = FileRecordThumbnailLoader.load(
                    loaderContext, entry, sizePx, sizePx);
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

    private static String thumbnailLabel(FileRecordEntry entry) {
        switch (entry.getFormat()) {
            case FileRecordEntry.FORMAT_DOCX:
                return "Word\nDOCX";
            case FileRecordEntry.FORMAT_XLSX:
                return "Excel\nXLSX";
            case FileRecordEntry.FORMAT_PDF:
                return "PDF";
            case FileRecordEntry.FORMAT_MARKDOWN:
                return "Markdown\nMD";
            case FileRecordEntry.FORMAT_AUDIO:
                return "语音";
            case FileRecordEntry.FORMAT_VIDEO:
                return "视频";
            case FileRecordEntry.FORMAT_PHOTO:
                return "照片";
            default:
                return extensionLabel(entry.getName());
        }
    }

    private static void setActionDescription(
            AppCompatButton button,
            FileRecordEntry entry) {
        button.setContentDescription(button.getContext().getString(
                R.string.file_record_action_description,
                button.getText(),
                entry.getName()));
    }

    private static CharSequence formatLabel(View view, FileRecordEntry entry) {
        switch (entry.getFormat()) {
            case FileRecordEntry.FORMAT_DOCX:
                return view.getContext().getText(R.string.file_record_format_docx);
            case FileRecordEntry.FORMAT_XLSX:
                return view.getContext().getText(R.string.file_record_format_xlsx);
            case FileRecordEntry.FORMAT_PDF:
                return view.getContext().getText(entry.isImported()
                        ? R.string.file_record_format_pdf_read_only
                        : R.string.file_record_format_pdf);
            case FileRecordEntry.FORMAT_MARKDOWN:
                return view.getContext().getText(R.string.file_record_format_markdown);
            case FileRecordEntry.FORMAT_AUDIO:
                return view.getContext().getText(R.string.file_record_format_audio);
            case FileRecordEntry.FORMAT_VIDEO:
                return view.getContext().getText(R.string.file_record_format_video);
            case FileRecordEntry.FORMAT_PHOTO:
                return view.getContext().getText(R.string.file_record_format_photo);
            case FileRecordEntry.FORMAT_FILE:
                return view.getContext().getString(
                        R.string.file_record_format_file,
                        extensionLabel(entry.getName()));
            default:
                return view.getContext().getText(R.string.file_record_format_unknown);
        }
    }

    @NonNull
    private static String extensionLabel(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 && dot + 1 < name.length()
                ? name.substring(dot + 1).toUpperCase(Locale.ROOT)
                : "FILE";
    }

    @NonNull
    private static String formatDuration(long durationMs) {
        long totalSeconds = Math.max(0L, durationMs) / 1_000L;
        long hours = totalSeconds / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return String.format(
                    Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds);
    }

    static final class RecordHolder extends RecyclerView.ViewHolder {
        private final TextView format;
        private final TextView duration;
        private final TextView name;
        private final TextView category;
        private final TextView modified;
        private final ImageView thumbnail;
        private final TextView thumbnailLabel;
        private final AppCompatButton rename;
        private final AppCompatButton categoryAction;
        private final AppCompatButton export;
        private final AppCompatButton delete;
        private final HoldActionHelper.Binding nameHold;

        RecordHolder(@NonNull View itemView) {
            super(itemView);
            format = itemView.findViewById(R.id.record_item_format);
            duration = itemView.findViewById(R.id.record_item_duration);
            name = itemView.findViewById(R.id.record_item_name);
            category = itemView.findViewById(R.id.record_item_category);
            modified = itemView.findViewById(R.id.record_item_modified);
            thumbnail = itemView.findViewById(R.id.record_item_thumbnail);
            thumbnailLabel = itemView.findViewById(R.id.record_item_thumbnail_label);
            rename = itemView.findViewById(R.id.button_record_rename);
            categoryAction = itemView.findViewById(R.id.button_record_category);
            export = itemView.findViewById(R.id.button_record_export);
            delete = itemView.findViewById(R.id.button_record_delete);
            nameHold = HoldActionHelper.attach(name);
        }
    }
}
