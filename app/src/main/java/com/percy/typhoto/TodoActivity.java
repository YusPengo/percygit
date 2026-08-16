package com.percy.typhoto;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class TodoActivity extends AppCompatActivity
        implements TodoDashboardAdapter.Listener {
    private static final String FILTER_ALL = "ALL";
    private static final String FILTER_OPEN = "OPEN";
    private static final String FILTER_DONE = "DONE";
    private static final String FILTER_IMPORTANT = "IMPORTANT";
    private static final String FILTER_REMINDER = "REMINDER";
    private static final String SORT_DUE = "DUE";
    private static final String SORT_PRIORITY = "PRIORITY";
    private static final String SORT_UPDATED = "UPDATED";

    private final Set<String> expandedSections = new HashSet<>();
    private TodoDatabase database;
    private TodoDashboardAdapter adapter;
    private TextView empty;
    private android.widget.EditText search;
    private String filter = FILTER_ALL;
    private String selectedTag = "";
    private String sort = SORT_DUE;
    private final Map<String, AppCompatButton> filterButtons = new LinkedHashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_todo);
        UiInsets.applySafeDrawing(findViewById(R.id.todo_root));
        database = new TodoDatabase(this);
        empty = findViewById(R.id.todo_empty);
        search = findViewById(R.id.todo_search);
        RecyclerView list = findViewById(R.id.todo_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new TodoDashboardAdapter(this);
        list.setAdapter(adapter);
        expandedSections.add("overdue");
        expandedSections.add("today");

        findViewById(R.id.todo_back).setOnClickListener(view -> finish());
        findViewById(R.id.todo_add).setOnClickListener(view -> openNewTodo(0));
        findViewById(R.id.todo_more).setOnClickListener(this::showMoreMenu);
        findViewById(R.id.todo_bottom_more).setOnClickListener(this::showMoreMenu);
        findViewById(R.id.todo_bottom_all).setOnClickListener(view -> {
            filter = FILTER_ALL;
            selectedTag = "";
            updateFilterButtons();
            refresh();
        });
        findViewById(R.id.todo_bottom_calendar).setOnClickListener(
                view -> startActivity(new Intent(this, TodoCalendarActivity.class)));
        findViewById(R.id.todo_bottom_quadrant).setOnClickListener(
                view -> startActivity(new Intent(this, TodoQuadrantActivity.class)));
        findViewById(R.id.todo_bottom_tags).setOnClickListener(view -> showTagFilter());

        registerFilter(FILTER_ALL, R.id.todo_filter_all);
        registerFilter(FILTER_OPEN, R.id.todo_filter_open);
        registerFilter(FILTER_DONE, R.id.todo_filter_done);
        registerFilter(FILTER_IMPORTANT, R.id.todo_filter_important);
        registerFilter(FILTER_REMINDER, R.id.todo_filter_reminder);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                refresh();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        updateFilterButtons();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        if (database != null) database.close();
        super.onDestroy();
    }

    private void registerFilter(String id, int viewId) {
        AppCompatButton button = findViewById(viewId);
        button.setOnClickListener(view -> {
            filter = id;
            selectedTag = "";
            updateFilterButtons();
            refresh();
        });
        filterButtons.put(id, button);
    }

    private void updateFilterButtons() {
        for (Map.Entry<String, AppCompatButton> entry : filterButtons.entrySet()) {
            boolean selected = entry.getKey().equals(filter);
            entry.getValue().setTextColor(ContextCompat.getColor(this,
                    selected ? R.color.ty_primary : R.color.ty_text_secondary));
            entry.getValue().setTypeface(Typeface.DEFAULT,
                    selected ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private void refresh() {
        List<TodoItem> items = database.queryAll();
        String query = search.getText().toString().trim().toLowerCase(Locale.CHINA);
        List<TodoItem> filtered = new ArrayList<>();
        for (TodoItem item : items) {
            if (!matchesFilter(item) || !matchesQuery(item, query)) continue;
            if (!selectedTag.isEmpty() && !selectedTag.equalsIgnoreCase(item.tag.trim())) continue;
            filtered.add(item);
        }
        sortItems(filtered);
        List<TodoDashboardAdapter.Row> rows = buildRows(filtered, !query.isEmpty());
        adapter.submit(rows);
        boolean showEmptyMessage = filtered.isEmpty()
                && (!query.isEmpty() || !FILTER_ALL.equals(filter) || !selectedTag.isEmpty());
        empty.setVisibility(showEmptyMessage ? View.VISIBLE : View.GONE);
    }

    private boolean matchesFilter(TodoItem item) {
        switch (filter) {
            case FILTER_OPEN: return !item.completed;
            case FILTER_DONE: return item.completed;
            case FILTER_IMPORTANT: return !item.completed && item.important;
            case FILTER_REMINDER: return !item.completed && item.reminderAt > 0;
            default: return true;
        }
    }

    private static boolean matchesQuery(TodoItem item, String query) {
        return query.isEmpty()
                || item.title.toLowerCase(Locale.CHINA).contains(query)
                || item.description.toLowerCase(Locale.CHINA).contains(query)
                || item.tag.toLowerCase(Locale.CHINA).contains(query);
    }

    private void sortItems(List<TodoItem> items) {
        Comparator<TodoItem> comparator;
        if (SORT_PRIORITY.equals(sort)) {
            comparator = Comparator.comparing((TodoItem item) -> !item.important)
                    .thenComparing(item -> !item.urgent)
                    .thenComparingLong(item -> item.dueAt <= 0 ? Long.MAX_VALUE : item.dueAt);
        } else if (SORT_UPDATED.equals(sort)) {
            comparator = (left, right) -> Long.compare(right.updatedAt, left.updatedAt);
        } else {
            comparator = Comparator.comparingLong(
                    item -> item.dueAt <= 0 ? Long.MAX_VALUE : item.dueAt);
        }
        Collections.sort(items, comparator);
    }

    private List<TodoDashboardAdapter.Row> buildRows(List<TodoItem> items, boolean forceExpanded) {
        long today = TodoTimeUtils.startOfDay(System.currentTimeMillis());
        long tomorrow = today + 24L * 60 * 60 * 1000;
        long nextDay = tomorrow + 24L * 60 * 60 * 1000;
        long nextWeek = today + 8L * 24 * 60 * 60 * 1000;
        LinkedHashMap<String, Section> sections = new LinkedHashMap<>();
        sections.put("overdue", new Section(getString(R.string.todo_section_overdue)));
        sections.put("today", new Section(getString(R.string.todo_section_today)));
        sections.put("tomorrow", new Section(getString(R.string.todo_section_tomorrow)));
        sections.put("next", new Section(getString(R.string.todo_section_next_week)));
        sections.put("later", new Section(getString(R.string.todo_section_later)));
        sections.put("none", new Section(getString(R.string.todo_section_no_date)));
        sections.put("completed", new Section(getString(R.string.todo_section_completed)));
        for (TodoItem item : items) {
            if (item.completed) sections.get("completed").items.add(item);
            else if (item.dueAt <= 0) sections.get("none").items.add(item);
            else if (item.dueAt < today) sections.get("overdue").items.add(item);
            else if (item.dueAt < tomorrow) sections.get("today").items.add(item);
            else if (item.dueAt < nextDay) sections.get("tomorrow").items.add(item);
            else if (item.dueAt < nextWeek) sections.get("next").items.add(item);
            else sections.get("later").items.add(item);
        }
        List<TodoDashboardAdapter.Row> rows = new ArrayList<>();
        for (Map.Entry<String, Section> entry : sections.entrySet()) {
            Section section = entry.getValue();
            if (section.items.isEmpty() && !FILTER_ALL.equals(filter)) continue;
            boolean expanded = forceExpanded || expandedSections.contains(entry.getKey());
            rows.add(TodoDashboardAdapter.Row.section(
                    entry.getKey(), section.title, section.items.size(), expanded));
            if (expanded) {
                for (TodoItem item : section.items) rows.add(TodoDashboardAdapter.Row.todo(item));
            }
        }
        return rows;
    }

    @Override
    public void onSectionClicked(@NonNull String sectionId) {
        if (!expandedSections.add(sectionId)) expandedSections.remove(sectionId);
        refresh();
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
        if (!checked) {
            TodoItem reopened = database.getTodo(item.id);
            if (reopened != null) TodoReminderScheduler.schedule(this, reopened);
        }
        if (generated != null) {
            TodoReminderScheduler.schedule(this, generated);
            Toast.makeText(this, R.string.todo_repeat_created, Toast.LENGTH_SHORT).show();
        }
        refresh();
    }

    private void openNewTodo(long dueAt) {
        Intent intent = new Intent(this, TodoEditActivity.class);
        if (dueAt > 0) intent.putExtra(TodoEditActivity.EXTRA_INITIAL_DUE, dueAt);
        startActivity(intent);
    }

    private void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, R.string.todo_sort_due);
        menu.getMenu().add(0, 2, 1, R.string.todo_sort_priority);
        menu.getMenu().add(0, 3, 2, R.string.todo_sort_updated);
        menu.getMenu().add(0, 4, 3, R.string.todo_filter_tag);
        menu.getMenu().add(0, 5, 4, R.string.todo_delete_completed);
        menu.setOnMenuItemClickListener(this::onMoreSelected);
        menu.show();
    }

    private boolean onMoreSelected(MenuItem item) {
        if (item.getItemId() == 1) sort = SORT_DUE;
        else if (item.getItemId() == 2) sort = SORT_PRIORITY;
        else if (item.getItemId() == 3) sort = SORT_UPDATED;
        else if (item.getItemId() == 4) { showTagFilter(); return true; }
        else if (item.getItemId() == 5) { confirmDeleteCompleted(); return true; }
        refresh();
        return true;
    }

    private void showTagFilter() {
        List<String> tags = database.queryTags();
        if (tags.isEmpty()) {
            new AlertDialog.Builder(this).setMessage(R.string.todo_no_tags)
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        List<String> options = new ArrayList<>();
        options.add(getString(R.string.todo_clear_filter));
        options.addAll(tags);
        new AlertDialog.Builder(this).setTitle(R.string.todo_tag_filter_title)
                .setItems(options.toArray(new String[0]), (dialog, which) -> {
                    selectedTag = which == 0 ? "" : options.get(which);
                    refresh();
                }).show();
    }

    private void confirmDeleteCompleted() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.todo_delete_completed_title)
                .setMessage(R.string.todo_delete_completed_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    int deleted = database.deleteCompleted();
                    Toast.makeText(this, getString(R.string.todo_deleted_completed, deleted),
                            Toast.LENGTH_SHORT).show();
                    refresh();
                }).show();
    }

    private static final class Section {
        final String title;
        final List<TodoItem> items = new ArrayList<>();
        Section(String title) { this.title = title; }
    }
}
