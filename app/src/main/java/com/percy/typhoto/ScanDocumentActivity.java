package com.percy.typhoto;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** OCR 扫描文档册：连续拍摄、页面整理、文字校订、导出与分享。 */
public final class ScanDocumentActivity extends AppCompatActivity
        implements ScanDocumentPageAdapter.Listener {
    public static final String EXTRA_FILE_ID = "scan_document_file_id";

    private String pendingExportFormat;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ActivityResultLauncher<String[]> imagePicker = registerForActivityResult(
            new ActivityResultContracts.OpenMultipleDocuments(), this::startImport);
    private final ActivityResultLauncher<Intent> exportDestination = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                        && result.getData().getData() != null && pendingExportFormat != null) {
                    writeExport(result.getData().getData(), pendingExportFormat);
                }
                pendingExportFormat = null;
            });

    private ScanDatabase database;
    private ScanRecordFile file;
    private ScanDocumentPageAdapter adapter;
    private TextRecognizer recognizer;
    private TextView titleView;
    private TextView summaryView;
    private TextView emptyView;
    private TextView progressView;
    private long fileId;
    private boolean busy;
    private boolean destroyed;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scan_document);
        UiInsets.applySafeDrawing(findViewById(R.id.scan_document_root));

        fileId = getIntent().getLongExtra(EXTRA_FILE_ID, -1L);
        database = new ScanDatabase(this);
        file = database.getFile(fileId);
        if (file == null || !file.isOcrDocument()) {
            finish();
            return;
        }
        recognizer = TextRecognition.getClient(
                new ChineseTextRecognizerOptions.Builder().build());
        titleView = findViewById(R.id.scan_document_title);
        summaryView = findViewById(R.id.scan_document_summary);
        emptyView = findViewById(R.id.scan_document_empty);
        progressView = findViewById(R.id.scan_document_progress);
        RecyclerView list = findViewById(R.id.scan_document_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ScanDocumentPageAdapter(this);
        list.setAdapter(adapter);

        findViewById(R.id.scan_document_back).setOnClickListener(view -> finish());
        findViewById(R.id.scan_document_more).setOnClickListener(view -> showMoreMenu());
        findViewById(R.id.scan_document_capture).setOnClickListener(view -> openCapture());
        findViewById(R.id.scan_document_import).setOnClickListener(
                view -> imagePicker.launch(new String[]{"image/*"}));
        findViewById(R.id.scan_document_export).setOnClickListener(view -> showFormatMenu(false));
        findViewById(R.id.scan_document_share).setOnClickListener(view -> showFormatMenu(true));
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!busy && database != null) refresh();
    }

    private void refresh() {
        file = database.getFile(fileId);
        if (file == null) {
            finish();
            return;
        }
        List<ScanDocumentPage> pages = database.queryDocumentPages(fileId);
        int recognized = 0;
        for (ScanDocumentPage page : pages) {
            if (page.ocrText != null && !page.ocrText.trim().isEmpty()) recognized++;
        }
        titleView.setText(file.name);
        summaryView.setText(getString(
                R.string.scan_document_page_summary, pages.size(), recognized));
        adapter.submit(pages);
        emptyView.setVisibility(pages.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void openCapture() {
        Intent intent = new Intent(this, ScanDocumentCaptureActivity.class);
        intent.putExtra(ScanDocumentCaptureActivity.EXTRA_FILE_ID, fileId);
        startActivity(intent);
    }

    private void startImport(List<Uri> uris) {
        if (uris == null || uris.isEmpty() || busy) return;
        List<Uri> selected = new ArrayList<>(uris);
        setBusy(true, getString(R.string.scan_document_import_progress, 1, selected.size()));
        importAt(selected, 0, 0);
    }

    private void importAt(List<Uri> uris, int index, int added) {
        if (destroyed) return;
        if (index >= uris.size()) {
            setBusy(false, null);
            refresh();
            Toast.makeText(this, getString(R.string.scan_document_import_done, added),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        progressView.setText(getString(
                R.string.scan_document_import_progress, index + 1, uris.size()));
        ioExecutor.execute(() -> {
            try {
                File target = ScanDocumentStorage.importImage(this, fileId, uris.get(index));
                runOnUiThread(() -> recognizeImported(uris, index, added, target));
            } catch (Throwable error) {
                runOnUiThread(() -> importAt(uris, index + 1, added));
            }
        });
    }

    private void recognizeImported(List<Uri> uris, int index, int added, File target) {
        if (destroyed) {
            target.delete();
            return;
        }
        final InputImage image;
        try {
            image = InputImage.fromFilePath(this, Uri.fromFile(target));
        } catch (IOException error) {
            saveImported(uris, index, added, target, "");
            return;
        }
        recognizer.process(image)
                .addOnSuccessListener(ContextCompat.getMainExecutor(this), text ->
                        saveImported(uris, index, added, target, text.getText()))
                .addOnFailureListener(ContextCompat.getMainExecutor(this), error ->
                        saveImported(uris, index, added, target, ""));
    }

    private void saveImported(List<Uri> uris, int index, int added, File target, String text) {
        if (destroyed) {
            target.delete();
            return;
        }
        int nextAdded = added;
        try {
            database.addDocumentPage(fileId, target.getAbsolutePath(), text);
            nextAdded++;
        } catch (Throwable error) {
            target.delete();
        }
        importAt(uris, index + 1, nextAdded);
    }

    @Override
    public void onPreview(ScanDocumentPage page) {
        ImageView imageView = new ImageView(this);
        imageView.setAdjustViewBounds(true);
        imageView.setBackgroundColor(0xFF111111);
        imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int padding = Math.round(12 * getResources().getDisplayMetrics().density);
        imageView.setPadding(padding, padding, padding, padding);
        final Bitmap[] loaded = new Bitmap[1];
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.scan_document_page_number, page.position + 1))
                .setView(imageView)
                .setPositiveButton(R.string.confirm, null)
                .create();
        dialog.setOnDismissListener(unused -> {
            imageView.setImageDrawable(null);
            if (loaded[0] != null && !loaded[0].isRecycled()) loaded[0].recycle();
        });
        dialog.show();
        ioExecutor.execute(() -> {
            Bitmap bitmap = decodePreview(page.imagePath);
            runOnUiThread(() -> {
                if (!dialog.isShowing()) {
                    if (bitmap != null) bitmap.recycle();
                } else if (bitmap == null) {
                    Toast.makeText(this, R.string.scan_document_open_failed,
                            Toast.LENGTH_SHORT).show();
                } else {
                    loaded[0] = bitmap;
                    imageView.setImageBitmap(bitmap);
                }
            });
        });
    }

    @Override
    public void onEditText(ScanDocumentPage page) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(8);
        input.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        input.setText(page.ocrText == null ? "" : page.ocrText);
        input.setSelection(input.length());
        int padding = Math.round(18 * getResources().getDisplayMetrics().density);
        input.setPadding(padding, padding, padding, padding);
        new AlertDialog.Builder(this)
                .setTitle(R.string.scan_document_ocr_edit_title)
                .setView(input)
                .setPositiveButton(R.string.confirm, (dialog, which) -> {
                    database.updateDocumentPageText(page.id, input.getText().toString());
                    refresh();
                    Toast.makeText(this, R.string.scan_document_saved_text,
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    @Override
    public void onMove(ScanDocumentPage page, int direction) {
        database.moveDocumentPage(fileId, page.id, direction);
        refresh();
    }

    @Override
    public void onDelete(ScanDocumentPage page) {
        new AlertDialog.Builder(this)
                .setMessage(getString(R.string.scan_document_delete_page_confirm, page.position + 1))
                .setPositiveButton(R.string.scan_delete, (dialog, which) -> {
                    database.deleteDocumentPage(page.id);
                    ScanDocumentStorage.deletePage(page);
                    refresh();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showMoreMenu() {
        String[] items = {getString(R.string.scan_document_rename),
                getString(R.string.scan_document_ocr_retry), getString(R.string.scan_delete)};
        new AlertDialog.Builder(this).setTitle(file.name).setItems(items, (dialog, which) -> {
            if (which == 0) renameDocument();
            else if (which == 1) retryAllOcr();
            else deleteDocument();
        }).setNegativeButton(R.string.cancel, null).show();
    }

    private void renameDocument() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(file.name);
        input.setSelection(input.length());
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        input.setPadding(padding, 0, padding, 0);
        new AlertDialog.Builder(this).setTitle(R.string.scan_document_rename).setView(input)
                .setPositiveButton(R.string.confirm, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, R.string.name_empty, Toast.LENGTH_SHORT).show();
                    } else {
                        database.renameFile(fileId, name);
                        refresh();
                    }
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void deleteDocument() {
        new AlertDialog.Builder(this)
                .setMessage(getString(R.string.scan_document_delete_confirm, file.name))
                .setPositiveButton(R.string.scan_delete, (dialog, which) -> {
                    ScanDocumentStorage.deleteDocument(this, fileId);
                    database.deleteFile(fileId);
                    finish();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void retryAllOcr() {
        if (busy) return;
        List<ScanDocumentPage> pages = database.queryDocumentPages(fileId);
        if (pages.isEmpty()) {
            Toast.makeText(this, R.string.scan_document_no_pages, Toast.LENGTH_SHORT).show();
            return;
        }
        setBusy(true, getString(R.string.scan_document_ocr_retrying, 1, pages.size()));
        retryOcrAt(pages, 0);
    }

    private void retryOcrAt(List<ScanDocumentPage> pages, int index) {
        if (destroyed) return;
        if (index >= pages.size()) {
            setBusy(false, null);
            refresh();
            return;
        }
        progressView.setText(getString(
                R.string.scan_document_ocr_retrying, index + 1, pages.size()));
        ScanDocumentPage page = pages.get(index);
        final InputImage image;
        try {
            image = InputImage.fromFilePath(this, Uri.fromFile(new File(page.imagePath)));
        } catch (IOException error) {
            retryOcrAt(pages, index + 1);
            return;
        }
        recognizer.process(image)
                .addOnSuccessListener(ContextCompat.getMainExecutor(this), text -> {
                    database.updateDocumentPageText(page.id, text.getText());
                    retryOcrAt(pages, index + 1);
                })
                .addOnFailureListener(ContextCompat.getMainExecutor(this), error ->
                        retryOcrAt(pages, index + 1));
    }

    private void showFormatMenu(boolean share) {
        List<ScanDocumentPage> pages = database.queryDocumentPages(fileId);
        if (pages.isEmpty()) {
            Toast.makeText(this, R.string.scan_document_no_pages, Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = {getString(R.string.scan_document_format_pdf),
                getString(R.string.scan_document_format_docx),
                getString(R.string.scan_document_format_txt),
                getString(R.string.scan_document_format_zip)};
        String[] formats = {ScanDocumentStorage.FORMAT_PDF, ScanDocumentStorage.FORMAT_DOCX,
                ScanDocumentStorage.FORMAT_TXT, ScanDocumentStorage.FORMAT_ZIP};
        new AlertDialog.Builder(this).setTitle(R.string.scan_document_format_title)
                .setItems(labels, (dialog, which) -> {
                    if (share) shareDocument(formats[which]);
                    else chooseExportDestination(formats[which]);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void chooseExportDestination(String format) {
        pendingExportFormat = format;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(ScanDocumentStorage.mimeType(format));
        intent.putExtra(Intent.EXTRA_TITLE, safeFileName(file.name) + "." + format);
        exportDestination.launch(intent);
    }

    private void writeExport(Uri destination, String format) {
        setBusy(true, getString(R.string.scan_document_export));
        List<ScanDocumentPage> pages = database.queryDocumentPages(fileId);
        String documentName = file.name;
        ioExecutor.execute(() -> {
            try {
                File generated = ScanDocumentStorage.createExport(
                        this, documentName, format, pages);
                try (BufferedInputStream input = new BufferedInputStream(new FileInputStream(generated));
                     OutputStream raw = getContentResolver().openOutputStream(destination, "w")) {
                    if (raw == null) throw new IOException("无法写入所选位置");
                    try (BufferedOutputStream output = new BufferedOutputStream(raw)) {
                        byte[] buffer = new byte[32 * 1024];
                        int read;
                        while ((read = input.read(buffer)) >= 0) output.write(buffer, 0, read);
                    }
                }
                runOnUiThread(() -> {
                    setBusy(false, null);
                    Toast.makeText(this, R.string.scan_document_export_success,
                            Toast.LENGTH_SHORT).show();
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    setBusy(false, null);
                    Toast.makeText(this, getString(
                            R.string.scan_document_export_failed, message(error)), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void shareDocument(String format) {
        setBusy(true, getString(R.string.scan_document_share));
        List<ScanDocumentPage> pages = database.queryDocumentPages(fileId);
        String documentName = file.name;
        ioExecutor.execute(() -> {
            try {
                File generated = ScanDocumentStorage.createExport(
                        this, documentName, format, pages);
                Uri uri = FileProvider.getUriForFile(
                        this, getPackageName() + ".files", generated);
                runOnUiThread(() -> {
                    setBusy(false, null);
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType(ScanDocumentStorage.mimeType(format));
                    send.putExtra(Intent.EXTRA_STREAM, uri);
                    send.putExtra(Intent.EXTRA_SUBJECT, documentName);
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(send, getString(R.string.scan_document_share)));
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    setBusy(false, null);
                    Toast.makeText(this, getString(
                            R.string.scan_document_share_failed, message(error)), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void setBusy(boolean value, @Nullable String message) {
        busy = value;
        progressView.setVisibility(value ? View.VISIBLE : View.GONE);
        if (message != null) progressView.setText(message);
        findViewById(R.id.scan_document_capture).setEnabled(!value);
        findViewById(R.id.scan_document_import).setEnabled(!value);
        findViewById(R.id.scan_document_export).setEnabled(!value);
        findViewById(R.id.scan_document_share).setEnabled(!value);
    }

    private static Bitmap decodePreview(String path) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 1800) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(path, options);
    }

    @NonNull
    private static String safeFileName(String value) {
        String clean = value == null ? "OCR扫描文档" : value.trim();
        clean = clean.replaceAll("[\\\\/:*?\"<>|]", "_");
        return clean.isEmpty() ? "OCR扫描文档" : clean;
    }

    @NonNull
    private static String message(Throwable error) {
        String value = error == null ? null : error.getMessage();
        return value == null || value.trim().isEmpty() ? "未知错误" : value.trim();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (adapter != null) adapter.close();
        ioExecutor.shutdownNow();
        if (recognizer != null) recognizer.close();
        if (database != null) database.close();
        super.onDestroy();
    }
}
