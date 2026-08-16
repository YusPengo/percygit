package com.percy.typhoto;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.CalendarView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public final class TodoCalendarActivity extends AppCompatActivity
        implements TodoSimpleAdapter.Listener {
    private TodoDatabase database;
    private TodoSimpleAdapter adapter;
    private long selectedDay;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_todo_calendar);
        UiInsets.applySafeDrawing(findViewById(R.id.todo_calendar_root));
        database = new TodoDatabase(this);
        selectedDay = TodoTimeUtils.startOfDay(System.currentTimeMillis());
        RecyclerView list = findViewById(R.id.todo_calendar_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new TodoSimpleAdapter(this);
        list.setAdapter(adapter);
        findViewById(R.id.todo_calendar_back).setOnClickListener(view -> finish());
        findViewById(R.id.todo_calendar_add).setOnClickListener(view -> openNew());
        CalendarView calendar = findViewById(R.id.todo_calendar_view);
        calendar.setDate(selectedDay);
        calendar.setOnDateChangeListener((view, year, month, day) -> {
            Calendar selected = Calendar.getInstance(Locale.CHINA);
            selected.set(year, month, day, 0, 0, 0);
            selected.set(Calendar.MILLISECOND, 0);
            selectedDay = selected.getTimeInMillis();
            refresh();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        long next = selectedDay + 24L * 60 * 60 * 1000;
        List<TodoItem> matches = new ArrayList<>();
        for (TodoItem item : database.queryAll()) {
            if (item.dueAt >= selectedDay && item.dueAt < next) matches.add(item);
        }
        adapter.submit(matches);
        ((TextView) findViewById(R.id.todo_calendar_selected)).setText(
                getString(R.string.todo_calendar_selected,
                        TodoTimeUtils.formatDue(selectedDay, false)));
        findViewById(R.id.todo_calendar_empty).setVisibility(
                matches.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void openNew() {
        Intent intent = new Intent(this, TodoEditActivity.class);
        intent.putExtra(TodoEditActivity.EXTRA_INITIAL_DUE, selectedDay);
        startActivity(intent);
    }

    @Override
    public void onTodoClicked(@NonNull TodoItem item) {
        Intent intent = new Intent(this, TodoDetailActivity.class);
        intent.putExtra(TodoDetailActivity.EXTRA_TODO_ID, item.id);
        startActivity(intent);
    }

    @Override
    public void onTodoChecked(@NonNull TodoItem item, boolean checked) {
        TodoItem generated = database.setCompleted(item.id, checked);
        TodoReminderScheduler.cancel(this, item.id);
        if (generated != null) TodoReminderScheduler.schedule(this, generated);
        refresh();
    }

    @Override
    protected void onDestroy() {
        if (database != null) database.close();
        super.onDestroy();
    }
}
