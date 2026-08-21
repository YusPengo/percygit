package com.percy.typhoto;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** 文件记录列表中的一个持久化条目。 */
public final class FileRecordEntry {
    public static final String KIND_DOCUMENT = "document";
    public static final String KIND_AUDIO = "audio";
    public static final String KIND_VIDEO = "video";
    public static final String KIND_PHOTO = "photo";
    public static final String KIND_FILE = "file";

    public static final String FORMAT_DOCX = "docx";
    public static final String FORMAT_XLSX = "xlsx";
    public static final String FORMAT_PDF = "pdf";
    public static final String FORMAT_MARKDOWN = "md";
    public static final String FORMAT_AUDIO = "audio";
    public static final String FORMAT_VIDEO = "video";
    public static final String FORMAT_PHOTO = "photo";
    public static final String FORMAT_FILE = "file";

    private final long id;
    private final String name;
    private final String kind;
    private final String format;
    private final String mimeType;
    private final String filePath;
    private final long categoryId;
    private final long modifiedAt;
    private final long durationMs;
    private final String editableText;
    private final boolean imported;

    public FileRecordEntry(
            long id,
            @NonNull String name,
            @NonNull String kind,
            @NonNull String format,
            @NonNull String mimeType,
            @NonNull String filePath,
            long categoryId,
            long modifiedAt,
            long durationMs,
            @Nullable String editableText) {
        this(
                id,
                name,
                kind,
                format,
                mimeType,
                filePath,
                categoryId,
                modifiedAt,
                durationMs,
                editableText,
                false);
    }

    public FileRecordEntry(
            long id,
            @NonNull String name,
            @NonNull String kind,
            @NonNull String format,
            @NonNull String mimeType,
            @NonNull String filePath,
            long categoryId,
            long modifiedAt,
            long durationMs,
            @Nullable String editableText,
            boolean imported) {
        this.id = id;
        this.name = name;
        this.kind = kind;
        this.format = format;
        this.mimeType = mimeType;
        this.filePath = filePath;
        this.categoryId = categoryId;
        this.modifiedAt = modifiedAt;
        this.durationMs = durationMs;
        this.editableText = editableText == null ? "" : editableText;
        this.imported = imported;
    }

    public long getId() {
        return id;
    }

    @NonNull
    public String getName() {
        return name;
    }

    @NonNull
    public String getKind() {
        return kind;
    }

    @NonNull
    public String getFormat() {
        return format;
    }

    @NonNull
    public String getMimeType() {
        return mimeType;
    }

    @NonNull
    public String getFilePath() {
        return filePath;
    }

    public long getCategoryId() {
        return categoryId;
    }

    public long getModifiedAt() {
        return modifiedAt;
    }

    public long getDurationMs() {
        return durationMs;
    }

    @NonNull
    public String getEditableText() {
        return editableText;
    }

    public boolean isImported() {
        return imported;
    }

    public boolean isDocument() {
        return KIND_DOCUMENT.equals(kind);
    }

    public boolean isAudio() {
        return KIND_AUDIO.equals(kind);
    }

    public boolean isVideo() {
        return KIND_VIDEO.equals(kind);
    }

    public boolean isPhoto() {
        return KIND_PHOTO.equals(kind);
    }

    public boolean isGenericFile() {
        return KIND_FILE.equals(kind);
    }
}
