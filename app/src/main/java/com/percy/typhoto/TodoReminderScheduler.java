package com.percy.typhoto;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;

public final class TodoReminderScheduler {
    private TodoReminderScheduler() {
    }

    public static void schedule(@NonNull Context context, @NonNull TodoItem item) {
        cancel(context, item.id);
        if (item.completed || item.reminderAt <= System.currentTimeMillis()) return;
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        manager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                item.reminderAt,
                reminderIntent(context, item.id));
    }

    public static void cancel(@NonNull Context context, long todoId) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager != null) manager.cancel(reminderIntent(context, todoId));
    }

    public static void rescheduleAll(@NonNull Context context) {
        try (TodoDatabase database = new TodoDatabase(context)) {
            for (TodoItem item : database.queryPendingReminders()) schedule(context, item);
        }
    }

    private static PendingIntent reminderIntent(@NonNull Context context, long todoId) {
        Intent intent = new Intent(context, TodoReminderReceiver.class);
        intent.setAction("com.percy.typhoto.TODO_REMINDER");
        intent.putExtra(TodoDetailActivity.EXTRA_TODO_ID, todoId);
        return PendingIntent.getBroadcast(
                context,
                (int) (todoId ^ (todoId >>> 32)),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
