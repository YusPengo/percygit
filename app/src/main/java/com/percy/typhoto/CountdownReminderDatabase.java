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

public final class CountdownReminderDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "countdown_reminders.db";
    private static final int DATABASE_VERSION = 1;

    public CountdownReminderDatabase(@NonNull Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE countdown_reminders ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT NOT NULL,"
                + "note TEXT NOT NULL DEFAULT '',"
                + "trigger_at INTEGER NOT NULL,"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL,"
                + "active INTEGER NOT NULL DEFAULT 1,"
                + "notified_at INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX index_countdown_trigger "
                + "ON countdown_reminders(active, trigger_at)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Version 1 has no migration path yet.
    }

    public long save(@NonNull CountdownReminder reminder) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("title", reminder.title.trim());
        values.put("note", reminder.note.trim());
        values.put("trigger_at", reminder.triggerAt);
        values.put("updated_at", now);
        values.put("active", reminder.active ? 1 : 0);
        values.put("notified_at", reminder.notifiedAt);
        if (reminder.id > 0) {
            getWritableDatabase().update(
                    "countdown_reminders", values, "_id=?",
                    new String[]{String.valueOf(reminder.id)});
            return reminder.id;
        }
        values.put("created_at", now);
        return getWritableDatabase().insertOrThrow("countdown_reminders", null, values);
    }

    @Nullable
    public CountdownReminder get(long id) {
        try (Cursor cursor = getReadableDatabase().query(
                "countdown_reminders", null, "_id=?",
                new String[]{String.valueOf(id)}, null, null, null)) {
            return cursor.moveToFirst() ? read(cursor) : null;
        }
    }

    @NonNull
    public List<CountdownReminder> queryAll() {
        List<CountdownReminder> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "countdown_reminders", null, null, null, null, null,
                "active DESC, CASE WHEN active=1 THEN trigger_at END ASC, updated_at DESC")) {
            while (cursor.moveToNext()) result.add(read(cursor));
        }
        return result;
    }

    @NonNull
    public List<CountdownReminder> queryPending(long now) {
        List<CountdownReminder> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "countdown_reminders", null, "active=1 AND trigger_at>?",
                new String[]{String.valueOf(now)}, null, null, "trigger_at ASC")) {
            while (cursor.moveToNext()) result.add(read(cursor));
        }
        return result;
    }

    public boolean markTriggered(long id, long notifiedAt) {
        ContentValues values = new ContentValues();
        values.put("active", 0);
        values.put("notified_at", notifiedAt);
        values.put("updated_at", notifiedAt);
        return getWritableDatabase().update(
                "countdown_reminders", values, "_id=?",
                new String[]{String.valueOf(id)}) > 0;
    }

    public boolean delete(long id) {
        return getWritableDatabase().delete(
                "countdown_reminders", "_id=?", new String[]{String.valueOf(id)}) > 0;
    }

    @NonNull
    private static CountdownReminder read(@NonNull Cursor cursor) {
        CountdownReminder reminder = new CountdownReminder();
        reminder.id = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
        reminder.title = cursor.getString(cursor.getColumnIndexOrThrow("title"));
        reminder.note = cursor.getString(cursor.getColumnIndexOrThrow("note"));
        reminder.triggerAt = cursor.getLong(cursor.getColumnIndexOrThrow("trigger_at"));
        reminder.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
        reminder.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        reminder.active = cursor.getInt(cursor.getColumnIndexOrThrow("active")) == 1;
        reminder.notifiedAt = cursor.getLong(cursor.getColumnIndexOrThrow("notified_at"));
        return reminder;
    }
}
