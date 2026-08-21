package com.percy.typhoto;

import android.graphics.Paint;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public final class TodoDashboardAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    public interface Listener {
        void onSectionClicked(@NonNull String sectionId);
        void onTodoClicked(@NonNull TodoItem item);
        void onTodoChecked(@NonNull TodoItem item, boolean checked);
    }

    public static final class Row {
        static final int TYPE_SECTION = 0;
        static final int TYPE_TODO = 1;
        final int type;
        final String sectionId;
        final String title;
        final int count;
        final boolean expanded;
        final TodoItem todo;

        private Row(int type, String sectionId, String title, int count,
                    boolean expanded, TodoItem todo) {
            this.type = type;
            this.sectionId = sectionId;
            this.title = title;
            this.count = count;
            this.expanded = expanded;
            this.todo = todo;
        }

        public static Row section(String id, String title, int count, boolean expanded) {
            return new Row(TYPE_SECTION, id, title, count, expanded, null);
        }

        public static Row todo(TodoItem item) {
            return new Row(TYPE_TODO, "", "", 0, false, item);
        }
    }

    private final List<Row> rows = new ArrayList<>();
    private final Listener listener;

    public TodoDashboardAdapter(@NonNull Listener listener) {
        this.listener = listener;
    }

    public void submit(@NonNull List<Row> updated) {
        rows.clear();
        rows.addAll(updated);
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).type;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout = viewType == Row.TYPE_SECTION
                ? R.layout.item_todo_section : R.layout.item_todo;
        View view = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        return viewType == Row.TYPE_SECTION ? new SectionHolder(view) : new TodoHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Row row = rows.get(position);
        if (holder instanceof SectionHolder) {
            ((SectionHolder) holder).bind(row, listener);
        } else {
            ((TodoHolder) holder).bind(row.todo, listener);
        }
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    static final class SectionHolder extends RecyclerView.ViewHolder {
        private final TextView title;
        private final TextView count;
        private final TextView arrow;

        SectionHolder(View view) {
            super(view);
            title = view.findViewById(R.id.todo_section_title);
            count = view.findViewById(R.id.todo_section_count);
            arrow = view.findViewById(R.id.todo_section_arrow);
        }

        void bind(Row row, Listener listener) {
            title.setText(row.title);
            count.setText(String.valueOf(row.count));
            arrow.setText(row.expanded ? "⌄" : "›");
            itemView.setOnClickListener(view -> listener.onSectionClicked(row.sectionId));
        }
    }

    static final class TodoHolder extends RecyclerView.ViewHolder {
        private final CheckBox check;
        private final TextView title;
        private final TextView meta;
        private final TextView due;

        TodoHolder(View view) {
            super(view);
            check = view.findViewById(R.id.todo_item_check);
            title = view.findViewById(R.id.todo_item_title);
            meta = view.findViewById(R.id.todo_item_meta);
            due = view.findViewById(R.id.todo_item_due);
        }

        void bind(TodoItem item, Listener listener) {
            check.setOnCheckedChangeListener(null);
            check.setChecked(item.completed);
            title.setText(item.title);
            title.setPaintFlags(item.completed
                    ? title.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG
                    : title.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
            StringBuilder details = new StringBuilder();
            if (!item.tag.trim().isEmpty()) details.append("#").append(item.tag.trim());
            if (!TodoTimeUtils.REPEAT_NONE.equals(item.repeatRule)) {
                append(details, "↻ " + TodoTimeUtils.repeatLabel(item.repeatRule));
            }
            if (item.reminderAt > 0) append(details, "提醒");
            if (item.flagged) append(details, "旗标");
            if (item.subtaskCount > 0) {
                append(details, "清单 " + item.completedSubtaskCount + "/" + item.subtaskCount);
            }
            if (item.attachmentCount > 0) append(details, "附件 " + item.attachmentCount);
            meta.setText(details);
            meta.setVisibility(details.length() == 0 ? View.GONE : View.VISIBLE);
            due.setText(item.dueAt > 0
                    ? TodoTimeUtils.formatShortDue(item.dueAt, item.hasTime) : "");
            boolean overdue = !item.completed && item.dueAt > 0
                    && item.dueAt < System.currentTimeMillis();
            due.setTextColor(ContextCompat.getColor(itemView.getContext(), overdue
                    ? R.color.todo_overdue : R.color.ty_text_secondary));
            itemView.setOnClickListener(view -> listener.onTodoClicked(item));
            check.setOnCheckedChangeListener((button, checked) -> {
                if (button.isPressed()) listener.onTodoChecked(item, checked);
            });
        }

        private static void append(StringBuilder builder, String value) {
            if (builder.length() > 0) builder.append(" · ");
            builder.append(value);
        }
    }
}
