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

/** 文件记录与自定义类别的本地 SQLite 数据库。 */
public final class FileRecordDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "ty_file_records.db";
    private static final int DATABASE_VERSION = 2;

    private static final String TABLE_CATEGORIES = "record_categories";
    private static final String TABLE_RECORDS = "file_records";

    private static volatile FileRecordDatabase instance;

    private FileRecordDatabase(Context context) {
        super(context.getApplicationContext(), DATABASE_NAME, null, DATABASE_VERSION);
    }

    @NonNull
    public static FileRecordDatabase getInstance(Context context) {
        FileRecordDatabase value = instance;
        if (value == null) {
            synchronized (FileRecordDatabase.class) {
                value = instance;
                if (value == null) {
                    value = new FileRecordDatabase(context);
                    instance = value;
                }
            }
        }
        return value;
    }

    @Override
    public void onConfigure(SQLiteDatabase database) {
        super.onConfigure(database);
        database.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase database) {
        database.execSQL(
                "CREATE TABLE " + TABLE_CATEGORIES + " ("
                        + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + "name TEXT NOT NULL COLLATE NOCASE UNIQUE,"
                        + "modified_at INTEGER NOT NULL)");
        database.execSQL(
                "CREATE TABLE " + TABLE_RECORDS + " ("
                        + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + "name TEXT NOT NULL,"
                        + "kind TEXT NOT NULL,"
                        + "format TEXT NOT NULL,"
                        + "mime_type TEXT NOT NULL,"
                        + "file_path TEXT NOT NULL UNIQUE,"
                        + "category_id INTEGER NOT NULL DEFAULT 0,"
                        + "modified_at INTEGER NOT NULL,"
                        + "duration_ms INTEGER NOT NULL DEFAULT 0,"
                        + "editable_text TEXT NOT NULL DEFAULT '',"
                        + "imported INTEGER NOT NULL DEFAULT 0,"
                        + "FOREIGN KEY(category_id) REFERENCES "
                        + TABLE_CATEGORIES + "(_id) ON DELETE SET DEFAULT)");
        ContentValues uncategorized = new ContentValues();
        uncategorized.put("_id", 0);
        uncategorized.put("name", "__uncategorized__");
        uncategorized.put("modified_at", 0L);
        database.insertOrThrow(TABLE_CATEGORIES, null, uncategorized);
        database.execSQL(
                "CREATE INDEX idx_file_records_modified ON "
                        + TABLE_RECORDS + "(modified_at DESC, _id DESC)");
        database.execSQL(
                "CREATE INDEX idx_file_records_filter ON "
                        + TABLE_RECORDS + "(kind, category_id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase database, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            database.execSQL(
                    "ALTER TABLE " + TABLE_RECORDS
                            + " ADD COLUMN imported INTEGER NOT NULL DEFAULT 0");
            // 旧版本没有可靠的来源字段。空白的新建 PDF 与导入 PDF 都可能没有
            // editable_text，不能据此推断，否则会错误锁定用户新建的文档。
            // 升级后新导入的记录会明确写入 imported=1。
        }
    }

    public synchronized long addCategory(@NonNull String name) {
        ContentValues values = new ContentValues();
        values.put("name", name.trim());
        values.put("modified_at", System.currentTimeMillis());
        return getWritableDatabase().insertOrThrow(TABLE_CATEGORIES, null, values);
    }

    public synchronized boolean renameCategory(long categoryId, @NonNull String name) {
        if (categoryId <= 0L) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.put("name", name.trim());
        values.put("modified_at", System.currentTimeMillis());
        return getWritableDatabase().update(
                TABLE_CATEGORIES,
                values,
                "_id=?",
                new String[]{String.valueOf(categoryId)}) > 0;
    }

    @NonNull
    public synchronized List<RecordCategory> queryCategories() {
        List<RecordCategory> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                TABLE_CATEGORIES,
                new String[]{"_id", "name", "modified_at"},
                "_id>0",
                null,
                null,
                null,
                "modified_at DESC, _id DESC")) {
            while (cursor.moveToNext()) {
                result.add(new RecordCategory(
                        cursor.getLong(0),
                        cursor.getString(1),
                        cursor.getLong(2)));
            }
        }
        return result;
    }

    public synchronized long insertRecord(
            @NonNull String name,
            @NonNull String kind,
            @NonNull String format,
            @NonNull String mimeType,
            @NonNull String filePath,
            long categoryId,
            long durationMs,
            @Nullable String editableText) {
        return insertRecord(
                name,
                kind,
                format,
                mimeType,
                filePath,
                categoryId,
                durationMs,
                editableText,
                false);
    }

    public synchronized long insertRecord(
            @NonNull String name,
            @NonNull String kind,
            @NonNull String format,
            @NonNull String mimeType,
            @NonNull String filePath,
            long categoryId,
            long durationMs,
            @Nullable String editableText,
            boolean imported) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("name", name);
        values.put("kind", kind);
        values.put("format", format);
        values.put("mime_type", mimeType);
        values.put("file_path", filePath);
        values.put("category_id", Math.max(0L, categoryId));
        values.put("modified_at", now);
        values.put("duration_ms", Math.max(0L, durationMs));
        values.put("editable_text", editableText == null ? "" : editableText);
        values.put("imported", imported ? 1 : 0);
        return getWritableDatabase().insertOrThrow(TABLE_RECORDS, null, values);
    }

    @Nullable
    public synchronized FileRecordEntry getRecord(long recordId) {
        try (Cursor cursor = getReadableDatabase().query(
                TABLE_RECORDS,
                recordColumns(),
                "_id=?",
                new String[]{String.valueOf(recordId)},
                null,
                null,
                null)) {
            return cursor.moveToFirst() ? readRecord(cursor) : null;
        }
    }

    @NonNull
    public synchronized List<FileRecordEntry> queryRecords(
            @Nullable String kind,
            long categoryId) {
        List<String> selectionParts = new ArrayList<>();
        List<String> arguments = new ArrayList<>();
        if (kind != null && !kind.trim().isEmpty()) {
            selectionParts.add("kind=?");
            arguments.add(kind);
        }
        if (categoryId == -1L) {
            selectionParts.add("category_id=0");
        } else if (categoryId > 0L) {
            selectionParts.add("category_id=?");
            arguments.add(String.valueOf(categoryId));
        }
        String selection = selectionParts.isEmpty()
                ? null : android.text.TextUtils.join(" AND ", selectionParts);
        String[] selectionArgs = arguments.isEmpty()
                ? null : arguments.toArray(new String[0]);

        List<FileRecordEntry> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                TABLE_RECORDS,
                recordSummaryColumns(),
                selection,
                selectionArgs,
                null,
                null,
                "modified_at DESC, _id DESC")) {
            while (cursor.moveToNext()) {
                result.add(readRecordSummary(cursor));
            }
        }
        return result;
    }

    public synchronized boolean updateRecordNameAndPath(
            long recordId,
            @NonNull String name,
            @NonNull String filePath) {
        ContentValues values = new ContentValues();
        values.put("name", name);
        values.put("file_path", filePath);
        values.put("modified_at", System.currentTimeMillis());
        return updateRecord(recordId, values);
    }

    public synchronized boolean updateRecordCategory(long recordId, long categoryId) {
        ContentValues values = new ContentValues();
        values.put("category_id", Math.max(0L, categoryId));
        values.put("modified_at", System.currentTimeMillis());
        return updateRecord(recordId, values);
    }

    public synchronized boolean updateDocumentContent(
            long recordId,
            @NonNull String editableText) {
        ContentValues values = new ContentValues();
        values.put("editable_text", editableText);
        values.put("modified_at", System.currentTimeMillis());
        return updateRecord(recordId, values);
    }

    public synchronized boolean updateMediaAfterEdit(
            long recordId,
            @NonNull String name,
            @NonNull String mimeType,
            @NonNull String filePath,
            long durationMs) {
        ContentValues values = new ContentValues();
        values.put("name", name);
        values.put("mime_type", mimeType);
        values.put("file_path", filePath);
        values.put("duration_ms", Math.max(0L, durationMs));
        values.put("modified_at", System.currentTimeMillis());
        return updateRecord(recordId, values);
    }

    public synchronized boolean touchRecord(long recordId) {
        ContentValues values = new ContentValues();
        values.put("modified_at", System.currentTimeMillis());
        return updateRecord(recordId, values);
    }

    public synchronized boolean deleteRecord(long recordId) {
        return getWritableDatabase().delete(
                TABLE_RECORDS,
                "_id=?",
                new String[]{String.valueOf(recordId)}) > 0;
    }

    private boolean updateRecord(long recordId, ContentValues values) {
        return getWritableDatabase().update(
                TABLE_RECORDS,
                values,
                "_id=?",
                new String[]{String.valueOf(recordId)}) > 0;
    }

    private static String[] recordColumns() {
        return new String[]{
                "_id",
                "name",
                "kind",
                "format",
                "mime_type",
                "file_path",
                "category_id",
                "modified_at",
                "duration_ms",
                "editable_text",
                "imported"
        };
    }

    private static String[] recordSummaryColumns() {
        return new String[]{
                "_id",
                "name",
                "kind",
                "format",
                "mime_type",
                "file_path",
                "category_id",
                "modified_at",
                "duration_ms",
                "imported"
        };
    }

    private static FileRecordEntry readRecord(Cursor cursor) {
        return new FileRecordEntry(
                cursor.getLong(0),
                cursor.getString(1),
                cursor.getString(2),
                cursor.getString(3),
                cursor.getString(4),
                cursor.getString(5),
                cursor.getLong(6),
                cursor.getLong(7),
                cursor.getLong(8),
                cursor.getString(9),
                cursor.getInt(10) != 0);
    }

    private static FileRecordEntry readRecordSummary(Cursor cursor) {
        return new FileRecordEntry(
                cursor.getLong(0),
                cursor.getString(1),
                cursor.getString(2),
                cursor.getString(3),
                cursor.getString(4),
                cursor.getString(5),
                cursor.getLong(6),
                cursor.getLong(7),
                cursor.getLong(8),
                "",
                cursor.getInt(9) != 0);
    }
}
