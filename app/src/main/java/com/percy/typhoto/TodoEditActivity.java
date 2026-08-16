package com.percy.typhoto;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

public final class TodoEditActivity extends AppCompatActivity {
    public static final String EXTRA_TODO_ID = "todo_id";
    public static final String EXTRA_INITIAL_DUE = "initial_due";

    private TodoDatabase database;
    private TodoItem item;
    private EditText title;
    private EditText description;
    private EditText tag;
    private AppCompatButton schedule;
    private CheckBox important;
    private CheckBox urgent;
    private CheckBox flagged;
    private TextView quadrant;
    private LinearLayout subtaskContainer;
    private LinearLayout attachmentContainer;
    private final List<SubtaskEditor> subtaskEditors = new ArrayList<>();
    private final ActivityResultLauncher<String[]> attachmentPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::addAttachment);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_todo_edit);
        UiInsets.applySafeDrawing(findViewById(R.id.todo_edit_root));
        database = new TodoDatabase(this);
        bindViews();
        long id = getIntent().getLongExtra(EXTRA_TODO_ID, 0);
        item = id > 0 ? database.getTodo(id) : new TodoItem();
        if (item == null) {
            finish();
            return;
        }
        if (item.id <= 0) {
            long initialDue = getIntent().getLongExtra(EXTRA_INITIAL_DUE, 0);
            if (initialDue > 0) item.dueAt = TodoTimeUtils.startOfDay(initialDue);
        }
        populate();
        configureActions();
    }

    private void bindViews() {
        title = findViewById(R.id.todo_edit_title_input);
        description = findViewById(R.id.todo_edit_description);
        tag = findViewById(R.id.todo_edit_tag);
        schedule = findViewById(R.id.todo_edit_schedule);
        important = findViewById(R.id.todo_edit_important);
        urgent = findViewById(R.id.todo_edit_urgent);
        flagged = findViewById(R.id.todo_edit_flagged);
        quadrant = findViewById(R.id.todo_edit_quadrant);
        subtaskContainer = findViewById(R.id.todo_edit_subtasks);
        attachmentContainer = findViewById(R.id.todo_edit_attachments);
    }

    private void populate() {
        ((TextView) findViewById(R.id.todo_edit_heading)).setText(item.id > 0
                ? R.string.todo_edit_title : R.string.todo_edit_new_title);
        title.setText(item.title);
        description.setText(item.description);
        tag.setText(item.tag);
        important.setChecked(item.important);
        urgent.setChecked(item.urgent);
        flagged.setChecked(item.flagged);
        for (TodoSubtask subtask : item.subtasks) addSubtaskEditor(subtask);
        refreshAttachments();
        updateScheduleText();
        updateQuadrant();
        findViewById(R.id.todo_edit_delete).setVisibility(item.id > 0 ? View.VISIBLE : View.GONE);
    }

    private void configureActions() {
        findViewById(R.id.todo_edit_back).setOnClickListener(view -> finish());
        findViewById(R.id.todo_edit_save_top).setOnClickListener(view -> save());
        findViewById(R.id.todo_edit_add_subtask).setOnClickListener(view -> promptSubtask());
        findViewById(R.id.todo_edit_add_attachment).setOnClickListener(
                view -> attachmentPicker.launch(new String[]{"*/*"}));
        schedule.setOnClickListener(view -> TodoScheduleDialog.show(
                this, item.dueAt, item.hasTime, item.reminderAt,
                item.repeatRule, item.repeatUntil, value -> {
                    item.dueAt = value.dueAt;
                    item.hasTime = value.hasTime;
                    item.reminderAt = value.reminderAt;
                    item.repeatRule = value.repeatRule;
                    item.repeatUntil = value.repeatUntil;
                    updateScheduleText();
                }));
        important.setOnCheckedChangeListener((button, checked) -> updateQuadrant());
        urgent.setOnCheckedChangeListener((button, checked) -> updateQuadrant());
        findViewById(R.id.todo_edit_delete).setOnClickListener(view -> confirmDelete());
    }

    private void updateScheduleText() {
        if (item.dueAt <= 0) {
            schedule.setText(R.string.todo_schedule_none);
            return;
        }
        String reminder = item.reminderAt > 0
                ? TodoTimeUtils.formatDue(item.reminderAt, true) : getString(R.string.todo_reminder_none);
        schedule.setText(getString(R.string.todo_schedule_summary,
                TodoTimeUtils.formatDue(item.dueAt, item.hasTime), reminder,
                TodoTimeUtils.repeatLabel(item.repeatRule)));
    }

    private void updateQuadrant() {
        quadrant.setText(getString(R.string.todo_quadrant_summary,
                TodoTimeUtils.quadrantName(important.isChecked(), urgent.isChecked())));
    }

    private void promptSubtask() {
        EditText input = new EditText(this);
        input.setHint(R.string.todo_subtask_hint);
        input.setSingleLine(true);
        int padding = dp(20);
        input.setPadding(padding, 0, padding, 0);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.todo_subtask_title)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.add, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty()) return;
                    TodoSubtask subtask = new TodoSubtask();
                    subtask.title = value;
                    addSubtaskEditor(subtask);
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private void addSubtaskEditor(TodoSubtask subtask) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        CheckBox check = new CheckBox(this);
        check.setChecked(subtask.completed);
        row.addView(check, new LinearLayout.LayoutParams(dp(44), dp(48)));
        EditText input = new EditText(this);
        input.setText(subtask.title);
        input.setSingleLine(true);
        input.setTextSize(15);
        row.addView(input, new LinearLayout.LayoutParams(0, dp(50), 1));
        AppCompatButton remove = new AppCompatButton(this);
        remove.setText("×");
        remove.setTextSize(20);
        remove.setMinWidth(0);
        remove.setMinHeight(0);
        row.addView(remove, new LinearLayout.LayoutParams(dp(48), dp(44)));
        SubtaskEditor editor = new SubtaskEditor(subtask, row, check, input);
        subtaskEditors.add(editor);
        subtaskContainer.addView(row);
        remove.setOnClickListener(view -> {
            subtaskEditors.remove(editor);
            subtaskContainer.removeView(row);
        });
    }

    private void addAttachment(Uri uri) {
        if (uri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // 部分文档提供方不支持持久授权，当前会话仍可读取。
        }
        TodoAttachment attachment = new TodoAttachment();
        attachment.uri = uri.toString();
        attachment.name = queryDisplayName(uri);
        String mime = getContentResolver().getType(uri);
        attachment.mimeType = mime == null ? "application/octet-stream" : mime;
        attachment.createdAt = System.currentTimeMillis();
        item.attachments.add(attachment);
        refreshAttachments();
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) return name;
            }
        } catch (RuntimeException ignored) {
            // 回退到 URI 末段。
        }
        String segment = uri.getLastPathSegment();
        return segment == null ? "附件" : segment;
    }

    private void refreshAttachments() {
        attachmentContainer.removeAllViews();
        for (TodoAttachment attachment : new ArrayList<>(item.attachments)) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView name = new TextView(this);
            name.setText("📎 " + attachment.name);
            name.setTextColor(ContextCompat.getColor(this, R.color.ty_text_primary));
            name.setTextSize(14);
            name.setMaxLines(2);
            row.addView(name, new LinearLayout.LayoutParams(0, dp(48), 1));
            AppCompatButton remove = new AppCompatButton(this);
            remove.setText(R.string.todo_attachment_remove);
            remove.setAllCaps(false);
            remove.setMinWidth(0);
            row.addView(remove, new LinearLayout.LayoutParams(dp(76), dp(44)));
            remove.setOnClickListener(view -> {
                item.attachments.remove(attachment);
                refreshAttachments();
            });
            attachmentContainer.addView(row);
        }
    }

    private void save() {
        String todoTitle = title.getText().toString().trim();
        if (todoTitle.isEmpty()) {
            title.setError(getString(R.string.todo_title_required));
            title.requestFocus();
            return;
        }
        item.title = todoTitle;
        item.description = description.getText().toString().trim();
        item.tag = tag.getText().toString().trim();
        item.important = important.isChecked();
        item.urgent = urgent.isChecked();
        item.flagged = flagged.isChecked();
        item.subtasks.clear();
        int position = 0;
        for (SubtaskEditor editor : subtaskEditors) {
            String text = editor.input.getText().toString().trim();
            if (text.isEmpty()) continue;
            editor.subtask.title = text;
            editor.subtask.completed = editor.check.isChecked();
            editor.subtask.position = position++;
            item.subtasks.add(editor.subtask);
        }
        database.saveTodo(item);
        TodoReminderScheduler.schedule(this, item);
        boolean permissionRequested = maybeRequestNotificationPermission();
        Toast.makeText(this, R.string.todo_save_success, Toast.LENGTH_SHORT).show();
        if (!permissionRequested) finish();
    }

    private boolean maybeRequestNotificationPermission() {
        if (item.reminderAt <= System.currentTimeMillis() || Build.VERSION.SDK_INT < 33) {
            return false;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 704);
            Toast.makeText(this, R.string.todo_notification_permission, Toast.LENGTH_LONG).show();
            return true;
        }
        return false;
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 704) finish();
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.todo_delete_title)
                .setMessage(R.string.todo_delete_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    TodoReminderScheduler.cancel(this, item.id);
                    database.deleteTodo(item.id);
                    finish();
                }).show();
    }

    @Override
    protected void onDestroy() {
        if (database != null) database.close();
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class SubtaskEditor {
        final TodoSubtask subtask;
        final View row;
        final CheckBox check;
        final EditText input;
        SubtaskEditor(TodoSubtask subtask, View row, CheckBox check, EditText input) {
            this.subtask = subtask;
            this.row = row;
            this.check = check;
            this.input = input;
        }
    }
}
