package com.percy.typhoto;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

public final class CountdownReminderReceiver extends BroadcastReceiver {
    public static final String CHANNEL_ID = "ty_countdown_reminders";

    @Override
    public void onReceive(Context context, Intent intent) {
        long reminderId = intent == null ? 0
                : intent.getLongExtra(CountdownReminderScheduler.EXTRA_REMINDER_ID, 0);
        if (reminderId <= 0) return;
        CountdownReminder reminder;
        try (CountdownReminderDatabase database = new CountdownReminderDatabase(context)) {
            reminder = database.get(reminderId);
        }
        if (reminder == null || !reminder.active) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        ensureChannel(context);
        Intent alertIntent = new Intent(context, CountdownAlertActivity.class);
        alertIntent.putExtra(CountdownReminderScheduler.EXTRA_REMINDER_ID, reminder.id);
        alertIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent fullScreenIntent = PendingIntent.getActivity(
                context,
                notificationId(reminder.id),
                alertIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String note = reminder.note.isEmpty()
                ? context.getString(R.string.countdown_notification_due)
                : reminder.note;
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_home_countdown_reminder)
                .setContentTitle(reminder.title)
                .setContentText(note)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(note))
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setContentIntent(fullScreenIntent)
                .setFullScreenIntent(fullScreenIntent, true)
                .setAutoCancel(false)
                .setOngoing(true)
                .build();
        NotificationManagerCompat.from(context).notify(notificationId(reminder.id), notification);
        try (CountdownReminderDatabase database = new CountdownReminderDatabase(context)) {
            database.markTriggered(reminder.id, System.currentTimeMillis());
        }
    }

    public static void ensureChannel(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.countdown_notification_channel),
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(
                context.getString(R.string.countdown_notification_channel_description));
        channel.enableVibration(true);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(channel);
    }

    public static int notificationId(long reminderId) {
        return 1_700_000_000 + Math.abs((int) (reminderId % 400_000_000));
    }
}
