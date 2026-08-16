package com.percy.typhoto;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public final class CountdownReminderAdapter
        extends RecyclerView.Adapter<CountdownReminderAdapter.Holder> {
    public interface Listener {
        void onEdit(@NonNull CountdownReminder reminder);
        void onDelete(@NonNull CountdownReminder reminder);
    }

    private final Listener listener;
    private final List<CountdownReminder> reminders = new ArrayList<>();

    public CountdownReminderAdapter(@NonNull Listener listener) {
        this.listener = listener;
    }

    public void submit(@NonNull List<CountdownReminder> values) {
        reminders.clear();
        reminders.addAll(values);
        notifyDataSetChanged();
    }

    public void updateCountdowns() {
        if (!reminders.isEmpty()) notifyItemRangeChanged(0, reminders.size(), "tick");
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_countdown_reminder, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        holder.bind(reminders.get(position), listener);
    }

    @Override
    public void onBindViewHolder(
            @NonNull Holder holder,
            int position,
            @NonNull List<Object> payloads) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads);
        } else {
            holder.bindStatus(reminders.get(position));
        }
    }

    @Override
    public int getItemCount() {
        return reminders.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        private final TextView title;
        private final TextView remaining;
        private final TextView time;
        private final TextView note;

        Holder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.countdown_item_title);
            remaining = itemView.findViewById(R.id.countdown_item_remaining);
            time = itemView.findViewById(R.id.countdown_item_time);
            note = itemView.findViewById(R.id.countdown_item_note);
        }

        void bind(@NonNull CountdownReminder reminder, @NonNull Listener listener) {
            title.setText(reminder.title);
            time.setText(itemView.getContext().getString(
                    R.string.countdown_time_format,
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                            .format(new Date(reminder.triggerAt))));
            note.setText(reminder.note);
            note.setVisibility(reminder.note.isEmpty() ? View.GONE : View.VISIBLE);
            bindStatus(reminder);
            itemView.setOnClickListener(view -> listener.onEdit(reminder));
            itemView.findViewById(R.id.countdown_item_edit)
                    .setOnClickListener(view -> listener.onEdit(reminder));
            itemView.findViewById(R.id.countdown_item_delete)
                    .setOnClickListener(view -> listener.onDelete(reminder));
        }

        void bindStatus(@NonNull CountdownReminder reminder) {
            Context context = itemView.getContext();
            long now = System.currentTimeMillis();
            int color;
            String label;
            if (reminder.active && reminder.triggerAt > now) {
                label = context.getString(
                        R.string.countdown_status_upcoming,
                        formatRemaining(context, reminder.triggerAt - now));
                color = R.color.ty_primary;
            } else if (reminder.notifiedAt > 0) {
                label = context.getString(R.string.countdown_status_finished);
                color = R.color.ty_text_secondary;
            } else {
                label = context.getString(R.string.countdown_status_due);
                color = R.color.todo_overdue;
            }
            remaining.setText(label);
            remaining.setTextColor(ContextCompat.getColor(context, color));
        }

        @NonNull
        private static String formatRemaining(@NonNull Context context, long millis) {
            long totalSeconds = Math.max(0, millis / 1000);
            long days = totalSeconds / 86_400;
            long hours = (totalSeconds % 86_400) / 3_600;
            long minutes = (totalSeconds % 3_600) / 60;
            long seconds = totalSeconds % 60;
            if (days > 0) {
                return context.getString(
                        R.string.countdown_day_hour_minute, days, hours, minutes);
            }
            if (hours > 0) {
                return context.getString(
                        R.string.countdown_hour_minute_second, hours, minutes, seconds);
            }
            return context.getString(R.string.countdown_minute_second, minutes, seconds);
        }
    }
}
