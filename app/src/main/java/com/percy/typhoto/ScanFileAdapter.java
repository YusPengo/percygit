package com.percy.typhoto;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class ScanFileAdapter extends RecyclerView.Adapter<ScanFileAdapter.Holder> {
    public interface Listener {
        void onOpen(ScanRecordFile file);
        void onManage(ScanRecordFile file);
    }

    private final List<ScanRecordFile> items = new ArrayList<>();
    private final Listener listener;
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);

    public ScanFileAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<ScanRecordFile> files) {
        items.clear();
        items.addAll(files);
        notifyDataSetChanged();
    }

    @NonNull @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_scan_file, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ScanRecordFile file = items.get(position);
        holder.icon.setImageResource(file.isFolder() ? R.drawable.ic_scan_folder : R.drawable.ic_scan_document);
        holder.name.setText(file.name);
        holder.meta.setText(holder.itemView.getContext().getString(R.string.scan_creator_time,
                file.creator, dateFormat.format(new Date(file.createdAt))));
        if (file.isFolder()) {
            holder.summary.setText(R.string.scan_file_type_folder);
        } else if (file.isOcrDocument()) {
            holder.summary.setText(holder.itemView.getContext().getString(
                    R.string.scan_file_type_document, file.documentPageCount));
        } else if (file.type == ScanRecordFile.TYPE_WEIGHT) {
            holder.summary.setText(holder.itemView.getContext().getString(R.string.scan_file_weight_summary,
                    file.barcodeCount, file.totalQuantity, file.totalWeight));
        } else {
            holder.summary.setText(holder.itemView.getContext().getString(R.string.scan_file_summary,
                    file.barcodeCount, file.totalQuantity));
        }
        holder.itemView.setOnClickListener(view -> listener.onOpen(file));
        holder.itemView.setOnLongClickListener(view -> { listener.onManage(file); return true; });
        holder.more.setOnClickListener(view -> listener.onManage(file));
    }

    @Override public int getItemCount() { return items.size(); }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView name;
        final TextView meta;
        final TextView summary;
        final TextView more;
        Holder(View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.scan_file_icon);
            name = itemView.findViewById(R.id.scan_file_name);
            meta = itemView.findViewById(R.id.scan_file_meta);
            summary = itemView.findViewById(R.id.scan_file_summary);
            more = itemView.findViewById(R.id.scan_file_more);
        }
    }
}
