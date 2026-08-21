package com.percy.typhoto;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.annotation.NonNull;

public final class CountdownReminderScheduler {
    public static final String EXTRA_REMINDER_ID = "countdown_reminder_id";
    private static final String ACTION_REMINDER =
            "com.percy.typhoto.COUNTDOWN_REMINDER";

    private CountdownReminderScheduler() {
    }

    public static boolean schedule(
            @NonNull Context context,
            @NonNull CountdownReminder reminder) {
        cancel(context, reminder.id);
        if (!reminder.active || reminder.triggerAt <= System.currentTimeMillis()) return false;
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return false;
        PendingIntent operation = reminderIntent(context, reminder.id);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()) {
            manager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, reminder.triggerAt, operation);
            return true;
        }
        manager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, reminder.triggerAt, operation);
        return false;
    }

    public static boolean canScheduleExact(@NonNull Context context) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        return manager != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || manager.canScheduleExactAlarms());
    }

    public static void cancel(@NonNull Context context, long reminderId) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager != null) manager.cancel(reminderIntent(context, reminderId));
    }

    public static void rescheduleAll(@NonNull Context context) {
        long now = System.currentTimeMillis();
        try (CountdownReminderDatabase database = new CountdownReminderDatabase(context)) {
            for (CountdownReminder reminder : database.queryPending(now)) {
                schedule(context, reminder);
            }
        }
    }

    @NonNull
    private static PendingIntent reminderIntent(@NonNull Context context, long reminderId) {
        Intent intent = new Intent(context, CountdownReminderReceiver.class);
        intent.setAction(ACTION_REMINDER);
        intent.putExtra(EXTRA_REMINDER_ID, reminderId);
        return PendingIntent.getBroadcast(
                context,
                requestCode(reminderId),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static int requestCode(long id) {
        return 1_500_000_000 + Math.abs((int) (id % 500_000_000));
    }
}
