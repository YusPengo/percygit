package com.percy.typhoto;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

public final class ScanDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "ty_scan_records.db";
    private static final int DATABASE_VERSION = 3;
    private static final String FILE_SELECT =
            "SELECT f.*,COUNT(e._id) AS barcode_count," +
                    "COALESCE(SUM(e.quantity),0) AS total_quantity," +
                    "COALESCE(SUM(e.weight),0) AS total_weight," +
                    "(SELECT COUNT(*) FROM scan_document_pages p WHERE p.file_id=f._id) AS page_count " +
                    "FROM scan_files f LEFT JOIN scan_entries e ON e.file_id=f._id ";

    public ScanDatabase(Context context) {
        super(context.getApplicationContext(), DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE scan_files (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "parent_id INTEGER NOT NULL DEFAULT 0," +
                "name TEXT NOT NULL," +
                "type INTEGER NOT NULL," +
                "creator TEXT NOT NULL," +
                "created_at INTEGER NOT NULL," +
                "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE scan_entries (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "file_id INTEGER NOT NULL," +
                "content TEXT NOT NULL," +
                "format TEXT NOT NULL," +
                "quantity INTEGER NOT NULL DEFAULT 1," +
                "weight REAL NOT NULL DEFAULT 0," +
                "created_at INTEGER NOT NULL," +
                "updated_at INTEGER NOT NULL," +
                "note1 TEXT NOT NULL DEFAULT '',note2 TEXT NOT NULL DEFAULT ''," +
                "note3 TEXT NOT NULL DEFAULT '',note4 TEXT NOT NULL DEFAULT ''," +
                "note5 TEXT NOT NULL DEFAULT '',custom_fields TEXT NOT NULL DEFAULT ''," +
                "photo_uri TEXT NOT NULL DEFAULT ''," +
                "FOREIGN KEY(file_id) REFERENCES scan_files(_id) ON DELETE CASCADE," +
                "UNIQUE(file_id,content))");
        db.execSQL("CREATE TABLE scan_blocklist (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "content TEXT NOT NULL UNIQUE," +
                "created_at INTEGER NOT NULL)");
        createEventTable(db);
        createDocumentPageTable(db);
        db.execSQL("CREATE INDEX scan_files_parent ON scan_files(parent_id,updated_at)");
        db.execSQL("CREATE INDEX scan_entries_file ON scan_entries(file_id,updated_at)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) createEventTable(db);
        if (oldVersion < 3) createDocumentPageTable(db);
    }

    public long createFile(long parentId, String name, int type) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("parent_id", Math.max(0, parentId));
        values.put("name", clean(name, type == ScanRecordFile.TYPE_FOLDER
                ? "新建文件夹" : type == ScanRecordFile.TYPE_OCR_DOCUMENT
                ? "OCR扫描文档" : "扫码记录"));
        values.put("type", type);
        values.put("creator", "本机用户");
        values.put("created_at", now);
        values.put("updated_at", now);
        return getWritableDatabase().insertOrThrow("scan_files", null, values);
    }

    public ScanRecordFile getFile(long id) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                FILE_SELECT + "WHERE f._id=? GROUP BY f._id",
                new String[]{String.valueOf(id)})) {
            return cursor.moveToFirst() ? readFile(cursor) : null;
        }
    }

    public List<ScanRecordFile> queryFiles(long parentId, String query, boolean descending) {
        String term = query == null ? "" : query.trim();
        List<ScanRecordFile> result = new ArrayList<>();
        String sql = FILE_SELECT +
                "WHERE f.parent_id=? AND (?='' OR f.name LIKE ? ESCAPE '\\' OR EXISTS(" +
                "SELECT 1 FROM scan_entries x WHERE x.file_id=f._id AND x.content LIKE ? ESCAPE '\\') OR EXISTS(" +
                "SELECT 1 FROM scan_document_pages p WHERE p.file_id=f._id AND p.ocr_text LIKE ? ESCAPE '\\')) " +
                "GROUP BY f._id ORDER BY f.type=" + ScanRecordFile.TYPE_FOLDER + " DESC,f.created_at " +
                (descending ? "DESC" : "ASC");
        String like = "%" + escapeLike(term) + "%";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql,
                new String[]{String.valueOf(parentId), term, like, like, like})) {
            while (cursor.moveToNext()) result.add(readFile(cursor));
        }
        return result;
    }

    public void renameFile(long id, String name) {
        ContentValues values = new ContentValues();
        values.put("name", clean(name, "扫码记录"));
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("scan_files", values, "_id=?", new String[]{String.valueOf(id)});
    }

    public void deleteFile(long id) {
        getWritableDatabase().delete("scan_files", "_id=?", new String[]{String.valueOf(id)});
    }

    public long addDocumentPage(long fileId, String imagePath, String ocrText) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            int position = 0;
            try (Cursor cursor = db.rawQuery(
                    "SELECT COALESCE(MAX(position),-1)+1 FROM scan_document_pages WHERE file_id=?",
                    new String[]{String.valueOf(fileId)})) {
                if (cursor.moveToFirst()) position = cursor.getInt(0);
            }
            long now = System.currentTimeMillis();
            ContentValues values = new ContentValues();
            values.put("file_id", fileId);
            values.put("image_path", clean(imagePath, ""));
            values.put("ocr_text", ocrText == null ? "" : ocrText.trim());
            values.put("position", position);
            values.put("created_at", now);
            long id = db.insertOrThrow("scan_document_pages", null, values);
            ContentValues touch = new ContentValues();
            touch.put("updated_at", now);
            db.update("scan_files", touch, "_id=?", new String[]{String.valueOf(fileId)});
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    public List<ScanDocumentPage> queryDocumentPages(long fileId) {
        List<ScanDocumentPage> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "scan_document_pages", null, "file_id=?",
                new String[]{String.valueOf(fileId)}, null, null, "position,_id")) {
            while (cursor.moveToNext()) result.add(readDocumentPage(cursor));
        }
        return result;
    }

    public void updateDocumentPageText(long pageId, String text) {
        ContentValues values = new ContentValues();
        values.put("ocr_text", text == null ? "" : text.trim());
        SQLiteDatabase db = getWritableDatabase();
        db.update(
                "scan_document_pages", values, "_id=?", new String[]{String.valueOf(pageId)});
        touchDocumentFileForPage(db, pageId);
    }

    public void moveDocumentPage(long fileId, long pageId, int direction) {
        if (direction == 0) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            int current = -1;
            try (Cursor cursor = db.query("scan_document_pages", new String[]{"position"},
                    "_id=? AND file_id=?", new String[]{String.valueOf(pageId), String.valueOf(fileId)},
                    null, null, null, "1")) {
                if (cursor.moveToFirst()) current = cursor.getInt(0);
            }
            if (current < 0) return;
            String comparison = direction < 0 ? "position<?" : "position>?";
            String order = direction < 0 ? "position DESC" : "position ASC";
            long otherId = -1;
            int otherPosition = -1;
            try (Cursor cursor = db.query("scan_document_pages", new String[]{"_id", "position"},
                    "file_id=? AND " + comparison,
                    new String[]{String.valueOf(fileId), String.valueOf(current)},
                    null, null, order, "1")) {
                if (cursor.moveToFirst()) {
                    otherId = cursor.getLong(0);
                    otherPosition = cursor.getInt(1);
                }
            }
            if (otherId > 0) {
                ContentValues first = new ContentValues();
                first.put("position", otherPosition);
                db.update("scan_document_pages", first, "_id=?", new String[]{String.valueOf(pageId)});
                ContentValues second = new ContentValues();
                second.put("position", current);
                db.update("scan_document_pages", second, "_id=?", new String[]{String.valueOf(otherId)});
                ContentValues touch = new ContentValues();
                touch.put("updated_at", System.currentTimeMillis());
                db.update("scan_files", touch, "_id=?", new String[]{String.valueOf(fileId)});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void deleteDocumentPage(long pageId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long fileId = -1;
            try (Cursor cursor = db.query("scan_document_pages", new String[]{"file_id"},
                    "_id=?", new String[]{String.valueOf(pageId)}, null, null, null, "1")) {
                if (cursor.moveToFirst()) fileId = cursor.getLong(0);
            }
            db.delete("scan_document_pages", "_id=?", new String[]{String.valueOf(pageId)});
            if (fileId > 0) {
                normalizeDocumentPositions(db, fileId);
                ContentValues touch = new ContentValues();
                touch.put("updated_at", System.currentTimeMillis());
                db.update("scan_files", touch, "_id=?", new String[]{String.valueOf(fileId)});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public ScanEntry addScan(long fileId, String content, String format, boolean autoCount) {
        String safeContent = clean(content, "");
        if (safeContent.isEmpty()) return null;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ScanEntry existing = findEntry(db, fileId, safeContent);
            long now = System.currentTimeMillis();
            if (existing == null) {
                ContentValues values = new ContentValues();
                values.put("file_id", fileId);
                values.put("content", safeContent);
                values.put("format", clean(format, "UNKNOWN"));
                values.put("quantity", 1);
                values.put("created_at", now);
                values.put("updated_at", now);
                long id = db.insertOrThrow("scan_entries", null, values);
                existing = getEntry(db, id);
            } else if (autoCount) {
                ContentValues values = new ContentValues();
                values.put("quantity", existing.quantity + 1);
                values.put("updated_at", now);
                db.update("scan_entries", values, "_id=?", new String[]{String.valueOf(existing.id)});
                existing.quantity++;
                existing.updatedAt = now;
            }
            ContentValues touch = new ContentValues();
            touch.put("updated_at", now);
            db.update("scan_files", touch, "_id=?", new String[]{String.valueOf(fileId)});
            if (existing != null) {
                ContentValues event = new ContentValues();
                event.put("entry_id", existing.id);
                event.put("file_id", fileId);
                event.put("source", clean(format, "UNKNOWN"));
                event.put("scanned_at", now);
                db.insertOrThrow("scan_events", null, event);
            }
            db.setTransactionSuccessful();
            return existing;
        } finally {
            db.endTransaction();
        }
    }

    public ScanEntry getEntry(long id) {
        return getEntry(getReadableDatabase(), id);
    }

    public List<ScanEntry> queryEntries(long fileId, boolean descending) {
        List<ScanEntry> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("scan_entries", null,
                "file_id=?", new String[]{String.valueOf(fileId)}, null, null,
                "updated_at " + (descending ? "DESC" : "ASC"))) {
            while (cursor.moveToNext()) result.add(readEntry(cursor));
        }
        return result;
    }

    public void saveEntry(ScanEntry entry) {
        ContentValues values = new ContentValues();
        values.put("content", clean(entry.content, ""));
        values.put("quantity", Math.max(1, entry.quantity));
        values.put("weight", Math.max(0, entry.weight));
        values.put("note1", clean(entry.note1, ""));
        values.put("note2", clean(entry.note2, ""));
        values.put("note3", clean(entry.note3, ""));
        values.put("note4", clean(entry.note4, ""));
        values.put("note5", clean(entry.note5, ""));
        values.put("custom_fields", clean(entry.customFields, ""));
        values.put("photo_uri", clean(entry.photoUri, ""));
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("scan_entries", values, "_id=?", new String[]{String.valueOf(entry.id)});
        touchFile(entry.fileId);
    }

    public void deleteEntry(long id) {
        ScanEntry entry = getEntry(id);
        getWritableDatabase().delete("scan_entries", "_id=?", new String[]{String.valueOf(id)});
        if (entry != null) touchFile(entry.fileId);
    }

    public void clearEntries(long fileId) {
        getWritableDatabase().delete("scan_entries", "file_id=?", new String[]{String.valueOf(fileId)});
        touchFile(fileId);
    }

    public boolean isBlocked(String content) {
        try (Cursor cursor = getReadableDatabase().query("scan_blocklist", new String[]{"_id"},
                "content=?", new String[]{content}, null, null, null, "1")) {
            return cursor.moveToFirst();
        }
    }

    public void addBlocked(String content) {
        String safe = clean(content, "");
        if (safe.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("content", safe);
        values.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("scan_blocklist", null, values, SQLiteDatabase.CONFLICT_IGNORE);
    }

    public void removeBlocked(String content) {
        getWritableDatabase().delete("scan_blocklist", "content=?", new String[]{content});
    }

    public List<String> queryBlocked() {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("scan_blocklist", new String[]{"content"},
                null, null, null, null, "created_at DESC")) {
            while (cursor.moveToNext()) result.add(cursor.getString(0));
        }
        return result;
    }

    public List<ScanEvent> queryEvents(long entryId) {
        List<ScanEvent> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("scan_events", null, "entry_id=?",
                new String[]{String.valueOf(entryId)}, null, null, "scanned_at DESC")) {
            while (cursor.moveToNext()) {
                ScanEvent event = new ScanEvent();
                event.id = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
                event.entryId = cursor.getLong(cursor.getColumnIndexOrThrow("entry_id"));
                event.source = cursor.getString(cursor.getColumnIndexOrThrow("source"));
                event.scannedAt = cursor.getLong(cursor.getColumnIndexOrThrow("scanned_at"));
                result.add(event);
            }
        }
        return result;
    }

    private void touchFile(long fileId) {
        ContentValues values = new ContentValues();
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("scan_files", values, "_id=?", new String[]{String.valueOf(fileId)});
    }

    private static ScanRecordFile readFile(Cursor cursor) {
        ScanRecordFile file = new ScanRecordFile();
        file.id = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
        file.parentId = cursor.getLong(cursor.getColumnIndexOrThrow("parent_id"));
        file.name = cursor.getString(cursor.getColumnIndexOrThrow("name"));
        file.type = cursor.getInt(cursor.getColumnIndexOrThrow("type"));
        file.creator = cursor.getString(cursor.getColumnIndexOrThrow("creator"));
        file.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
        file.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        file.barcodeCount = cursor.getInt(cursor.getColumnIndexOrThrow("barcode_count"));
        file.totalQuantity = cursor.getInt(cursor.getColumnIndexOrThrow("total_quantity"));
        file.totalWeight = cursor.getDouble(cursor.getColumnIndexOrThrow("total_weight"));
        file.documentPageCount = cursor.getInt(cursor.getColumnIndexOrThrow("page_count"));
        return file;
    }

    private static ScanDocumentPage readDocumentPage(Cursor cursor) {
        ScanDocumentPage page = new ScanDocumentPage();
        page.id = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
        page.fileId = cursor.getLong(cursor.getColumnIndexOrThrow("file_id"));
        page.imagePath = cursor.getString(cursor.getColumnIndexOrThrow("image_path"));
        page.ocrText = cursor.getString(cursor.getColumnIndexOrThrow("ocr_text"));
        page.position = cursor.getInt(cursor.getColumnIndexOrThrow("position"));
        page.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
        return page;
    }

    private static ScanEntry readEntry(Cursor cursor) {
        ScanEntry entry = new ScanEntry();
        entry.id = cursor.getLong(cursor.getColumnIndexOrThrow("_id"));
        entry.fileId = cursor.getLong(cursor.getColumnIndexOrThrow("file_id"));
        entry.content = cursor.getString(cursor.getColumnIndexOrThrow("content"));
        entry.format = cursor.getString(cursor.getColumnIndexOrThrow("format"));
        entry.quantity = cursor.getInt(cursor.getColumnIndexOrThrow("quantity"));
        entry.weight = cursor.getDouble(cursor.getColumnIndexOrThrow("weight"));
        entry.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
        entry.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        entry.note1 = cursor.getString(cursor.getColumnIndexOrThrow("note1"));
        entry.note2 = cursor.getString(cursor.getColumnIndexOrThrow("note2"));
        entry.note3 = cursor.getString(cursor.getColumnIndexOrThrow("note3"));
        entry.note4 = cursor.getString(cursor.getColumnIndexOrThrow("note4"));
        entry.note5 = cursor.getString(cursor.getColumnIndexOrThrow("note5"));
        entry.customFields = cursor.getString(cursor.getColumnIndexOrThrow("custom_fields"));
        entry.photoUri = cursor.getString(cursor.getColumnIndexOrThrow("photo_uri"));
        return entry;
    }

    private static ScanEntry findEntry(SQLiteDatabase db, long fileId, String content) {
        try (Cursor cursor = db.query("scan_entries", null, "file_id=? AND content=?",
                new String[]{String.valueOf(fileId), content}, null, null, null, "1")) {
            return cursor.moveToFirst() ? readEntry(cursor) : null;
        }
    }

    private static ScanEntry getEntry(SQLiteDatabase db, long id) {
        try (Cursor cursor = db.query("scan_entries", null, "_id=?",
                new String[]{String.valueOf(id)}, null, null, null, "1")) {
            return cursor.moveToFirst() ? readEntry(cursor) : null;
        }
    }

    private static String clean(String value, String fallback) {
        String text = value == null ? "" : value.trim();
        return text.isEmpty() ? fallback : text;
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static void createEventTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS scan_events (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "entry_id INTEGER NOT NULL," +
                "file_id INTEGER NOT NULL," +
                "source TEXT NOT NULL," +
                "scanned_at INTEGER NOT NULL," +
                "FOREIGN KEY(entry_id) REFERENCES scan_entries(_id) ON DELETE CASCADE," +
                "FOREIGN KEY(file_id) REFERENCES scan_files(_id) ON DELETE CASCADE)");
        db.execSQL("CREATE INDEX IF NOT EXISTS scan_events_entry ON scan_events(entry_id,scanned_at)");
    }

    private static void createDocumentPageTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS scan_document_pages (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "file_id INTEGER NOT NULL," +
                "image_path TEXT NOT NULL," +
                "ocr_text TEXT NOT NULL DEFAULT ''," +
                "position INTEGER NOT NULL DEFAULT 0," +
                "created_at INTEGER NOT NULL," +
                "FOREIGN KEY(file_id) REFERENCES scan_files(_id) ON DELETE CASCADE)");
        db.execSQL("CREATE INDEX IF NOT EXISTS scan_document_pages_file " +
                "ON scan_document_pages(file_id,position)");
    }

    private static void touchDocumentFileForPage(SQLiteDatabase db, long pageId) {
        db.execSQL("UPDATE scan_files SET updated_at=? WHERE _id=(" +
                        "SELECT file_id FROM scan_document_pages WHERE _id=?)",
                new Object[]{System.currentTimeMillis(), pageId});
    }

    private static void normalizeDocumentPositions(SQLiteDatabase db, long fileId) {
        List<Long> ids = new ArrayList<>();
        try (Cursor cursor = db.query("scan_document_pages", new String[]{"_id"},
                "file_id=?", new String[]{String.valueOf(fileId)}, null, null,
                "position,_id")) {
            while (cursor.moveToNext()) ids.add(cursor.getLong(0));
        }
        for (int index = 0; index < ids.size(); index++) {
            ContentValues values = new ContentValues();
            values.put("position", index);
            db.update("scan_document_pages", values, "_id=?",
                    new String[]{String.valueOf(ids.get(index))});
        }
    }
}
