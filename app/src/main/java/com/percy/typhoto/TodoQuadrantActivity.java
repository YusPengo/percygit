package com.percy.typhoto;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public final class TodoQuadrantActivity extends AppCompatActivity
        implements TodoSimpleAdapter.Listener {
    private TodoDatabase database;
    private TodoSimpleAdapter[] adapters;
    private int[] emptyIds;
    private RecyclerView[] lists;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_todo_quadrant);
        UiInsets.applySafeDrawing(findViewById(R.id.todo_quadrant_root));
        database = new TodoDatabase(this);
        int[] listIds = {
                R.id.todo_quadrant_one_list, R.id.todo_quadrant_two_list,
                R.id.todo_quadrant_three_list, R.id.todo_quadrant_four_list
        };
        emptyIds = new int[]{
                R.id.todo_quadrant_one_empty, R.id.todo_quadrant_two_empty,
                R.id.todo_quadrant_three_empty, R.id.todo_quadrant_four_empty
        };
        adapters = new TodoSimpleAdapter[4];
        lists = new RecyclerView[4];
        for (int index = 0; index < listIds.length; index++) {
            RecyclerView list = findViewById(listIds[index]);
            lists[index] = list;
            list.setLayoutManager(new LinearLayoutManager(this));
            adapters[index] = new TodoSimpleAdapter(this);
            list.setAdapter(adapters[index]);
        }
        findViewById(R.id.todo_quadrant_back).setOnClickListener(view -> finish());
        findViewById(R.id.todo_quadrant_add).setOnClickListener(
                view -> startActivity(new Intent(this, TodoEditActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        List<TodoItem>[] buckets = new List[]{
                new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>()
        };
        for (TodoItem item : database.queryAll()) {
            if (item.completed) continue;
            int index;
            if (item.important && item.urgent) index = 0;
            else if (item.important) index = 1;
            else if (item.urgent) index = 2;
            else index = 3;
            buckets[index].add(item);
        }
        for (int index = 0; index < buckets.length; index++) {
            adapters[index].submit(buckets[index]);
            lists[index].setVisibility(buckets[index].isEmpty() ? View.GONE : View.VISIBLE);
            findViewById(emptyIds[index]).setVisibility(
                    buckets[index].isEmpty() ? View.VISIBLE : View.GONE);
        }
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
