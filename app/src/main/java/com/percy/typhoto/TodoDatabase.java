package com.percy.typhoto;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

public final class TodoDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "ty_todo.db";
    private static final int DATABASE_VERSION = 1;
    private static final String TODO_SELECT =
            "SELECT t.*, "
                    + "(SELECT COUNT(*) FROM todo_subtasks s WHERE s.todo_id=t._id) AS subtask_count, "
                    + "(SELECT COUNT(*) FROM todo_subtasks s WHERE s.todo_id=t._id AND s.completed=1) AS subtask_done, "
                    + "(SELECT COUNT(*) FROM todo_attachments a WHERE a.todo_id=t._id) AS attachment_count "
                    + "FROM todos t ";

    public TodoDatabase(@NonNull Context context) {
        super(context.getApplicationContext(), DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE todos ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT NOT NULL,"
                + "description TEXT NOT NULL DEFAULT '',"
                + "due_at INTEGER NOT NULL DEFAULT 0,"
                + "has_time INTEGER NOT NULL DEFAULT 0,"
                + "reminder_at INTEGER NOT NULL DEFAULT 0,"
                + "repeat_rule TEXT NOT NULL DEFAULT 'NONE',"
                + "repeat_until INTEGER NOT NULL DEFAULT 0,"
                + "important INTEGER NOT NULL DEFAULT 0,"
                + "urgent INTEGER NOT NULL DEFAULT 0,"
                + "flagged INTEGER NOT NULL DEFAULT 0,"
                + "tag TEXT NOT NULL DEFAULT '',"
                + "completed INTEGER NOT NULL DEFAULT 0,"
                + "completed_at INTEGER NOT NULL DEFAULT 0,"
                + "repeat_generated INTEGER NOT NULL DEFAULT 0,"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE todo_subtasks ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "todo_id INTEGER NOT NULL REFERENCES todos(_id) ON DELETE CASCADE,"
                + "title TEXT NOT NULL,"
                + "completed INTEGER NOT NULL DEFAULT 0,"
                + "position INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE todo_attachments ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "todo_id INTEGER NOT NULL REFERENCES todos(_id) ON DELETE CASCADE,"
                + "uri TEXT NOT NULL,"
                + "name TEXT NOT NULL,"
                + "mime_type TEXT NOT NULL DEFAULT 'application/octet-stream',"
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX todos_due ON todos(completed, due_at, updated_at DESC)");
        db.execSQL("CREATE INDEX todo_subtasks_parent ON todo_subtasks(todo_id, position)");
        db.execSQL("CREATE INDEX todo_attachments_parent ON todo_attachments(todo_id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 首版待办数据库，无升级步骤。
    }

    public long saveTodo(@NonNull TodoItem item) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long now = System.currentTimeMillis();
            ContentValues values = todoValues(item, now);
            if (item.id <= 0) {
                values.put("created_at", now);
                item.id = db.insertOrThrow("todos", null, values);
            } else {
                db.update("todos", values, "_id=?", new String[]{String.valueOf(item.id)});
                db.delete("todo_subtasks", "todo_id=?", new String[]{String.valueOf(item.id)});
                db.delete("todo_attachments", "todo_id=?", new String[]{String.valueOf(item.id)});
            }
            insertChildren(db, item);
            db.setTransactionSuccessful();
            return item.id;
        } finally {
            db.endTransaction();
        }
    }

    @NonNull
    public List<TodoItem> queryAll() {
        List<TodoItem> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                TODO_SELECT + "ORDER BY t.completed ASC, CASE WHEN t.due_at=0 THEN 1 ELSE 0 END, "
                        + "t.due_at ASC, t.important DESC, t.urgent DESC, t.updated_at DESC",
                null)) {
            while (cursor.moveToNext()) result.add(readBasic(cursor));
        }
        return result;
    }

    @Nullable
    public TodoItem getTodo(long id) {
        TodoItem item;
        try (Cursor cursor = getReadableDatabase().rawQuery(
                TODO_SELECT + "WHERE t._id=?", new String[]{String.valueOf(id)})) {
            if (!cursor.moveToFirst()) return null;
            item = readBasic(cursor);
        }
        loadChildren(item);
        return item;
    }

    @Nullable
    public TodoItem setCompleted(long id, boolean completed) {
        TodoItem original = getTodo(id);
        if (original == null) return null;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        long nextId = 0;
        try {
            long now = System.currentTimeMillis();
            ContentValues status = new ContentValues();
            status.put("completed", completed ? 1 : 0);
            status.put("completed_at", completed ? now : 0);
            status.put("updated_at", now);
            db.update("todos", status, "_id=?", new String[]{String.valueOf(id)});

            if (completed && !original.repeatGenerated
                    && !TodoTimeUtils.REPEAT_NONE.equals(original.repeatRule)) {
                long nextDue = TodoTimeUtils.nextOccurrence(
                        original.dueAt, original.repeatRule);
                if (nextDue > 0
                        && (original.repeatUntil <= 0 || nextDue <= original.repeatUntil)) {
                    TodoItem next = copyForNextOccurrence(original, nextDue, now);
                    ContentValues values = todoValues(next, now);
                    values.put("created_at", now);
                    nextId = db.insertOrThrow("todos", null, values);
                    next.id = nextId;
                    for (TodoSubtask subtask : original.subtasks) {
                        ContentValues child = new ContentValues();
                        child.put("todo_id", nextId);
                        child.put("title", clean(subtask.title));
                        child.put("completed", 0);
                        child.put("position", subtask.position);
                        db.insertOrThrow("todo_subtasks", null, child);
                    }
                    ContentValues generated = new ContentValues();
                    generated.put("repeat_generated", 1);
                    db.update("todos", generated, "_id=?", new String[]{String.valueOf(id)});
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return nextId > 0 ? getTodo(nextId) : null;
    }

    public boolean setSubtaskCompleted(long id, boolean completed) {
        ContentValues values = new ContentValues();
        values.put("completed", completed ? 1 : 0);
        return getWritableDatabase().update(
                "todo_subtasks", values, "_id=?", new String[]{String.valueOf(id)}) > 0;
    }

    public boolean updateSchedule(
            long id, long dueAt, boolean hasTime, long reminderAt,
            @NonNull String repeatRule, long repeatUntil) {
        ContentValues values = new ContentValues();
        values.put("due_at", dueAt);
        values.put("has_time", hasTime ? 1 : 0);
        values.put("reminder_at", reminderAt);
        values.put("repeat_rule", repeatRule);
        values.put("repeat_until", repeatUntil);
        values.put("repeat_generated", 0);
        values.put("updated_at", System.currentTimeMillis());
        return getWritableDatabase().update(
                "todos", values, "_id=?", new String[]{String.valueOf(id)}) > 0;
    }

    public boolean deleteTodo(long id) {
        return getWritableDatabase().delete(
                "todos", "_id=?", new String[]{String.valueOf(id)}) > 0;
    }

    public int deleteCompleted() {
        return getWritableDatabase().delete("todos", "completed=1", null);
    }

    @NonNull
    public List<String> queryTags() {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT DISTINCT TRIM(tag) FROM todos WHERE TRIM(tag)<>'' ORDER BY tag COLLATE NOCASE",
                null)) {
            while (cursor.moveToNext()) result.add(cursor.getString(0));
        }
        return result;
    }

    @NonNull
    public List<TodoItem> queryPendingReminders() {
        List<TodoItem> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                TODO_SELECT + "WHERE t.completed=0 AND t.reminder_at>? ORDER BY t.reminder_at",
                new String[]{String.valueOf(System.currentTimeMillis())})) {
            while (cursor.moveToNext()) result.add(readBasic(cursor));
        }
        return result;
    }

    private void loadChildren(@NonNull TodoItem item) {
        try (Cursor cursor = getReadableDatabase().query(
                "todo_subtasks", null, "todo_id=?", new String[]{String.valueOf(item.id)},
                null, null, "position, _id")) {
            while (cursor.moveToNext()) {
                TodoSubtask subtask = new TodoSubtask();
                subtask.id = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
                subtask.todoId = item.id;
                subtask.title = cursor.getString(cursor.getColumnIndexOrThrow("title"));
                subtask.completed = cursor.getInt(cursor.getColumnIndexOrThrow("completed")) != 0;
                subtask.position = cursor.getInt(cursor.getColumnIndexOrThrow("position"));
                item.subtasks.add(subtask);
            }
        }
        try (Cursor cursor = getReadableDatabase().query(
                "todo_attachments", null, "todo_id=?", new String[]{String.valueOf(item.id)},
                null, null, "created_at, _id")) {
            while (cursor.moveToNext()) {
                TodoAttachment attachment = new TodoAttachment();
                attachment.id = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
                attachment.todoId = item.id;
                attachment.uri = cursor.getString(cursor.getColumnIndexOrThrow("uri"));
                attachment.name = cursor.getString(cursor.getColumnIndexOrThrow("name"));
                attachment.mimeType = cursor.getString(cursor.getColumnIndexOrThrow("mime_type"));
                attachment.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
                item.attachments.add(attachment);
            }
        }
    }

    private static void insertChildren(SQLiteDatabase db, @NonNull TodoItem item) {
        int position = 0;
        for (TodoSubtask subtask : item.subtasks) {
            String title = clean(subtask.title);
            if (title.isEmpty()) continue;
            ContentValues values = new ContentValues();
            values.put("todo_id", item.id);
            values.put("title", title);
            values.put("completed", subtask.completed ? 1 : 0);
            values.put("position", position++);
            db.insertOrThrow("todo_subtasks", null, values);
        }
        long time = System.currentTimeMillis();
        for (TodoAttachment attachment : item.attachments) {
            if (clean(attachment.uri).isEmpty()) continue;
            ContentValues values = new ContentValues();
            values.put("todo_id", item.id);
            values.put("uri", attachment.uri);
            values.put("name", clean(attachment.name));
            values.put("mime_type", clean(attachment.mimeType));
            values.put("created_at", attachment.createdAt > 0 ? attachment.createdAt : time++);
            db.insertOrThrow("todo_attachments", null, values);
        }
    }

    private static ContentValues todoValues(@NonNull TodoItem item, long now) {
        ContentValues values = new ContentValues();
        values.put("title", clean(item.title));
        values.put("description", clean(item.description));
        values.put("due_at", item.dueAt);
        values.put("has_time", item.hasTime ? 1 : 0);
        values.put("reminder_at", item.reminderAt);
        values.put("repeat_rule", clean(item.repeatRule).isEmpty()
                ? TodoTimeUtils.REPEAT_NONE : item.repeatRule);
        values.put("repeat_until", item.repeatUntil);
        values.put("important", item.important ? 1 : 0);
        values.put("urgent", item.urgent ? 1 : 0);
        values.put("flagged", item.flagged ? 1 : 0);
        values.put("tag", clean(item.tag));
        values.put("completed", item.completed ? 1 : 0);
        values.put("completed_at", item.completedAt);
        values.put("repeat_generated", item.repeatGenerated ? 1 : 0);
        values.put("updated_at", now);
        return values;
    }

    private static TodoItem copyForNextOccurrence(TodoItem source, long nextDue, long now) {
        TodoItem next = new TodoItem();
        next.title = source.title;
        next.description = source.description;
        next.dueAt = nextDue;
        next.hasTime = source.hasTime;
        long reminderOffset = source.dueAt > 0 && source.reminderAt > 0
                ? source.dueAt - source.reminderAt : 0;
        next.reminderAt = reminderOffset >= 0 ? nextDue - reminderOffset : 0;
        next.repeatRule = source.repeatRule;
        next.repeatUntil = source.repeatUntil;
        next.important = source.important;
        next.urgent = source.urgent;
        next.flagged = source.flagged;
        next.tag = source.tag;
        next.createdAt = now;
        next.updatedAt = now;
        return next;
    }

    private static TodoItem readBasic(Cursor cursor) {
        TodoItem item = new TodoItem();
        item.id = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
        item.title = cursor.getString(cursor.getColumnIndexOrThrow("title"));
        item.description = cursor.getString(cursor.getColumnIndexOrThrow("description"));
        item.dueAt = cursor.getLong(cursor.getColumnIndexOrThrow("due_at"));
        item.hasTime = cursor.getInt(cursor.getColumnIndexOrThrow("has_time")) != 0;
        item.reminderAt = cursor.getLong(cursor.getColumnIndexOrThrow("reminder_at"));
        item.repeatRule = cursor.getString(cursor.getColumnIndexOrThrow("repeat_rule"));
        item.repeatUntil = cursor.getLong(cursor.getColumnIndexOrThrow("repeat_until"));
        item.important = cursor.getInt(cursor.getColumnIndexOrThrow("important")) != 0;
        item.urgent = cursor.getInt(cursor.getColumnIndexOrThrow("urgent")) != 0;
        item.flagged = cursor.getInt(cursor.getColumnIndexOrThrow("flagged")) != 0;
        item.tag = cursor.getString(cursor.getColumnIndexOrThrow("tag"));
        item.completed = cursor.getInt(cursor.getColumnIndexOrThrow("completed")) != 0;
        item.completedAt = cursor.getLong(cursor.getColumnIndexOrThrow("completed_at"));
        item.repeatGenerated = cursor.getInt(cursor.getColumnIndexOrThrow("repeat_generated")) != 0;
        item.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
        item.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        item.subtaskCount = cursor.getInt(cursor.getColumnIndexOrThrow("subtask_count"));
        item.completedSubtaskCount = cursor.getInt(cursor.getColumnIndexOrThrow("subtask_done"));
        item.attachmentCount = cursor.getInt(cursor.getColumnIndexOrThrow("attachment_count"));
        return item;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
