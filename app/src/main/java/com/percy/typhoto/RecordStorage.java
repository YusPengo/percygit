package com.percy.typhoto;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 文件记录的单一存储入口。所有受管文件均复制到 files/file_records，
 * 数据库只保存经过根目录校验的绝对路径。
 */
public final class RecordStorage {
    /** 必须与 AndroidManifest 中 FileProvider 的 ${applicationId}.files 保持一致。 */
    public static final String FILE_PROVIDER_AUTHORITY_SUFFIX = ".files";

    private static final String ROOT_DIRECTORY = "file_records";
    private static final String DOCUMENT_DIRECTORY = "documents";
    private static final String AUDIO_DIRECTORY = "audio";
    private static final String VIDEO_DIRECTORY = "video";
    private static final String PHOTO_DIRECTORY = "photo";
    private static final String OTHER_DIRECTORY = "other";
    private static final String EDIT_DIRECTORY = "editing";
    private static final String DELETE_RECOVERY_DIRECTORY = ".deletion-recovery";
    private static final String DELETE_TOMBSTONE_PREFIX = ".delete-";
    private static final Pattern DELETE_TOMBSTONE_PATTERN = Pattern.compile(
            "^\\.delete-([1-9][0-9]*)-([0-9]+)-([0-9]+)\\.tmp$");
    private static final int COPY_BUFFER_SIZE = 64 * 1024;
    private static final int MAX_FILE_NAME_LENGTH = 120;

    private static final String MIME_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String MIME_XLSX =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String MIME_PDF = "application/pdf";
    private static final String MIME_MARKDOWN = "text/markdown";

    private static final Pattern INVALID_FILE_NAME =
            Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");
    private static final Pattern SAFE_EXTENSION =
            Pattern.compile("[A-Za-z0-9]{1,10}");
    private static final Set<String> KNOWN_RECORD_EXTENSIONS = new HashSet<>(Arrays.asList(
            "docx", "xlsx", "pdf", "md", "markdown",
            "mp3", "m4a", "aac", "wav", "ogg", "flac", "amr", "opus",
            "mp4", "mov", "mkv", "webm", "3gp", "m4v", "avi",
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif"));
    private static final Set<String> AUDIO_EXTENSIONS = new HashSet<>(Arrays.asList(
            "mp3", "m4a", "aac", "wav", "ogg", "flac", "amr", "opus"));
    private static final Set<String> VIDEO_EXTENSIONS = new HashSet<>(Arrays.asList(
            "mp4", "mov", "mkv", "webm", "3gp", "m4v", "avi"));
    private static final Set<String> PHOTO_EXTENSIONS = new HashSet<>(Arrays.asList(
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif"));

    private RecordStorage() {
    }

    /**
     * 根据 MIME 和扩展名推断类型并导入。仅接受 DOCX、XLSX、PDF、音频和视频。
     */
    @NonNull
    public static FileRecordEntry importRecord(
            @NonNull Context context,
            @NonNull Uri sourceUri,
            long categoryId) throws IOException {
        return importRecord(context, sourceUri, null, categoryId);
    }

    /**
     * 导入并校验预期类型。expectedKind 可为 document、audio、video 或 null。
     */
    @NonNull
    public static FileRecordEntry importRecord(
            @NonNull Context context,
            @NonNull Uri sourceUri,
            @Nullable String expectedKind,
            long categoryId) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        String sourceName = readDisplayName(resolver, sourceUri);
        String sourceMime = readMimeType(resolver, sourceUri);
        SourceDescription description = describeSource(sourceName, sourceMime);
        if (expectedKind != null
                && !expectedKind.trim().isEmpty()
                && !description.kind.equals(expectedKind)) {
            throw new IOException("所选文件不是要求的记录类型");
        }

        File directory = directoryForKind(context, description.kind);
        String importedName = normalizeImportedName(
                sourceName, description.extension, description.defaultBaseName());
        File target = uniqueFile(directory, importedName);
        File staging = File.createTempFile(".import-", ".tmp", directory);
        boolean published = false;
        try {
            try (InputStream input = resolver.openInputStream(sourceUri)) {
                if (input == null) {
                    throw new IOException("无法打开所选文件");
                }
                copyToFile(input, staging);
            } catch (SecurityException error) {
                throw new IOException("没有读取所选文件的权限", error);
            }
            requireNonEmpty(staging);

            String editableText = "";
            if (FileRecordEntry.KIND_DOCUMENT.equals(description.kind)) {
                if (!SimpleDocumentCodec.validate(staging, description.format)) {
                    throw new IOException("文档内容损坏或格式不受支持");
                }
                if (!FileRecordEntry.FORMAT_PDF.equals(description.format)) {
                    editableText = SimpleDocumentCodec.read(staging, description.format);
                }
            } else if (FileRecordEntry.KIND_AUDIO.equals(description.kind)
                    || FileRecordEntry.KIND_VIDEO.equals(description.kind)) {
                validateMediaTracks(staging, description.kind);
            } else if (FileRecordEntry.KIND_PHOTO.equals(description.kind)) {
                validatePhoto(staging);
            }

            long durationMs = FileRecordEntry.KIND_AUDIO.equals(description.kind)
                    || FileRecordEntry.KIND_VIDEO.equals(description.kind)
                    ? readDurationMs(staging) : 0L;
            atomicMove(staging, target, false);
            published = true;
            target.setLastModified(System.currentTimeMillis());

            long recordId;
            try {
                recordId = FileRecordDatabase.getInstance(context).insertRecord(
                        target.getName(),
                        description.kind,
                        description.format,
                        description.mimeType,
                         target.getAbsolutePath(),
                         categoryId,
                         durationMs,
                         editableText,
                         true);
            } catch (RuntimeException error) {
                deleteQuietly(target);
                throw new IOException("无法保存文件记录索引", error);
            }
            return requireRecord(context, recordId);
        } finally {
            if (!published) {
                deleteQuietly(staging);
            }
        }
    }

    @NonNull
    public static FileRecordEntry createDocument(
            @NonNull Context context,
            @NonNull String format,
            @NonNull String requestedName,
            long categoryId) throws IOException {
        return createDocument(context, format, requestedName, categoryId, "");
    }

    @NonNull
    public static FileRecordEntry createDocument(
            @NonNull Context context,
            @NonNull String format,
            @NonNull String requestedName,
            long categoryId,
            @Nullable String initialText) throws IOException {
        String normalizedFormat = normalizeDocumentFormat(format);
        String extension = normalizedFormat;
        String defaultBase = defaultDocumentBaseName(normalizedFormat);
        String baseName = requestedBaseName(requestedName, extension, defaultBase, false);
        File directory = directoryForKind(context, FileRecordEntry.KIND_DOCUMENT);
        File target = uniqueFile(directory, baseName + "." + extension);
        File staging = File.createTempFile(".create-", ".tmp", directory);
        boolean published = false;
        String safeText = initialText == null ? "" : initialText;
        try {
            SimpleDocumentCodec.write(
                    staging, normalizedFormat, baseName, safeText);
            requireNonEmpty(staging);
            if (!SimpleDocumentCodec.validate(staging, normalizedFormat)) {
                throw new IOException("新建文档校验失败");
            }
            atomicMove(staging, target, false);
            published = true;
            target.setLastModified(System.currentTimeMillis());

            long recordId;
            try {
                recordId = FileRecordDatabase.getInstance(context).insertRecord(
                        target.getName(),
                        FileRecordEntry.KIND_DOCUMENT,
                        normalizedFormat,
                        documentMimeType(normalizedFormat),
                        target.getAbsolutePath(),
                        categoryId,
                        0L,
                        safeText);
            } catch (RuntimeException error) {
                deleteQuietly(target);
                throw new IOException("无法保存新建文档索引", error);
            }
            return requireRecord(context, recordId);
        } finally {
            if (!published) {
                deleteQuietly(staging);
            }
        }
    }

    /**
     * 将内置编辑文本重新编码为原格式，并以同目录原子移动替换原文档。
     */
    @NonNull
    public static synchronized FileRecordEntry saveDocument(
            @NonNull Context context,
            @NonNull FileRecordEntry entry,
            @NonNull String editableText) throws IOException {
        FileRecordEntry current = requireRecord(context, entry.getId());
        if (!current.isDocument()) {
            throw new IOException("该记录不是文档");
        }
        if (current.isImported()
                && FileRecordEntry.FORMAT_PDF.equals(current.getFormat())) {
            throw new IOException("导入 PDF 为只读文件，不能编辑或覆盖保存");
        }
        File target = requireManagedFile(context, current);
        String format = normalizeDocumentFormat(current.getFormat());
        File staging = File.createTempFile(".document-", ".tmp", target.getParentFile());
        File backup = File.createTempFile(".backup-", ".tmp", target.getParentFile());
        boolean targetReplaced = false;
        boolean databaseUpdated = false;
        try {
            copyFile(target, backup);
            SimpleDocumentCodec.write(
                    staging,
                    format,
                    stripExtension(current.getName()),
                    editableText);
            requireNonEmpty(staging);
            if (!SimpleDocumentCodec.validate(staging, format)) {
                throw new IOException("编辑后的文档校验失败");
            }
            atomicMove(staging, target, true);
            targetReplaced = true;
            target.setLastModified(System.currentTimeMillis());

            try {
                databaseUpdated = FileRecordDatabase.getInstance(context)
                        .updateDocumentContent(current.getId(), editableText);
            } catch (RuntimeException error) {
                throw new IOException("无法更新文档记录", error);
            }
            if (!databaseUpdated) {
                throw new IOException("文件记录已不存在");
            }
            return requireRecord(context, current.getId());
        } catch (IOException error) {
            if (targetReplaced && !databaseUpdated) {
                try {
                    atomicMove(backup, target, true);
                } catch (IOException rollbackError) {
                    error.addSuppressed(rollbackError);
                    // 回滚失败时保留备份文件，避免进一步丢失原始媒体。
                    backup = null;
                }
            }
            throw error;
        } finally {
            deleteQuietly(staging);
            deleteQuietly(backup);
        }
    }

    /**
     * 改名只允许修改主文件名；已有扩展名始终保留。
     */
    @NonNull
    public static synchronized FileRecordEntry renameRecord(
            @NonNull Context context,
            @NonNull FileRecordEntry entry,
            @NonNull String requestedName) throws IOException {
        FileRecordEntry current = requireRecord(context, entry.getId());
        File source = requireManagedFile(context, current);
        String extension = extensionForEntry(current, source);
        String baseName = requestedBaseName(requestedName, extension, "", true);
        String displayName = baseName + "." + extension;
        File destination = checkedChild(context, new File(source.getParentFile(), displayName));

        if (source.getCanonicalFile().equals(destination.getCanonicalFile())) {
            if (!FileRecordDatabase.getInstance(context).updateRecordNameAndPath(
                    current.getId(), displayName, destination.getAbsolutePath())) {
                throw new IOException("文件记录已不存在");
            }
            return requireRecord(context, current.getId());
        }
        if (destination.exists()) {
            throw new IOException("同一目录已存在同名文件");
        }

        atomicMove(source, destination, false);
        boolean updated = false;
        try {
            updated = FileRecordDatabase.getInstance(context).updateRecordNameAndPath(
                    current.getId(), displayName, destination.getAbsolutePath());
            if (!updated) {
                throw new IOException("文件记录已不存在");
            }
            destination.setLastModified(System.currentTimeMillis());
            return requireRecord(context, current.getId());
        } catch (IOException | RuntimeException error) {
            if (!updated && destination.exists()) {
                try {
                    atomicMove(destination, source, false);
                } catch (IOException rollbackError) {
                    error.addSuppressed(rollbackError);
                }
            }
            if (error instanceof IOException) {
                throw (IOException) error;
            }
            throw new IOException("无法更新重命名记录", error);
        }
    }

    /** 将记录内容复制到 ACTION_CREATE_DOCUMENT 返回的目标 URI。 */
    public static void exportRecord(
            @NonNull Context context,
            @NonNull FileRecordEntry entry,
            @NonNull Uri destinationUri) throws IOException {
        File source = requireManagedFile(context, entry);
        ContentResolver resolver = context.getContentResolver();
        try (InputStream input = new FileInputStream(source);
             OutputStream output = resolver.openOutputStream(destinationUri, "w")) {
            if (output == null) {
                throw new IOException("无法打开导出位置");
            }
            copyStreams(input, output);
            output.flush();
        } catch (SecurityException error) {
            throw new IOException("系统拒绝写入导出位置", error);
        }
    }

    /**
     * 删除受管记录。文件先原子移动到专用恢复目录，数据库删除失败时再恢复原文件。
     */
    public static synchronized void deleteRecord(
            @NonNull Context context,
            @NonNull FileRecordEntry entry) throws IOException {
        FileRecordDatabase database = FileRecordDatabase.getInstance(context);
        FileRecordEntry current = database.getRecord(entry.getId());
        if (current == null) {
            return;
        }
        recoverInterruptedDeletes(context);
        current = database.getRecord(entry.getId());
        if (current == null) {
            return;
        }
        File source = requireManagedFile(context, current);
        File tombstone = uniqueDeleteTombstone(
                ensureDirectory(new File(
                        rootDirectory(context),
                        DELETE_RECOVERY_DIRECTORY)),
                current.getId());
        boolean moved = false;
        boolean databaseDeleted = false;
        try {
            atomicMove(source, tombstone, true);
            moved = true;
            try {
                databaseDeleted = database.deleteRecord(current.getId());
            } catch (RuntimeException error) {
                throw new IOException("无法删除文件记录索引", error);
            }
            if (!databaseDeleted) {
                throw new IOException("文件记录已不存在");
            }
        } catch (IOException error) {
            if (moved && !databaseDeleted && tombstone.exists()) {
                try {
                    atomicMove(tombstone, source, false);
                    moved = false;
                } catch (IOException rollbackError) {
                    error.addSuppressed(rollbackError);
                }
            }
            throw error;
        } finally {
            if (databaseDeleted || !moved) {
                deleteQuietly(tombstone);
            }
        }
    }

    /**
     * 对账上次进程中断留下的删除墓碑：数据库记录仍在时恢复原文件，
     * 数据库记录已删除时清理墓碑。
     */
    public static synchronized void recoverInterruptedDeletes(
            @NonNull Context context) throws IOException {
        File root = rootDirectory(context);
        File recoveryDirectory = ensureDirectory(
                new File(root, DELETE_RECOVERY_DIRECTORY));
        recoverInterruptedDeletes(
                context,
                FileRecordDatabase.getInstance(context),
                recoveryDirectory);
    }

    @NonNull
    public static Uri contentUri(
            @NonNull Context context,
            @NonNull FileRecordEntry entry) throws IOException {
        return contentUri(context, requireManagedFile(context, entry));
    }

    @NonNull
    public static Uri contentUri(
            @NonNull Context context,
            @NonNull File file) throws IOException {
        File managed = checkedChild(context, file);
        if (!managed.isFile()) {
            throw new IOException("记录文件不存在");
        }
        try {
            return FileProvider.getUriForFile(
                    context,
                    context.getPackageName() + FILE_PROVIDER_AUTHORITY_SUFFIX,
                    managed);
        } catch (IllegalArgumentException error) {
            throw new IOException("FileProvider 未包含文件记录目录", error);
        }
    }

    @NonNull
    public static Uri getContentUri(
            @NonNull Context context,
            @NonNull FileRecordEntry entry) throws IOException {
        return contentUri(context, entry);
    }

    /** 为音视频编辑器提供受管临时输出文件。 */
    @NonNull
    public static File createMediaEditTemp(
            @NonNull Context context,
            @NonNull FileRecordEntry entry) throws IOException {
        if (!entry.isAudio() && !entry.isVideo()) {
            throw new IOException("仅音频或视频记录可创建媒体编辑临时文件");
        }
        File managedSource = requireManagedFile(context, entry);
        String extension = entry.isAudio()
                ? "m4a"
                : extensionForEntry(entry, managedSource);
        File directory = ensureDirectory(new File(rootDirectory(context), EDIT_DIRECTORY));
        File target = File.createTempFile(
                ".record-" + Math.max(0L, entry.getId()) + "-",
                "." + extension,
                directory);
        if (!target.delete()) {
            throw new IOException("无法准备媒体编辑输出路径");
        }
        return target;
    }

    /**
     * 从编辑器临时文件流式复制到目标同目录，再用 ATOMIC_MOVE 原子替换。
     */
    @NonNull
    public static synchronized FileRecordEntry replaceMediaAtomically(
            @NonNull Context context,
            @NonNull FileRecordEntry entry,
            @NonNull File editedFile,
            @Nullable String mimeType) throws IOException {
        if (!editedFile.isFile()) {
            throw new IOException("编辑结果文件不存在");
        }
        try (InputStream input = new FileInputStream(editedFile)) {
            return replaceMediaFromStream(context, entry, input, mimeType);
        }
    }

    /**
     * Camera/VideoEditor 返回 content URI 后使用；不会把外部 URI 直接写入数据库。
     */
    @NonNull
    public static synchronized FileRecordEntry replaceMediaFromUri(
            @NonNull Context context,
            @NonNull FileRecordEntry entry,
            @NonNull Uri editedUri,
            @Nullable String mimeType) throws IOException {
        try (InputStream input = context.getContentResolver().openInputStream(editedUri)) {
            if (input == null) {
                throw new IOException("无法打开媒体编辑结果");
            }
            return replaceMediaFromStream(context, entry, input, mimeType);
        } catch (SecurityException error) {
            throw new IOException("没有读取媒体编辑结果的权限", error);
        }
    }

    /** 使用标注编辑器输出的图片原子替换原照片记录。 */
    @NonNull
    public static synchronized FileRecordEntry replacePhotoFromUri(
            @NonNull Context context,
            @NonNull FileRecordEntry entry,
            @NonNull Uri editedUri) throws IOException {
        FileRecordEntry current = requireRecord(context, entry.getId());
        if (!current.isPhoto()) {
            throw new IOException("该记录不是照片");
        }
        File target = requireManagedFile(context, current);
        File staging = File.createTempFile(".photo-", ".tmp", target.getParentFile());
        File backup = File.createTempFile(".photo-backup-", ".tmp", target.getParentFile());
        boolean targetReplaced = false;
        boolean databaseUpdated = false;
        try {
            copyFile(target, backup);
            try (InputStream input = context.getContentResolver().openInputStream(editedUri)) {
                if (input == null) {
                    throw new IOException("无法打开照片编辑结果");
                }
                copyToFile(input, staging);
            } catch (SecurityException error) {
                throw new IOException("没有读取照片编辑结果的权限", error);
            }
            requireNonEmpty(staging);
            validatePhoto(staging);
            atomicMove(staging, target, true);
            targetReplaced = true;
            target.setLastModified(System.currentTimeMillis());
            databaseUpdated = FileRecordDatabase.getInstance(context)
                    .touchRecord(current.getId());
            if (!databaseUpdated) {
                throw new IOException("照片已替换，但文件记录已不存在");
            }
            return requireRecord(context, current.getId());
        } catch (IOException | RuntimeException error) {
            if (targetReplaced && !databaseUpdated && backup.isFile()) {
                try {
                    atomicMove(backup, target, true);
                } catch (IOException rollbackError) {
                    error.addSuppressed(rollbackError);
                }
            }
            if (error instanceof IOException) {
                throw (IOException) error;
            }
            throw new IOException("无法安全保存照片编辑结果", error);
        } finally {
            deleteQuietly(staging);
            deleteQuietly(backup);
        }
    }

    @NonNull
    public static File getFile(
            @NonNull Context context,
            @NonNull FileRecordEntry entry) throws IOException {
        return requireManagedFile(context, entry);
    }

    public static long readDurationMs(@NonNull File file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            return parseDuration(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (RuntimeException ignored) {
            return 0L;
        } finally {
            releaseRetriever(retriever);
        }
    }

    public static long readDurationMs(
            @NonNull Context context,
            @NonNull Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            return parseDuration(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (RuntimeException ignored) {
            return 0L;
        } finally {
            releaseRetriever(retriever);
        }
    }

    @NonNull
    public static File rootDirectory(@NonNull Context context) throws IOException {
        return ensureDirectory(new File(context.getFilesDir(), ROOT_DIRECTORY));
    }

    @NonNull
    private static File uniqueDeleteTombstone(
            @NonNull File directory,
            long recordId) throws IOException {
        long timestamp = System.currentTimeMillis();
        for (int index = 0; index < 10_000; index++) {
            File candidate = new File(
                    directory,
                    DELETE_TOMBSTONE_PREFIX
                            + recordId
                            + "-"
                            + timestamp
                            + "-"
                            + index
                            + ".tmp");
            if (!candidate.exists()) {
                return candidate.getCanonicalFile();
            }
        }
        throw new IOException("无法创建删除恢复文件");
    }

    private static void recoverInterruptedDeletes(
            @NonNull Context context,
            @NonNull FileRecordDatabase database,
            @NonNull File directory) throws IOException {
        File[] children;
        try {
            children = directory.listFiles();
        } catch (SecurityException error) {
            throw new IOException("无法读取记录目录", error);
        }
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                continue;
            }
            long recordId = deleteTombstoneRecordId(child.getName());
            if (recordId <= 0L) {
                continue;
            }
            File tombstone = checkedChild(context, child);
            FileRecordEntry current = database.getRecord(recordId);
            if (current == null) {
                if (tombstone.exists() && !tombstone.delete()) {
                    throw new IOException("无法清理已删除记录的恢复文件");
                }
                continue;
            }
            File target = checkedChild(context, new File(current.getFilePath()));
            if (target.isFile()) {
                if (tombstone.exists() && !tombstone.delete()) {
                    throw new IOException("无法清理重复的删除恢复文件");
                }
            } else {
                ensureDirectory(target.getParentFile());
                atomicMove(tombstone, target, false);
            }
        }
    }

    private static long deleteTombstoneRecordId(@NonNull String name) {
        java.util.regex.Matcher matcher = DELETE_TOMBSTONE_PATTERN.matcher(name);
        if (!matcher.matches()) {
            return -1L;
        }
        try {
            return Long.parseLong(matcher.group(1));
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    @NonNull
    private static FileRecordEntry replaceMediaFromStream(
            Context context,
            FileRecordEntry entry,
            InputStream editedInput,
            @Nullable String mimeType) throws IOException {
        FileRecordEntry current = requireRecord(context, entry.getId());
        if (!current.isAudio() && !current.isVideo()) {
            throw new IOException("该记录不是音频或视频");
        }
        File target = requireManagedFile(context, current);
        File staging = File.createTempFile(".media-", ".tmp", target.getParentFile());
        String safeMime = mimeType == null || mimeType.trim().isEmpty()
                ? current.getMimeType() : mimeType.trim();
        String currentExtension = extensionForEntry(current, target);
        String outputExtension = preferredMediaExtension(
                safeMime, current.isAudio(), currentExtension);
        boolean extensionChanged =
                !currentExtension.equalsIgnoreCase(outputExtension);
        File destination = extensionChanged
                ? uniqueFile(
                target.getParentFile(),
                stripExtension(target.getName()) + "." + outputExtension)
                : target;
        File backup = extensionChanged
                ? null
                : File.createTempFile(".media-backup-", ".tmp", target.getParentFile());
        boolean replaced = false;
        boolean databaseUpdated = false;
        try {
            if (backup != null) {
                copyFile(target, backup);
            }
            copyToFile(editedInput, staging);
            requireNonEmpty(staging);
            validateMediaTracks(
                    staging,
                    current.isAudio()
                            ? FileRecordEntry.KIND_AUDIO
                            : FileRecordEntry.KIND_VIDEO);
            long durationMs = readDurationMs(staging);
            atomicMove(staging, destination, !extensionChanged);
            replaced = true;
            destination.setLastModified(System.currentTimeMillis());

            try {
                databaseUpdated = FileRecordDatabase.getInstance(context).updateMediaAfterEdit(
                        current.getId(),
                        destination.getName(),
                        safeMime,
                        destination.getAbsolutePath(),
                        durationMs);
            } catch (RuntimeException error) {
                throw new IOException("媒体已替换，但无法更新记录索引", error);
            }
            if (!databaseUpdated) {
                throw new IOException("媒体已替换，但文件记录已不存在");
            }
            if (extensionChanged) {
                deleteQuietly(target);
            }
            return requireRecord(context, current.getId());
        } catch (IOException | RuntimeException error) {
            if (replaced
                    && !databaseUpdated
                    && !extensionChanged
                    && backup != null
                    && backup.isFile()) {
                try {
                    atomicMove(backup, target, true);
                } catch (IOException rollbackError) {
                    error.addSuppressed(rollbackError);
                }
            }
            if (error instanceof IOException) {
                throw (IOException) error;
            }
            throw new IOException("无法安全保存媒体编辑结果", error);
        } finally {
            if (!replaced) {
                deleteQuietly(staging);
            } else if (extensionChanged && !databaseUpdated) {
                // 扩展名变化时旧文件尚未动过，可安全删除未入库的新结果。
                deleteQuietly(destination);
            }
            deleteQuietly(backup);
        }
    }

    @NonNull
    private static SourceDescription describeSource(
            @Nullable String sourceName,
            @Nullable String sourceMime) throws IOException {
        String extension = extensionOf(sourceName).toLowerCase(Locale.ROOT);
        String mime = sourceMime == null
                ? "" : sourceMime.trim().toLowerCase(Locale.ROOT);

        if (MIME_DOCX.equals(mime)) {
            return new SourceDescription(
                    FileRecordEntry.KIND_DOCUMENT,
                    FileRecordEntry.FORMAT_DOCX,
                    MIME_DOCX,
                    "docx");
        }
        if (MIME_XLSX.equals(mime)) {
            return new SourceDescription(
                    FileRecordEntry.KIND_DOCUMENT,
                    FileRecordEntry.FORMAT_XLSX,
                    MIME_XLSX,
                    "xlsx");
        }
        if (MIME_PDF.equals(mime)) {
            return new SourceDescription(
                    FileRecordEntry.KIND_DOCUMENT,
                    FileRecordEntry.FORMAT_PDF,
                    MIME_PDF,
                    "pdf");
        }
        if (MIME_MARKDOWN.equals(mime) || "text/x-markdown".equals(mime)) {
            return new SourceDescription(
                    FileRecordEntry.KIND_DOCUMENT,
                    FileRecordEntry.FORMAT_MARKDOWN,
                    MIME_MARKDOWN,
                    "md");
        }
        if (mime.startsWith("audio/")) {
            String safeExtension = mediaExtension(extension, mime, true);
            return new SourceDescription(
                    FileRecordEntry.KIND_AUDIO,
                    FileRecordEntry.FORMAT_AUDIO,
                    mime.isEmpty() ? mimeForExtension(safeExtension, "audio/mpeg") : mime,
                    safeExtension);
        }
        if (mime.startsWith("video/")) {
            String safeExtension = mediaExtension(extension, mime, false);
            return new SourceDescription(
                    FileRecordEntry.KIND_VIDEO,
                    FileRecordEntry.FORMAT_VIDEO,
                    mime.isEmpty() ? mimeForExtension(safeExtension, "video/mp4") : mime,
                    safeExtension);
        }
        if (mime.startsWith("image/")) {
            String safeExtension = imageExtension(extension, mime);
            return new SourceDescription(
                    FileRecordEntry.KIND_PHOTO,
                    FileRecordEntry.FORMAT_PHOTO,
                    mimeForExtension(safeExtension, "image/jpeg"),
                    safeExtension);
        }
        if ("docx".equals(extension)) {
            return new SourceDescription(
                    FileRecordEntry.KIND_DOCUMENT,
                    FileRecordEntry.FORMAT_DOCX,
                    MIME_DOCX,
                    "docx");
        }
        if ("xlsx".equals(extension)) {
            return new SourceDescription(
                    FileRecordEntry.KIND_DOCUMENT,
                    FileRecordEntry.FORMAT_XLSX,
                    MIME_XLSX,
                    "xlsx");
        }
        if ("pdf".equals(extension)) {
            return new SourceDescription(
                    FileRecordEntry.KIND_DOCUMENT,
                    FileRecordEntry.FORMAT_PDF,
                    MIME_PDF,
                    "pdf");
        }
        if ("md".equals(extension) || "markdown".equals(extension)) {
            return new SourceDescription(
                    FileRecordEntry.KIND_DOCUMENT,
                    FileRecordEntry.FORMAT_MARKDOWN,
                    MIME_MARKDOWN,
                    "md");
        }
        if (AUDIO_EXTENSIONS.contains(extension)) {
            String safeExtension = mediaExtension(extension, mime, true);
            return new SourceDescription(
                    FileRecordEntry.KIND_AUDIO,
                    FileRecordEntry.FORMAT_AUDIO,
                    mimeForExtension(safeExtension, "audio/mpeg"),
                    safeExtension);
        }
        if (VIDEO_EXTENSIONS.contains(extension)) {
            String safeExtension = mediaExtension(extension, mime, false);
            return new SourceDescription(
                    FileRecordEntry.KIND_VIDEO,
                    FileRecordEntry.FORMAT_VIDEO,
                    mimeForExtension(safeExtension, "video/mp4"),
                    safeExtension);
        }
        if (PHOTO_EXTENSIONS.contains(extension)) {
            String safeExtension = imageExtension(extension, mime);
            return new SourceDescription(
                    FileRecordEntry.KIND_PHOTO,
                    FileRecordEntry.FORMAT_PHOTO,
                    mimeForExtension(safeExtension, "image/jpeg"),
                    safeExtension);
        }
        String safeExtension = genericExtension(extension, mime);
        return new SourceDescription(
                FileRecordEntry.KIND_FILE,
                FileRecordEntry.FORMAT_FILE,
                mime.isEmpty() ? "application/octet-stream" : mime,
                safeExtension);
    }

    private static void validatePhoto(File file) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            throw new IOException("所选文件不包含有效图片");
        }
    }

    private static String imageExtension(String extension, String mime) {
        String normalized = extension.toLowerCase(Locale.ROOT);
        if (PHOTO_EXTENSIONS.contains(normalized)) {
            return normalized;
        }
        String inferred = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        if (inferred != null
                && PHOTO_EXTENSIONS.contains(inferred.toLowerCase(Locale.ROOT))) {
            return inferred.toLowerCase(Locale.ROOT);
        }
        return "jpg";
    }

    private static String genericExtension(String extension, String mime) {
        if (SAFE_EXTENSION.matcher(extension).matches()) {
            return extension.toLowerCase(Locale.ROOT);
        }
        String inferred = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        if (inferred != null && SAFE_EXTENSION.matcher(inferred).matches()) {
            return inferred.toLowerCase(Locale.ROOT);
        }
        return "bin";
    }

    private static void validateMediaTracks(File file, String expectedKind)
            throws IOException {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String hasAudio = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
            String hasVideo = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
            if (FileRecordEntry.KIND_AUDIO.equals(expectedKind)) {
                if (!"yes".equalsIgnoreCase(hasAudio)
                        || "yes".equalsIgnoreCase(hasVideo)) {
                    throw new IOException("所选文件不包含有效的纯音频轨道");
                }
            } else if (FileRecordEntry.KIND_VIDEO.equals(expectedKind)
                    && !"yes".equalsIgnoreCase(hasVideo)) {
                throw new IOException("所选文件不包含有效的视频轨道");
            }
        } catch (RuntimeException error) {
            throw new IOException("无法解析所选音视频文件", error);
        } finally {
            releaseRetriever(retriever);
        }
    }

    private static String mediaExtension(
            String extension,
            String mime,
            boolean audio) {
        Set<String> supported = audio ? AUDIO_EXTENSIONS : VIDEO_EXTENSIONS;
        if (supported.contains(extension.toLowerCase(Locale.ROOT))) {
            return extension.toLowerCase(Locale.ROOT);
        }
        String inferred = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        if (inferred != null && SAFE_EXTENSION.matcher(inferred).matches()) {
            return inferred.toLowerCase(Locale.ROOT);
        }
        return audio ? "m4a" : "mp4";
    }

    private static String preferredMediaExtension(
            String mimeType,
            boolean audio,
            String fallback) {
        String mime = mimeType == null
                ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
        String extension;
        if (audio) {
            if ("audio/mp4".equals(mime) || "audio/x-m4a".equals(mime)) {
                extension = "m4a";
            } else if ("audio/mpeg".equals(mime)) {
                extension = "mp3";
            } else if ("audio/wav".equals(mime)
                    || "audio/x-wav".equals(mime)
                    || "audio/wave".equals(mime)) {
                extension = "wav";
            } else {
                extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            }
            return extension != null
                    && AUDIO_EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT))
                    ? extension.toLowerCase(Locale.ROOT)
                    : fallback;
        }
        if ("video/mp4".equals(mime)) {
            extension = "mp4";
        } else if ("video/quicktime".equals(mime)) {
            extension = "mov";
        } else if ("video/x-matroska".equals(mime)) {
            extension = "mkv";
        } else {
            extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        }
        return extension != null
                && VIDEO_EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT))
                ? extension.toLowerCase(Locale.ROOT)
                : fallback;
    }

    @NonNull
    private static File directoryForKind(Context context, String kind) throws IOException {
        String directoryName;
        if (FileRecordEntry.KIND_DOCUMENT.equals(kind)) {
            directoryName = DOCUMENT_DIRECTORY;
        } else if (FileRecordEntry.KIND_AUDIO.equals(kind)) {
            directoryName = AUDIO_DIRECTORY;
        } else if (FileRecordEntry.KIND_VIDEO.equals(kind)) {
            directoryName = VIDEO_DIRECTORY;
        } else if (FileRecordEntry.KIND_PHOTO.equals(kind)) {
            directoryName = PHOTO_DIRECTORY;
        } else if (FileRecordEntry.KIND_FILE.equals(kind)) {
            directoryName = OTHER_DIRECTORY;
        } else {
            throw new IOException("不支持的文件记录类型");
        }
        return ensureDirectory(new File(rootDirectory(context), directoryName));
    }

    @NonNull
    private static File requireManagedFile(
            Context context,
            FileRecordEntry entry) throws IOException {
        File file = checkedChild(context, new File(entry.getFilePath()));
        if (!file.isFile()) {
            throw new IOException("记录文件不存在");
        }
        return file;
    }

    @NonNull
    private static File checkedChild(Context context, File candidate) throws IOException {
        File root = rootDirectory(context).getCanonicalFile();
        File checked = candidate.getCanonicalFile();
        String rootPrefix = root.getPath() + File.separator;
        if (!checked.getPath().startsWith(rootPrefix)) {
            throw new IOException("文件路径超出记录目录");
        }
        return checked;
    }

    @NonNull
    private static File ensureDirectory(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("无法创建记录目录");
        }
        return directory.getCanonicalFile();
    }

    @NonNull
    private static File uniqueFile(File directory, String requestedName) throws IOException {
        File first = new File(directory, requestedName);
        if (!first.exists()) {
            return first.getCanonicalFile();
        }
        String extension = extensionOf(requestedName);
        String suffix = extension.isEmpty() ? "" : "." + extension;
        String base = suffix.isEmpty()
                ? requestedName : requestedName.substring(0, requestedName.length() - suffix.length());
        for (int index = 1; index < 10_000; index++) {
            File candidate = new File(directory, base + " (" + index + ")" + suffix);
            if (!candidate.exists()) {
                return candidate.getCanonicalFile();
            }
        }
        throw new IOException("无法生成不重复的文件名");
    }

    private static String normalizeImportedName(
            @Nullable String sourceName,
            String extension,
            String fallbackBase) {
        String candidate = sourceName == null ? "" : sourceName.trim();
        candidate = INVALID_FILE_NAME.matcher(candidate).replaceAll("_");
        String suppliedExtension = extensionOf(candidate);
        if (!suppliedExtension.isEmpty()) {
            candidate = candidate.substring(
                    0, candidate.length() - suppliedExtension.length() - 1);
        }
        candidate = trimProblematicName(candidate);
        if (candidate.isEmpty()) {
            candidate = fallbackBase;
        }
        int maximumBaseLength = Math.max(
                1, MAX_FILE_NAME_LENGTH - extension.length() - 1);
        if (candidate.length() > maximumBaseLength) {
            candidate = candidate.substring(0, maximumBaseLength).trim();
        }
        return candidate + "." + extension;
    }

    private static String requestedBaseName(
            String requestedName,
            String retainedExtension,
            String fallbackBase,
            boolean rejectEmpty) throws IOException {
        String value = requestedName.trim();
        String suppliedExtension = extensionOf(value);
        if (suppliedExtension.equalsIgnoreCase(retainedExtension)) {
            value = value.substring(
                    0, value.length() - suppliedExtension.length() - 1).trim();
        } else if (!suppliedExtension.isEmpty()
                && KNOWN_RECORD_EXTENSIONS.contains(
                suppliedExtension.toLowerCase(Locale.ROOT))) {
            throw new IOException("文件扩展名不可修改，将保留 ." + retainedExtension);
        }
        if (INVALID_FILE_NAME.matcher(value).find()) {
            throw new IOException("文件名包含非法字符");
        }
        value = trimProblematicName(value);
        if (value.isEmpty()) {
            if (rejectEmpty || fallbackBase.isEmpty()) {
                throw new IOException("文件名不能为空");
            }
            value = fallbackBase;
        }
        int maximumBaseLength = Math.max(
                1, MAX_FILE_NAME_LENGTH - retainedExtension.length() - 1);
        if (value.length() > maximumBaseLength) {
            throw new IOException("文件名不得超过 " + maximumBaseLength + " 个字符");
        }
        return value;
    }

    private static String trimProblematicName(String value) {
        String result = value == null ? "" : value.trim();
        while (result.endsWith(".") || result.endsWith(" ")) {
            result = result.substring(0, result.length() - 1).trim();
        }
        return ".".equals(result) || "..".equals(result) ? "" : result;
    }

    private static String extensionForEntry(
            FileRecordEntry entry,
            File file) throws IOException {
        String extension = extensionOf(file.getName());
        if (extension.isEmpty()) {
            extension = entry.isDocument()
                    ? normalizeDocumentFormat(entry.getFormat())
                    : entry.isAudio() ? "m4a"
                    : entry.isVideo() ? "mp4"
                    : entry.isPhoto() ? "jpg" : "bin";
        }
        if (!SAFE_EXTENSION.matcher(extension).matches()) {
            throw new IOException("记录文件扩展名无效");
        }
        return extension.toLowerCase(Locale.ROOT);
    }

    private static String normalizeDocumentFormat(String format) throws IOException {
        String value = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith(".")) {
            value = value.substring(1);
        }
        if (!FileRecordEntry.FORMAT_DOCX.equals(value)
                && !FileRecordEntry.FORMAT_XLSX.equals(value)
                && !FileRecordEntry.FORMAT_PDF.equals(value)
                && !FileRecordEntry.FORMAT_MARKDOWN.equals(value)) {
            throw new IOException("仅支持 DOCX、XLSX、PDF 和 Markdown 文档");
        }
        return value;
    }

    private static String defaultDocumentBaseName(String format) {
        if (FileRecordEntry.FORMAT_DOCX.equals(format)) {
            return "新建Word文档";
        }
        if (FileRecordEntry.FORMAT_XLSX.equals(format)) {
            return "新建Excel文档";
        }
        if (FileRecordEntry.FORMAT_MARKDOWN.equals(format)) {
            return "新建Markdown文档";
        }
        return "新建PDF文档";
    }

    private static String documentMimeType(String format) {
        if (FileRecordEntry.FORMAT_DOCX.equals(format)) {
            return MIME_DOCX;
        }
        if (FileRecordEntry.FORMAT_XLSX.equals(format)) {
            return MIME_XLSX;
        }
        if (FileRecordEntry.FORMAT_MARKDOWN.equals(format)) {
            return MIME_MARKDOWN;
        }
        return MIME_PDF;
    }

    private static String mimeForExtension(String extension, String fallback) {
        String mime = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(extension.toLowerCase(Locale.ROOT));
        return mime == null || mime.trim().isEmpty() ? fallback : mime;
    }

    @Nullable
    private static String readDisplayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(
                uri,
                new String[]{OpenableColumns.DISPLAY_NAME},
                null,
                null,
                null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    return cursor.getString(index);
                }
            }
        } catch (RuntimeException ignored) {
            // MIME 和 URI 仍可用于后续校验；名称会使用安全默认值。
        }
        return uri.getLastPathSegment();
    }

    @Nullable
    private static String readMimeType(ContentResolver resolver, Uri uri) {
        try {
            return resolver.getType(uri);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static void requireNonEmpty(File file) throws IOException {
        if (!file.isFile() || file.length() <= 0L) {
            throw new IOException("文件内容为空");
        }
    }

    private static void copyFile(File source, File target) throws IOException {
        try (InputStream input = new FileInputStream(source)) {
            copyToFile(input, target);
        }
    }

    private static void copyToFile(InputStream input, File target) throws IOException {
        try (FileOutputStream output = new FileOutputStream(target, false)) {
            copyStreams(input, output);
            output.flush();
            output.getFD().sync();
        }
    }

    private static void copyStreams(InputStream input, OutputStream output)
            throws IOException {
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
                throw new IOException("文件操作已取消");
            }
            output.write(buffer, 0, read);
        }
    }

    private static void atomicMove(File source, File target, boolean replace)
            throws IOException {
        try {
            if (replace) {
                Files.move(
                        source.toPath(),
                        target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(
                        source.toPath(),
                        target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE);
            }
        } catch (AtomicMoveNotSupportedException error) {
            throw new IOException("设备文件系统不支持安全的原子文件替换", error);
        }
    }

    @NonNull
    private static FileRecordEntry requireRecord(Context context, long recordId)
            throws IOException {
        FileRecordEntry result = FileRecordDatabase.getInstance(context).getRecord(recordId);
        if (result == null) {
            throw new IOException("无法读取已保存的文件记录");
        }
        return result;
    }

    private static long parseDuration(@Nullable String value) {
        if (value == null || value.trim().isEmpty()) {
            return 0L;
        }
        try {
            return Math.max(0L, Long.parseLong(value));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static void releaseRetriever(MediaMetadataRetriever retriever) {
        try {
            retriever.release();
        } catch (Exception ignored) {
            // 释放失败不覆盖已获得的时长或原始异常。
        }
    }

    private static String extensionOf(@Nullable String name) {
        if (name == null) {
            return "";
        }
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        int dot = name.lastIndexOf('.');
        if (dot <= slash || dot <= 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1);
    }

    private static String stripExtension(String name) {
        String extension = extensionOf(name);
        return extension.isEmpty()
                ? name
                : name.substring(0, name.length() - extension.length() - 1);
    }

    private static void deleteQuietly(@Nullable File file) {
        if (file != null && file.exists()) {
            // 临时文件清理失败不应覆盖直接业务异常。
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static final class SourceDescription {
        private final String kind;
        private final String format;
        private final String mimeType;
        private final String extension;

        private SourceDescription(
                String kind,
                String format,
                String mimeType,
                String extension) {
            this.kind = kind;
            this.format = format;
            this.mimeType = mimeType;
            this.extension = extension;
        }

        private String defaultBaseName() {
            if (FileRecordEntry.KIND_DOCUMENT.equals(kind)) {
                return defaultDocumentBaseName(format);
            }
            if (FileRecordEntry.KIND_AUDIO.equals(kind)) {
                return "导入语音";
            }
            if (FileRecordEntry.KIND_VIDEO.equals(kind)) {
                return "导入视频";
            }
            if (FileRecordEntry.KIND_PHOTO.equals(kind)) {
                return "导入照片";
            }
            return "导入文件";
        }
    }
}
