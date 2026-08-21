package com.percy.typhoto;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.AppCompatCheckBox;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class ObjectRecordAdapter
        extends RecyclerView.Adapter<ObjectRecordAdapter.Holder> {
    public interface Actions {
        void onPreview(@NonNull ObjectRecord record);
        void onEditInfo(@NonNull ObjectRecord record);
        void onRename(@NonNull ObjectRecord record);
        void onCategory(@NonNull ObjectRecord record);
        void onShare(@NonNull ObjectRecord record);
        void onDelete(@NonNull ObjectRecord record);
        void onSelectionChanged(@NonNull ObjectRecord record, boolean selected);
        void onSelectionModeRequested(@NonNull ObjectRecord record);
    }

    private final List<ObjectRecord> records = new ArrayList<>();
    private final Set<Long> selectedIds = new HashSet<>();
    private final Actions actions;
    private boolean selectionMode;
    private final SimpleDateFormat timeFormat =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);

    public ObjectRecordAdapter(@NonNull Actions actions) {
        this.actions = actions;
    }

    public void submit(@NonNull List<ObjectRecord> values) {
        records.clear();
        records.addAll(values);
        notifyDataSetChanged();
    }

    public void setSelectionState(boolean enabled, @NonNull Set<Long> values) {
        selectionMode = enabled;
        selectedIds.clear();
        selectedIds.addAll(values);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(
                R.layout.item_object_record, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ObjectRecord record = records.get(position);
        holder.name.setText(record.name);
        holder.category.setText(holder.itemView.getContext().getString(
                R.string.object_item_category, record.category));
        holder.time.setText(holder.itemView.getContext().getString(
                R.string.object_item_time, timeFormat.format(new Date(record.registeredAt))));
        holder.image.setImageBitmap(loadThumbnail(record.imagePath));
        holder.image.setOnClickListener(view -> actions.onPreview(record));
        holder.info.setOnClickListener(view -> {
            if (selectionMode) {
                actions.onSelectionChanged(record, !selectedIds.contains(record.id));
            } else {
                actions.onEditInfo(record);
            }
        });
        holder.info.setOnLongClickListener(view -> {
            actions.onSelectionModeRequested(record);
            return true;
        });
        holder.itemView.setOnLongClickListener(view -> {
            actions.onSelectionModeRequested(record);
            return true;
        });

        boolean selected = selectedIds.contains(record.id);
        holder.selection.setOnCheckedChangeListener(null);
        holder.selection.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        holder.selection.setChecked(selected);
        holder.selection.setOnCheckedChangeListener((button, checked) ->
                actions.onSelectionChanged(record, checked));
        holder.actions.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
        holder.rename.setOnClickListener(view -> actions.onRename(record));
        holder.categoryButton.setOnClickListener(view -> actions.onCategory(record));
        holder.share.setOnClickListener(view -> actions.onShare(record));
        holder.delete.setOnClickListener(view -> actions.onDelete(record));
    }

    @Override
    public int getItemCount() {
        return records.size();
    }

    private static Bitmap loadThumbnail(String path) {
        if (path == null || !new File(path).isFile()) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        int sample = 1;
        while (bounds.outWidth / sample > 320 || bounds.outHeight / sample > 240) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = Math.max(1, sample);
        return BitmapFactory.decodeFile(path, options);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView image;
        final View info;
        final View actions;
        final TextView name;
        final TextView category;
        final TextView time;
        final AppCompatButton rename;
        final AppCompatButton categoryButton;
        final AppCompatButton share;
        final AppCompatButton delete;
        final AppCompatCheckBox selection;

        Holder(@NonNull View view) {
            super(view);
            image = view.findViewById(R.id.object_item_image);
            info = view.findViewById(R.id.object_item_info);
            actions = view.findViewById(R.id.object_item_actions);
            name = view.findViewById(R.id.object_item_name);
            category = view.findViewById(R.id.object_item_category);
            time = view.findViewById(R.id.object_item_time);
            rename = view.findViewById(R.id.object_item_rename);
            categoryButton = view.findViewById(R.id.object_item_category_button);
            share = view.findViewById(R.id.object_item_share);
            delete = view.findViewById(R.id.object_item_delete);
            selection = view.findViewById(R.id.object_item_selection);
        }
    }
}
