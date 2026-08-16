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
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ScanDocumentPageAdapter
        extends RecyclerView.Adapter<ScanDocumentPageAdapter.Holder> {
    public interface Listener {
        void onPreview(ScanDocumentPage page);
        void onEditText(ScanDocumentPage page);
        void onMove(ScanDocumentPage page, int direction);
        void onDelete(ScanDocumentPage page);
    }

    private final List<ScanDocumentPage> items = new ArrayList<>();
    private final Listener listener;
    private final ExecutorService thumbnails = Executors.newFixedThreadPool(2);

    public ScanDocumentPageAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<ScanDocumentPage> pages) {
        items.clear();
        items.addAll(pages);
        notifyDataSetChanged();
    }

    public void close() {
        thumbnails.shutdownNow();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_scan_document_page, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ScanDocumentPage page = items.get(position);
        if (holder.bitmap != null && !holder.bitmap.isRecycled()) holder.bitmap.recycle();
        holder.bitmap = null;
        holder.number.setText(holder.itemView.getContext().getString(
                R.string.scan_document_page_number, position + 1));
        String text = page.ocrText == null ? "" : page.ocrText.trim().replace('\n', ' ');
        if (text.isEmpty()) holder.text.setText(R.string.scan_document_no_text);
        else holder.text.setText(text);
        holder.image.setImageDrawable(null);
        holder.image.setTag(page.imagePath);
        thumbnails.execute(() -> {
            Bitmap bitmap = decodeThumbnail(page.imagePath);
            holder.image.post(() -> {
                if (page.imagePath.equals(holder.image.getTag())) {
                    holder.bitmap = bitmap;
                    holder.image.setImageBitmap(bitmap);
                }
                else if (bitmap != null) bitmap.recycle();
            });
        });
        holder.image.setOnClickListener(view -> listener.onPreview(page));
        holder.text.setOnClickListener(view -> listener.onEditText(page));
        holder.edit.setOnClickListener(view -> listener.onEditText(page));
        holder.up.setEnabled(position > 0);
        holder.down.setEnabled(position + 1 < items.size());
        holder.up.setOnClickListener(view -> listener.onMove(page, -1));
        holder.down.setOnClickListener(view -> listener.onMove(page, 1));
        holder.delete.setOnClickListener(view -> listener.onDelete(page));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        holder.image.setTag(null);
        holder.image.setImageDrawable(null);
        if (holder.bitmap != null && !holder.bitmap.isRecycled()) holder.bitmap.recycle();
        holder.bitmap = null;
        super.onViewRecycled(holder);
    }

    private static Bitmap decodeThumbnail(String path) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 320) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(path, options);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView image;
        final TextView number;
        final TextView text;
        final AppCompatButton edit;
        final AppCompatButton up;
        final AppCompatButton down;
        final AppCompatButton delete;
        Bitmap bitmap;

        Holder(View view) {
            super(view);
            image = view.findViewById(R.id.scan_document_page_image);
            number = view.findViewById(R.id.scan_document_page_number);
            text = view.findViewById(R.id.scan_document_page_text);
            edit = view.findViewById(R.id.scan_document_page_edit);
            up = view.findViewById(R.id.scan_document_page_up);
            down = view.findViewById(R.id.scan_document_page_down);
            delete = view.findViewById(R.id.scan_document_page_delete);
        }
    }
}
