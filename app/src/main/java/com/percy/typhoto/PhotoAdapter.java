package com.percy.typhoto;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PhotoAdapter extends RecyclerView.Adapter<PhotoAdapter.PhotoHolder> {
    public interface OnPhotoClickListener {
        void onPhotoClick(PhotoItem item);
    }

    private final Context context;
    private final OnPhotoClickListener listener;
    private final List<PhotoItem> items = new ArrayList<>();
    private final ExecutorService thumbnailExecutor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> thumbnailCache;

    public PhotoAdapter(Context context, OnPhotoClickListener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        int cacheKb = Math.min(12 * 1024, (int) (Runtime.getRuntime().maxMemory() / 1024 / 10));
        thumbnailCache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(@NonNull String key, @NonNull Bitmap value) {
                return value.getAllocationByteCount() / 1024;
            }
        };
    }

    public void submitList(List<PhotoItem> photos) {
        int oldSize = items.size();
        items.clear();
        if (oldSize > 0) {
            notifyItemRangeRemoved(0, oldSize);
        }
        items.addAll(photos);
        if (!photos.isEmpty()) {
            notifyItemRangeInserted(0, photos.size());
        }
    }

    @NonNull
    @Override
    public PhotoHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_photo, parent, false);
        return new PhotoHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull PhotoHolder holder, int position) {
        PhotoItem item = items.get(position);
        String time = DateFormat.getBestDateTimePattern(
                java.util.Locale.getDefault(), "yyyyMMddHHmmss");
        String formatted = new java.text.SimpleDateFormat(
                time, java.util.Locale.getDefault()).format(new Date(item.getCapturedAtMillis()));
        holder.time.setText(holder.itemView.getContext().getString(R.string.captured_at, formatted));
        holder.itemView.setContentDescription(holder.itemView.getContext().getString(
                R.string.accessibility_photo, item.getDisplayName()));
        holder.itemView.setOnClickListener(view -> listener.onPhotoClick(item));

        String key = item.getUri().toString();
        holder.thumbnail.setTag(key);
        holder.thumbnail.setImageDrawable(null);
        Bitmap cached = thumbnailCache.get(key);
        if (cached != null) {
            holder.thumbnail.setImageBitmap(cached);
            return;
        }

        int size = Math.max(320, holder.thumbnail.getWidth());
        thumbnailExecutor.execute(() -> {
            Bitmap thumbnail = PhotoRepository.loadThumbnail(context, item.getUri(), size);
            if (thumbnail == null) {
                return;
            }
            thumbnailCache.put(key, thumbnail);
            mainHandler.post(() -> {
                Object currentTag = holder.thumbnail.getTag();
                if (key.equals(currentTag)) {
                    holder.thumbnail.setImageBitmap(thumbnail);
                }
            });
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public void release() {
        thumbnailExecutor.shutdownNow();
    }

    static final class PhotoHolder extends RecyclerView.ViewHolder {
        private final ImageView thumbnail;
        private final TextView time;

        private PhotoHolder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.photo_thumbnail);
            time = itemView.findViewById(R.id.photo_time);
        }
    }
}
