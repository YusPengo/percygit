package com.percy.typhoto;

import android.app.NotificationManager;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.text.DateFormat;
import java.util.Date;

public final class CountdownAlertActivity extends AppCompatActivity {
    private long reminderId;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_countdown_alert);
        UiInsets.applySafeDrawing(findViewById(R.id.countdown_alert_root));
        reminderId = getIntent().getLongExtra(
                CountdownReminderScheduler.EXTRA_REMINDER_ID, 0);
        CountdownReminder reminder;
        try (CountdownReminderDatabase database = new CountdownReminderDatabase(this)) {
            reminder = database.get(reminderId);
        }
        if (reminder == null) {
            finish();
            return;
        }
        ((TextView) findViewById(R.id.countdown_alert_title)).setText(reminder.title);
        ((TextView) findViewById(R.id.countdown_alert_time)).setText(
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(new Date(reminder.triggerAt)));
        TextView note = findViewById(R.id.countdown_alert_note);
        note.setText(reminder.note.isEmpty()
                ? getString(R.string.countdown_notification_due)
                : reminder.note);
        findViewById(R.id.countdown_alert_acknowledge).setOnClickListener(view -> dismissAlert());
    }

    private void dismissAlert() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null && reminderId > 0) {
            manager.cancel(CountdownReminderReceiver.notificationId(reminderId));
        }
        finish();
    }
}
