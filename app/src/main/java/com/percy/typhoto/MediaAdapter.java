package com.percy.typhoto;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MediaAdapter extends RecyclerView.Adapter<MediaAdapter.MediaHolder> {
    public interface OnMediaClickListener {
        void onMediaClick(MediaEntry item);
    }

    public interface OnMediaNameHoldListener {
        void onMediaNameHeld(MediaEntry item);
    }

    private final Context context;
    private final OnMediaClickListener listener;
    private final OnMediaNameHoldListener nameHoldListener;
    private final List<MediaEntry> items = new ArrayList<>();
    private final ExecutorService thumbnailExecutor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> thumbnailCache;
    private boolean released;

    public MediaAdapter(
            Context context,
            OnMediaClickListener listener,
            OnMediaNameHoldListener nameHoldListener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.nameHoldListener = nameHoldListener;
        int cacheKb = Math.min(
                16 * 1024,
                Math.max(2 * 1024,
                        (int) (Runtime.getRuntime().maxMemory() / 1024L / 10L)));
        thumbnailCache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(@NonNull String key, @NonNull Bitmap value) {
                return Math.max(1, value.getAllocationByteCount() / 1024);
            }
        };
    }

    public void submitList(List<MediaEntry> media) {
        int oldSize = items.size();
        items.clear();
        if (oldSize > 0) {
            notifyItemRangeRemoved(0, oldSize);
        }
        items.addAll(media);
        if (!media.isEmpty()) {
            notifyItemRangeInserted(0, media.size());
        }
    }

    @NonNull
    @Override
    public MediaHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_media, parent, false);
        return new MediaHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull MediaHolder holder, int position) {
        MediaEntry item = items.get(position);
        Context itemContext = holder.itemView.getContext();
        boolean video = item.getKind() == MediaEntry.Kind.VIDEO;

        String pattern = DateFormat.getBestDateTimePattern(
                Locale.getDefault(), "yyyyMMddHHmmss");
        String formatted = new SimpleDateFormat(pattern, Locale.getDefault())
                .format(new Date(item.getCapturedAtMillis()));
        holder.name.setText(item.getDisplayName());
        holder.time.setText(itemContext.getString(R.string.media_captured_at, formatted));
        holder.type.setText(video
                ? R.string.media_type_video
                : R.string.media_type_photo);
        holder.duration.setVisibility(video ? View.VISIBLE : View.GONE);
        if (video) {
            holder.duration.setText(formatDuration(item.getDurationMs()));
        }
        holder.itemView.setContentDescription(itemContext.getString(
                R.string.accessibility_media_item,
                video
                        ? itemContext.getString(R.string.media_type_video)
                        : itemContext.getString(R.string.media_type_photo),
                item.getDisplayName()));
        holder.itemView.setOnClickListener(view -> listener.onMediaClick(item));
        bindNameHold(holder, item);

        String key = item.getUri().toString();
        holder.thumbnail.setTag(key);
        holder.thumbnail.setImageDrawable(null);
        Bitmap cached = thumbnailCache.get(key);
        if (cached != null) {
            holder.thumbnail.setImageBitmap(cached);
            return;
        }

        int size = Math.max(360, holder.thumbnail.getWidth());
        thumbnailExecutor.execute(() -> {
            if (released || Thread.currentThread().isInterrupted()) {
                return;
            }
            Bitmap thumbnail = PhotoRepository.loadThumbnail(
                    context, item.getUri(), size);
            if (thumbnail == null || released) {
                return;
            }
            thumbnailCache.put(key, thumbnail);
            mainHandler.post(() -> {
                if (released) {
                    return;
                }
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

    @Override
    @SuppressLint("ClickableViewAccessibility")
    public void onViewRecycled(@NonNull MediaHolder holder) {
        holder.cancelNameHold(mainHandler);
        holder.thumbnail.setTag(null);
        holder.thumbnail.setImageDrawable(null);
        holder.itemView.setOnClickListener(null);
        holder.name.setOnClickListener(null);
        holder.name.setOnTouchListener(null);
        super.onViewRecycled(holder);
    }

    public void release() {
        released = true;
        thumbnailExecutor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        thumbnailCache.evictAll();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void bindNameHold(MediaHolder holder, MediaEntry item) {
        holder.cancelNameHold(mainHandler);
        holder.boundNameUri = item.getOriginalUri().toString();
        holder.name.setContentDescription(holder.name.getContext().getString(
                R.string.media_name_hold_description,
                item.getDisplayName()));
        holder.name.setOnClickListener(view -> listener.onMediaClick(item));
        int touchSlop = ViewConfiguration.get(holder.name.getContext())
                .getScaledTouchSlop();
        holder.name.setOnTouchListener((target, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    holder.cancelNameHold(mainHandler);
                    holder.nameDownX = event.getRawX();
                    holder.nameDownY = event.getRawY();
                    holder.nameHoldTriggered = false;
                    holder.nameHoldMoved = false;
                    target.setPressed(true);
                    String expectedUri = item.getOriginalUri().toString();
                    holder.nameHoldRunnable = () -> {
                        if (!released
                                && target.isAttachedToWindow()
                                && expectedUri.equals(holder.boundNameUri)) {
                            holder.nameHoldTriggered = true;
                            target.setPressed(false);
                            nameHoldListener.onMediaNameHeld(item);
                        }
                        holder.nameHoldRunnable = null;
                    };
                    mainHandler.postDelayed(holder.nameHoldRunnable, 2_000L);
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    holder.nameHoldMoved = true;
                    target.setPressed(false);
                    holder.cancelNameHold(mainHandler);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (event.getPointerCount() > 1
                            || Math.abs(event.getRawX() - holder.nameDownX) > touchSlop
                            || Math.abs(event.getRawY() - holder.nameDownY) > touchSlop) {
                        holder.nameHoldMoved = true;
                        target.setPressed(false);
                        holder.cancelNameHold(mainHandler);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    holder.cancelNameHold(mainHandler);
                    target.setPressed(false);
                    if (!holder.nameHoldTriggered && !holder.nameHoldMoved) {
                        target.performClick();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    holder.cancelNameHold(mainHandler);
                    target.setPressed(false);
                    return true;
                default:
                    return true;
            }
        });
    }

    @NonNull
    private static String formatDuration(long durationMs) {
        long totalSeconds = Math.max(0L, durationMs) / 1_000L;
        long hours = totalSeconds / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return String.format(Locale.getDefault(), "%d:%02d:%02d",
                    hours, minutes, seconds);
        }
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds);
    }

    static final class MediaHolder extends RecyclerView.ViewHolder {
        private final ImageView thumbnail;
        private final TextView type;
        private final TextView duration;
        private final TextView name;
        private final TextView time;
        private Runnable nameHoldRunnable;
        private String boundNameUri;
        private float nameDownX;
        private float nameDownY;
        private boolean nameHoldTriggered;
        private boolean nameHoldMoved;

        private MediaHolder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.media_thumbnail);
            type = itemView.findViewById(R.id.media_type);
            duration = itemView.findViewById(R.id.media_duration);
            name = itemView.findViewById(R.id.media_name);
            time = itemView.findViewById(R.id.media_time);
        }

        private void cancelNameHold(Handler handler) {
            if (nameHoldRunnable != null) {
                handler.removeCallbacks(nameHoldRunnable);
                nameHoldRunnable = null;
            }
        }
    }
}
