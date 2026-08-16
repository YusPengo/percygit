package com.percy.typhoto;

import android.Manifest;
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

public final class TodoReminderReceiver extends BroadcastReceiver {
    private static final String CHANNEL_ID = "ty_todo_reminders";

    @Override
    public void onReceive(Context context, Intent intent) {
        long todoId = intent.getLongExtra(TodoDetailActivity.EXTRA_TODO_ID, 0);
        if (todoId <= 0) return;
        TodoItem item;
        try (TodoDatabase database = new TodoDatabase(context)) {
            item = database.getTodo(todoId);
        }
        if (item == null || item.completed) return;
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        createChannel(context);
        Intent detail = new Intent(context, TodoDetailActivity.class);
        detail.putExtra(TodoDetailActivity.EXTRA_TODO_ID, item.id);
        detail.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                context,
                (int) (item.id ^ (item.id >>> 32)),
                detail,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String message = item.dueAt > 0
                ? "截止：" + TodoTimeUtils.formatDue(item.dueAt, item.hasTime)
                : "待办提醒";
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_home_todo)
                .setContentTitle(item.title)
                .setContentText(message)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(
                        item.description.isEmpty() ? message : item.description + "\n" + message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .setCategory(NotificationCompat.CATEGORY_REMINDER);
        NotificationManagerCompat.from(context).notify(notificationId(item.id), builder.build());
    }

    private static int notificationId(long id) {
        return 50_000 + Math.abs((int) (id % 1_000_000));
    }

    private static void createChannel(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.todo_notification_channel),
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(context.getString(R.string.todo_notification_channel_description));
        manager.createNotificationChannel(channel);
    }
}
