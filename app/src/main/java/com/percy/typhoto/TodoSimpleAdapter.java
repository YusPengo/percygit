package com.percy.typhoto;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public final class TodoSimpleAdapter extends RecyclerView.Adapter<TodoSimpleAdapter.Holder> {
    public interface Listener {
        void onTodoClicked(@NonNull TodoItem item);
        void onTodoChecked(@NonNull TodoItem item, boolean checked);
    }

    private final List<TodoItem> items = new ArrayList<>();
    private final Listener listener;

    public TodoSimpleAdapter(@NonNull Listener listener) {
        this.listener = listener;
    }

    public void submit(@NonNull List<TodoItem> updated) {
        items.clear();
        items.addAll(updated);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_todo_compact, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        holder.bind(items.get(position), listener);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final CheckBox check;
        final TextView title;
        final TextView due;

        Holder(View view) {
            super(view);
            check = view.findViewById(R.id.todo_compact_check);
            title = view.findViewById(R.id.todo_compact_title);
            due = view.findViewById(R.id.todo_compact_due);
        }

        void bind(TodoItem item, Listener listener) {
            check.setOnCheckedChangeListener(null);
            check.setChecked(item.completed);
            title.setText(item.title);
            due.setText(item.dueAt > 0
                    ? TodoTimeUtils.formatShortDue(item.dueAt, item.hasTime) : "无日期");
            itemView.setOnClickListener(view -> listener.onTodoClicked(item));
            check.setOnCheckedChangeListener((button, checked) -> {
                if (button.isPressed()) listener.onTodoChecked(item, checked);
            });
        }
    }
}
