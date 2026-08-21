package com.percy.typhoto;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ObjectRecordDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "ty_object_records.db";
    private static final int DATABASE_VERSION = 1;
    private static final List<String> DEFAULT_CATEGORIES = Arrays.asList(
            "未分类", "工作设备", "工具", "电子设备", "生活用品",
            "食品", "植物", "服装", "交通工具", "其他");

    public ObjectRecordDatabase(@NonNull Context context) {
        super(context.getApplicationContext(), DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE object_categories (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL UNIQUE COLLATE NOCASE," +
                "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE object_records (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL," +
                "category TEXT NOT NULL," +
                "image_path TEXT NOT NULL," +
                "labels TEXT NOT NULL DEFAULT ''," +
                "confidence REAL NOT NULL DEFAULT 0," +
                "registered_at INTEGER NOT NULL," +
                "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX object_records_time ON object_records(registered_at DESC)");
        long now = System.currentTimeMillis();
        for (String category : DEFAULT_CATEGORIES) {
            ContentValues values = new ContentValues();
            values.put("name", category);
            values.put("created_at", now++);
            db.insertOrThrow("object_categories", null, values);
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 首版数据库，无升级步骤。
    }

    public long insertRecord(
            @NonNull String name,
            @NonNull String category,
            @NonNull String imagePath,
            @NonNull String labels,
            float confidence) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("name", clean(name, "未知物品"));
        values.put("category", clean(category, "未分类"));
        values.put("image_path", imagePath);
        values.put("labels", labels);
        values.put("confidence", confidence);
        values.put("registered_at", now);
        values.put("updated_at", now);
        return getWritableDatabase().insertOrThrow("object_records", null, values);
    }

    @NonNull
    public List<ObjectRecord> queryRecords() {
        List<ObjectRecord> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "object_records", null, null, null, null, null,
                "registered_at DESC, _id DESC")) {
            while (cursor.moveToNext()) {
                result.add(readRecord(cursor));
            }
        }
        return result;
    }

    @Nullable
    public ObjectRecord getRecord(long id) {
        try (Cursor cursor = getReadableDatabase().query(
                "object_records", null, "_id=?",
                new String[]{String.valueOf(id)}, null, null, null)) {
            return cursor.moveToFirst() ? readRecord(cursor) : null;
        }
    }

    public boolean renameRecord(long id, @NonNull String name) {
        ContentValues values = new ContentValues();
        values.put("name", clean(name, "未知物品"));
        values.put("updated_at", System.currentTimeMillis());
        return getWritableDatabase().update(
                "object_records", values, "_id=?", new String[]{String.valueOf(id)}) > 0;
    }

    public boolean updateCategory(long id, @NonNull String category) {
        ContentValues values = new ContentValues();
        values.put("category", clean(category, "未分类"));
        values.put("updated_at", System.currentTimeMillis());
        return getWritableDatabase().update(
                "object_records", values, "_id=?", new String[]{String.valueOf(id)}) > 0;
    }

    @Nullable
    public String deleteRecord(long id) {
        ObjectRecord record = getRecord(id);
        if (record == null) return null;
        int deleted = getWritableDatabase().delete(
                "object_records", "_id=?", new String[]{String.valueOf(id)});
        return deleted > 0 ? record.imagePath : null;
    }

    @NonNull
    public List<String> queryCategories() {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "object_categories", new String[]{"name"},
                null, null, null, null, "_id ASC")) {
            while (cursor.moveToNext()) result.add(cursor.getString(0));
        }
        return result;
    }

    public boolean addCategory(@NonNull String category) {
        String safe = clean(category, "");
        if (safe.isEmpty()) return false;
        ContentValues values = new ContentValues();
        values.put("name", safe);
        values.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insertWithOnConflict(
                "object_categories", null, values, SQLiteDatabase.CONFLICT_IGNORE) >= 0;
    }

    private static ObjectRecord readRecord(Cursor cursor) {
        ObjectRecord record = new ObjectRecord();
        record.id = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
        record.name = cursor.getString(cursor.getColumnIndexOrThrow("name"));
        record.category = cursor.getString(cursor.getColumnIndexOrThrow("category"));
        record.imagePath = cursor.getString(cursor.getColumnIndexOrThrow("image_path"));
        record.labels = cursor.getString(cursor.getColumnIndexOrThrow("labels"));
        record.confidence = cursor.getFloat(cursor.getColumnIndexOrThrow("confidence"));
        record.registeredAt = cursor.getLong(cursor.getColumnIndexOrThrow("registered_at"));
        record.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        return record;
    }

    private static String clean(String value, String fallback) {
        String text = value == null ? "" : value.trim();
        return text.isEmpty() ? fallback : text;
    }
}
