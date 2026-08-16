package com.percy.typhoto;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.DatePicker;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import java.util.Calendar;
import java.util.Locale;

public final class TodoScheduleDialog {
    public interface Listener {
        void onScheduleApplied(@NonNull ScheduleValue value);
    }

    public static final class ScheduleValue {
        public long dueAt;
        public boolean hasTime;
        public long reminderAt;
        public String repeatRule = TodoTimeUtils.REPEAT_NONE;
        public long repeatUntil;
    }

    private TodoScheduleDialog() {
    }

    public static void show(
            @NonNull Context context,
            long dueAt,
            boolean hasTime,
            long reminderAt,
            @NonNull String repeatRule,
            long repeatUntil,
            @NonNull Listener listener) {
        Calendar initial = Calendar.getInstance(Locale.CHINA);
        initial.setTimeInMillis(dueAt > 0 ? dueAt : System.currentTimeMillis());
        int[] selectedTime = {initial.get(Calendar.HOUR_OF_DAY), initial.get(Calendar.MINUTE)};
        long[] selectedRepeatUntil = {repeatUntil};

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(context, 16);
        root.setPadding(padding, 0, padding, 0);

        TextView heading = new TextView(context);
        heading.setText(R.string.todo_schedule_title);
        heading.setTextSize(20);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setPadding(0, dp(context, 8), 0, dp(context, 6));
        root.addView(heading);

        DatePicker picker = new DatePicker(context);
        picker.init(
                initial.get(Calendar.YEAR),
                initial.get(Calendar.MONTH),
                initial.get(Calendar.DAY_OF_MONTH),
                null);
        root.addView(picker, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        CheckBox timeEnabled = new CheckBox(context);
        timeEnabled.setText(R.string.todo_schedule_specific_time);
        timeEnabled.setChecked(hasTime);
        root.addView(timeEnabled);

        Button timeButton = new Button(context);
        timeButton.setAllCaps(false);
        updateTimeButton(timeButton, selectedTime[0], selectedTime[1]);
        timeButton.setEnabled(hasTime);
        timeEnabled.setOnCheckedChangeListener(
                (button, checked) -> timeButton.setEnabled(checked));
        timeButton.setOnClickListener(view -> new TimePickerDialog(
                context,
                (dialog, hour, minute) -> {
                    selectedTime[0] = hour;
                    selectedTime[1] = minute;
                    updateTimeButton(timeButton, hour, minute);
                },
                selectedTime[0],
                selectedTime[1],
                true).show());
        root.addView(timeButton);

        TextView reminderLabel = label(context, R.string.todo_reminder);
        root.addView(reminderLabel);
        Spinner reminderSpinner = spinner(
                context,
                new String[]{"不提醒", "到期时", "提前10分钟", "提前30分钟", "提前1小时", "提前1天"});
        reminderSpinner.setSelection(reminderSelection(dueAt, reminderAt));
        root.addView(reminderSpinner);

        TextView repeatLabel = label(context, R.string.todo_repeat);
        root.addView(repeatLabel);
        Spinner repeatSpinner = spinner(
                context, new String[]{"不重复", "每天", "每周", "每月", "每年"});
        repeatSpinner.setSelection(repeatSelection(repeatRule));
        root.addView(repeatSpinner);

        Button repeatUntilButton = new Button(context);
        repeatUntilButton.setAllCaps(false);
        updateRepeatUntilButton(repeatUntilButton, selectedRepeatUntil[0]);
        repeatUntilButton.setOnClickListener(view -> {
            Calendar date = Calendar.getInstance(Locale.CHINA);
            date.setTimeInMillis(selectedRepeatUntil[0] > 0
                    ? selectedRepeatUntil[0] : initial.getTimeInMillis());
            new DatePickerDialog(
                    context,
                    (dialog, year, month, day) -> {
                        Calendar selected = Calendar.getInstance(Locale.CHINA);
                        selected.set(year, month, day, 23, 59, 59);
                        selected.set(Calendar.MILLISECOND, 999);
                        selectedRepeatUntil[0] = selected.getTimeInMillis();
                        updateRepeatUntilButton(repeatUntilButton, selectedRepeatUntil[0]);
                    },
                    date.get(Calendar.YEAR), date.get(Calendar.MONTH),
                    date.get(Calendar.DAY_OF_MONTH)).show();
        });
        repeatUntilButton.setOnLongClickListener(view -> {
            selectedRepeatUntil[0] = 0;
            updateRepeatUntilButton(repeatUntilButton, 0);
            return true;
        });
        root.addView(repeatUntilButton);

        AlertDialog dialog = new AlertDialog.Builder(context)
                .setView(root)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.todo_clear_date, null)
                .setPositiveButton(R.string.save, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
                listener.onScheduleApplied(new ScheduleValue());
                dialog.dismiss();
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                Calendar selected = Calendar.getInstance(Locale.CHINA);
                selected.set(
                        picker.getYear(), picker.getMonth(), picker.getDayOfMonth(),
                        timeEnabled.isChecked() ? selectedTime[0] : 0,
                        timeEnabled.isChecked() ? selectedTime[1] : 0,
                        0);
                selected.set(Calendar.MILLISECOND, 0);
                ScheduleValue value = new ScheduleValue();
                value.dueAt = selected.getTimeInMillis();
                value.hasTime = timeEnabled.isChecked();
                value.reminderAt = reminderAt(
                        value.dueAt, reminderSpinner.getSelectedItemPosition());
                value.repeatRule = repeatRule(repeatSpinner.getSelectedItemPosition());
                value.repeatUntil = TodoTimeUtils.REPEAT_NONE.equals(value.repeatRule)
                        ? 0 : selectedRepeatUntil[0];
                listener.onScheduleApplied(value);
                dialog.dismiss();
            });
        });
        dialog.show();
    }

    private static TextView label(Context context, int resource) {
        TextView text = new TextView(context);
        text.setText(resource);
        text.setTextSize(14);
        text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        text.setPadding(0, dp(context, 8), 0, 0);
        return text;
    }

    private static Spinner spinner(Context context, String[] values) {
        Spinner spinner = new Spinner(context);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                context, android.R.layout.simple_spinner_dropdown_item, values);
        spinner.setAdapter(adapter);
        return spinner;
    }

    private static int reminderSelection(long dueAt, long reminderAt) {
        if (dueAt <= 0 || reminderAt <= 0) return 0;
        long difference = dueAt - reminderAt;
        if (difference <= 60_000L) return 1;
        if (difference <= 10 * 60_000L) return 2;
        if (difference <= 30 * 60_000L) return 3;
        if (difference <= 60 * 60_000L) return 4;
        return 5;
    }

    private static long reminderAt(long dueAt, int selection) {
        switch (selection) {
            case 1: return dueAt;
            case 2: return dueAt - 10 * 60_000L;
            case 3: return dueAt - 30 * 60_000L;
            case 4: return dueAt - 60 * 60_000L;
            case 5: return dueAt - 24 * 60 * 60_000L;
            default: return 0;
        }
    }

    private static int repeatSelection(String rule) {
        if (TodoTimeUtils.REPEAT_DAILY.equals(rule)) return 1;
        if (TodoTimeUtils.REPEAT_WEEKLY.equals(rule)) return 2;
        if (TodoTimeUtils.REPEAT_MONTHLY.equals(rule)) return 3;
        if (TodoTimeUtils.REPEAT_YEARLY.equals(rule)) return 4;
        return 0;
    }

    private static String repeatRule(int selection) {
        switch (selection) {
            case 1: return TodoTimeUtils.REPEAT_DAILY;
            case 2: return TodoTimeUtils.REPEAT_WEEKLY;
            case 3: return TodoTimeUtils.REPEAT_MONTHLY;
            case 4: return TodoTimeUtils.REPEAT_YEARLY;
            default: return TodoTimeUtils.REPEAT_NONE;
        }
    }

    private static void updateTimeButton(Button button, int hour, int minute) {
        button.setText(String.format(Locale.CHINA, "时间　%02d:%02d", hour, minute));
    }

    private static void updateRepeatUntilButton(Button button, long time) {
        button.setText(time <= 0
                ? "结束重复　永不结束（长按清除）"
                : "结束重复　" + TodoTimeUtils.formatDue(time, false) + "（长按清除）");
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
