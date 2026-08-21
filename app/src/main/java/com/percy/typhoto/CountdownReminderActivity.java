package com.percy.typhoto;

import android.Manifest;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.text.DateFormat;
import java.util.Calendar;
import java.util.Date;

public final class CountdownReminderActivity extends AppCompatActivity
        implements CountdownReminderAdapter.Listener {
    private static final int REQUEST_NOTIFICATIONS = 6201;
    private CountdownReminderDatabase database;
    private CountdownReminderAdapter adapter;
    private TextView emptyView;
    private TextView permissionStatus;
    private TextView permissionDetail;
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Runnable tickTask = new Runnable() {
        @Override
        public void run() {
            if (adapter != null) adapter.updateCountdowns();
            ticker.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_countdown_reminder);
        UiInsets.applySafeDrawing(findViewById(R.id.countdown_root));
        database = new CountdownReminderDatabase(this);
        CountdownReminderReceiver.ensureChannel(this);
        permissionStatus = findViewById(R.id.countdown_permission_status);
        permissionDetail = findViewById(R.id.countdown_permission_detail);
        emptyView = findViewById(R.id.countdown_empty);
        RecyclerView list = findViewById(R.id.countdown_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new CountdownReminderAdapter(this);
        list.setAdapter(adapter);
        findViewById(R.id.countdown_back).setOnClickListener(view -> finish());
        findViewById(R.id.countdown_add).setOnClickListener(view -> showEditor(null));
        findViewById(R.id.countdown_exact_settings)
                .setOnClickListener(view -> openExactAlarmSettings());
        findViewById(R.id.countdown_popup_settings)
                .setOnClickListener(view -> openPopupSettings());
        requestNotificationPermissionIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshList();
        refreshPermissionStatus();
        if (CountdownReminderScheduler.canScheduleExact(this)) {
            CountdownReminderScheduler.rescheduleAll(this);
        }
        ticker.removeCallbacks(tickTask);
        ticker.post(tickTask);
    }

    @Override
    protected void onPause() {
        ticker.removeCallbacks(tickTask);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ticker.removeCallbacks(tickTask);
        if (database != null) database.close();
        super.onDestroy();
    }

    @Override
    public void onEdit(@NonNull CountdownReminder reminder) {
        showEditor(reminder);
    }

    @Override
    public void onDelete(@NonNull CountdownReminder reminder) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.countdown_delete_title)
                .setMessage(R.string.countdown_delete_message)
                .setNegativeButton(R.string.countdown_cancel, null)
                .setPositiveButton(R.string.countdown_delete_confirm, (dialog, which) -> {
                    CountdownReminderScheduler.cancel(this, reminder.id);
                    database.delete(reminder.id);
                    NotificationManager manager = getSystemService(NotificationManager.class);
                    if (manager != null) {
                        manager.cancel(CountdownReminderReceiver.notificationId(reminder.id));
                    }
                    refreshList();
                })
                .show();
    }

    private void showEditor(@Nullable CountdownReminder existing) {
        View content = LayoutInflater.from(this)
                .inflate(R.layout.dialog_countdown_reminder, null, false);
        EditText title = content.findViewById(R.id.countdown_editor_title);
        EditText note = content.findViewById(R.id.countdown_editor_note);
        AppCompatButton dateButton = content.findViewById(R.id.countdown_editor_date);
        AppCompatButton timeButton = content.findViewById(R.id.countdown_editor_time);
        TextView summary = content.findViewById(R.id.countdown_editor_summary);
        Calendar selected = Calendar.getInstance();
        selected.setTimeInMillis(existing != null && existing.triggerAt > System.currentTimeMillis()
                ? existing.triggerAt : System.currentTimeMillis() + 5 * 60_000L);
        selected.set(Calendar.SECOND, 0);
        selected.set(Calendar.MILLISECOND, 0);
        if (existing != null) {
            title.setText(existing.title);
            note.setText(existing.note);
        }
        Runnable refresh = () -> {
            dateButton.setText(DateFormat.getDateInstance(DateFormat.MEDIUM)
                    .format(new Date(selected.getTimeInMillis())));
            timeButton.setText(DateFormat.getTimeInstance(DateFormat.SHORT)
                    .format(new Date(selected.getTimeInMillis())));
            summary.setText(getString(
                    R.string.countdown_time_format,
                    DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT)
                            .format(new Date(selected.getTimeInMillis()))));
        };
        refresh.run();
        dateButton.setOnClickListener(view -> new DatePickerDialog(
                this,
                (picker, year, month, day) -> {
                    selected.set(Calendar.YEAR, year);
                    selected.set(Calendar.MONTH, month);
                    selected.set(Calendar.DAY_OF_MONTH, day);
                    refresh.run();
                },
                selected.get(Calendar.YEAR),
                selected.get(Calendar.MONTH),
                selected.get(Calendar.DAY_OF_MONTH)).show());
        timeButton.setOnClickListener(view -> new TimePickerDialog(
                this,
                (picker, hour, minute) -> {
                    selected.set(Calendar.HOUR_OF_DAY, hour);
                    selected.set(Calendar.MINUTE, minute);
                    refresh.run();
                },
                selected.get(Calendar.HOUR_OF_DAY),
                selected.get(Calendar.MINUTE),
                true).show());

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(existing == null
                        ? R.string.countdown_editor_new : R.string.countdown_editor_edit)
                .setView(content)
                .setNegativeButton(R.string.countdown_cancel, null)
                .setPositiveButton(R.string.countdown_save, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    String reminderTitle = title.getText().toString().trim();
                    if (reminderTitle.isEmpty()) {
                        title.setError(getString(R.string.countdown_invalid_title));
                        return;
                    }
                    if (selected.getTimeInMillis() <= System.currentTimeMillis()) {
                        summary.setTextColor(ContextCompat.getColor(this, R.color.todo_overdue));
                        summary.setText(R.string.countdown_invalid_time);
                        return;
                    }
                    CountdownReminder reminder = existing == null
                            ? new CountdownReminder() : existing;
                    reminder.title = reminderTitle;
                    reminder.note = note.getText().toString().trim();
                    reminder.triggerAt = selected.getTimeInMillis();
                    reminder.active = true;
                    reminder.notifiedAt = 0;
                    reminder.id = database.save(reminder);
                    boolean exact = CountdownReminderScheduler.schedule(this, reminder);
                    dialog.dismiss();
                    refreshList();
                    if (exact) {
                        Toast.makeText(this, R.string.countdown_saved_exact, Toast.LENGTH_LONG)
                                .show();
                    } else {
                        Toast.makeText(this, R.string.countdown_saved_fallback, Toast.LENGTH_LONG)
                                .show();
                        showExactPermissionExplanation();
                    }
                }));
        dialog.show();
    }

    private void refreshList() {
        if (database == null || adapter == null) return;
        java.util.List<CountdownReminder> reminders = database.queryAll();
        adapter.submit(reminders);
        emptyView.setVisibility(reminders.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void refreshPermissionStatus() {
        boolean exact = CountdownReminderScheduler.canScheduleExact(this);
        boolean notifications = NotificationManagerCompat.from(this).areNotificationsEnabled();
        boolean fullScreen = canUseFullScreenIntent();
        boolean ready = exact && notifications && fullScreen;
        permissionStatus.setText(ready
                ? R.string.countdown_permission_ready
                : R.string.countdown_permission_attention);
        permissionStatus.setTextColor(ContextCompat.getColor(
                this, ready ? R.color.ty_primary : R.color.todo_overdue));
        permissionDetail.setText(exact
                ? R.string.countdown_permission_detail_ready
                : R.string.countdown_permission_detail_fallback);
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
    }

    private void showExactPermissionExplanation() {
        if (CountdownReminderScheduler.canScheduleExact(this)) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.countdown_exact_settings)
                .setMessage(R.string.countdown_exact_permission_explanation)
                .setNegativeButton(R.string.countdown_cancel, null)
                .setPositiveButton(
                        R.string.countdown_go_settings,
                        (dialog, which) -> openExactAlarmSettings())
                .show();
    }

    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Toast.makeText(this, R.string.countdown_permission_ready, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
        intent.setData(Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException error) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:" + getPackageName())));
        }
    }

    private void openPopupSettings() {
        CountdownReminderReceiver.ensureChannel(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                && !canUseFullScreenIntent()) {
            Intent fullScreen = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                    .setData(Uri.parse("package:" + getPackageName()));
            try {
                startActivity(fullScreen);
                return;
            } catch (ActivityNotFoundException ignored) {
                // Fall through to notification channel settings.
            }
        }
        Intent channel = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, CountdownReminderReceiver.CHANNEL_ID);
        try {
            startActivity(channel);
        } catch (ActivityNotFoundException error) {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
    }

    private boolean canUseFullScreenIntent() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true;
        NotificationManager manager = getSystemService(NotificationManager.class);
        return manager != null && manager.canUseFullScreenIntent();
    }
}
