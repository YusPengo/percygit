package com.percy.typhoto;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.core.content.ContextCompat;

public final class TodoDetailActivity extends AppCompatActivity {
    public static final String EXTRA_TODO_ID = "todo_id";
    private TodoDatabase database;
    private long todoId;
    private TodoItem item;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_todo_detail);
        UiInsets.applySafeDrawing(findViewById(R.id.todo_detail_root));
        database = new TodoDatabase(this);
        todoId = getIntent().getLongExtra(EXTRA_TODO_ID, 0);
        findViewById(R.id.todo_detail_back).setOnClickListener(view -> finish());
        findViewById(R.id.todo_detail_edit).setOnClickListener(view -> openEditor());
        findViewById(R.id.todo_detail_share).setOnClickListener(view -> share());
        findViewById(R.id.todo_detail_delete).setOnClickListener(view -> confirmDelete());
        findViewById(R.id.todo_detail_complete).setOnClickListener(view -> toggleCompleted());
        findViewById(R.id.todo_detail_schedule).setOnClickListener(view -> editSchedule());
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        item = database.getTodo(todoId);
        if (item == null) {
            finish();
            return;
        }
        ((TextView) findViewById(R.id.todo_detail_title_text)).setText(item.title);
        TextView description = findViewById(R.id.todo_detail_description);
        description.setText(item.description.trim().isEmpty()
                ? getString(R.string.todo_detail_description_empty) : item.description);
        AppCompatButton schedule = findViewById(R.id.todo_detail_schedule);
        String scheduleText = item.dueAt > 0
                ? TodoTimeUtils.formatDue(item.dueAt, item.hasTime)
                : getString(R.string.todo_schedule_none);
        if (!TodoTimeUtils.REPEAT_NONE.equals(item.repeatRule)) {
            scheduleText += "　↻ " + TodoTimeUtils.repeatLabel(item.repeatRule);
        }
        if (item.reminderAt > 0) scheduleText += "　提醒";
        schedule.setText(scheduleText);
        TextView meta = findViewById(R.id.todo_detail_meta);
        StringBuilder metadata = new StringBuilder();
        metadata.append(TodoTimeUtils.quadrantName(item.important, item.urgent));
        if (item.flagged) metadata.append(" · 旗标");
        if (!item.tag.trim().isEmpty()) metadata.append(" · #").append(item.tag.trim());
        meta.setText(metadata);
        AppCompatButton complete = findViewById(R.id.todo_detail_complete);
        complete.setText(item.completed ? R.string.todo_reopen : R.string.todo_complete);
        renderSubtasks();
        renderAttachments();
    }

    private void renderSubtasks() {
        LinearLayout container = findViewById(R.id.todo_detail_subtasks);
        container.removeAllViews();
        for (TodoSubtask subtask : item.subtasks) {
            CheckBox check = new CheckBox(this);
            check.setText(subtask.title);
            check.setChecked(subtask.completed);
            check.setTextColor(ContextCompat.getColor(this, R.color.ty_text_primary));
            check.setTextSize(15);
            check.setMinHeight(dp(48));
            check.setOnCheckedChangeListener((button, checked) -> {
                database.setSubtaskCompleted(subtask.id, checked);
                subtask.completed = checked;
            });
            container.addView(check, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        if (item.subtasks.isEmpty()) container.setVisibility(View.GONE);
        else container.setVisibility(View.VISIBLE);
    }

    private void renderAttachments() {
        LinearLayout container = findViewById(R.id.todo_detail_attachments);
        container.removeAllViews();
        for (TodoAttachment attachment : item.attachments) {
            AppCompatButton open = new AppCompatButton(this);
            open.setText("📎 " + attachment.name);
            open.setAllCaps(false);
            open.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            open.setOnClickListener(view -> openAttachment(attachment));
            container.addView(open, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));
        }
        if (item.attachments.isEmpty()) container.setVisibility(View.GONE);
        else container.setVisibility(View.VISIBLE);
    }

    private void openAttachment(TodoAttachment attachment) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(attachment.uri));
            intent.setDataAndType(Uri.parse(attachment.uri), attachment.mimeType);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException exception) {
            Toast.makeText(this, R.string.todo_attachment_open_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void openEditor() {
        Intent intent = new Intent(this, TodoEditActivity.class);
        intent.putExtra(TodoEditActivity.EXTRA_TODO_ID, todoId);
        startActivity(intent);
    }

    private void editSchedule() {
        TodoScheduleDialog.show(this, item.dueAt, item.hasTime, item.reminderAt,
                item.repeatRule, item.repeatUntil, value -> {
                    database.updateSchedule(item.id, value.dueAt, value.hasTime,
                            value.reminderAt, value.repeatRule, value.repeatUntil);
                    TodoItem updated = database.getTodo(item.id);
                    if (updated != null) TodoReminderScheduler.schedule(this, updated);
                    load();
                });
    }

    private void toggleCompleted() {
        TodoItem generated = database.setCompleted(item.id, !item.completed);
        TodoReminderScheduler.cancel(this, item.id);
        if (generated != null) {
            TodoReminderScheduler.schedule(this, generated);
            Toast.makeText(this, R.string.todo_repeat_created, Toast.LENGTH_SHORT).show();
        }
        load();
    }

    private void share() {
        String text = getString(R.string.todo_share_text,
                item.title,
                TodoTimeUtils.formatDue(item.dueAt, item.hasTime),
                item.tag.trim().isEmpty() ? "无" : item.tag,
                item.description.trim().isEmpty() ? "无" : item.description);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(intent, getString(R.string.todo_share_title)));
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.todo_delete_title)
                .setMessage(R.string.todo_delete_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    TodoReminderScheduler.cancel(this, todoId);
                    database.deleteTodo(todoId);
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
}
