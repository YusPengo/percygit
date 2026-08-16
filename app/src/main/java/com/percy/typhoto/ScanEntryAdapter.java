package com.percy.typhoto;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class ScanEntryAdapter extends RecyclerView.Adapter<ScanEntryAdapter.Holder> {
    public interface Listener { void onClick(ScanEntry entry); }
    private final List<ScanEntry> items = new ArrayList<>();
    private final Listener listener;
    private final boolean showWeight;
    private final SimpleDateFormat format = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA);

    public ScanEntryAdapter(boolean showWeight, Listener listener) {
        this.showWeight = showWeight;
        this.listener = listener;
    }
    public void submit(List<ScanEntry> entries) { items.clear(); items.addAll(entries); notifyDataSetChanged(); }
    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_scan_entry, parent, false));
    }
    @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
        ScanEntry entry = items.get(position);
        holder.index.setText(String.format(Locale.CHINA, "%d.", position + 1));
        holder.content.setText(entry.content);
        holder.meta.setText(holder.itemView.getContext().getString(R.string.scan_entry_subtitle,
                format.format(new Date(entry.updatedAt)), entry.format));
        holder.quantity.setText(showWeight
                ? String.format(Locale.CHINA, "%d\n%.2f", entry.quantity, entry.weight)
                : String.valueOf(entry.quantity));
        holder.itemView.setOnClickListener(view -> listener.onClick(entry));
    }
    @Override public int getItemCount() { return items.size(); }
    static final class Holder extends RecyclerView.ViewHolder {
        final TextView index, content, meta, quantity;
        Holder(View view) { super(view); index=view.findViewById(R.id.scan_entry_index); content=view.findViewById(R.id.scan_entry_content);
            meta=view.findViewById(R.id.scan_entry_meta); quantity=view.findViewById(R.id.scan_entry_quantity); }
    }
}
