package com.percy.typhoto;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.zxing.BarcodeFormat;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ScanFileActivity extends AppCompatActivity {
    public static final String EXTRA_FILE_ID = "scan_file_id";
    private ScanDatabase database;
    private ScanRecordFile file;
    private ScanEntryAdapter adapter;
    private TextView summary;
    private TextView empty;
    private TextView filter;
    private TextView sortView;
    private boolean descending = true;
    private int timeFilterDays;
    private List<ScanEntry> visibleEntries = new ArrayList<>();
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ActivityResultLauncher<String> exportLauncher = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("text/csv"), this::writeCsv);

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scan_file);
        UiInsets.applySafeDrawing(findViewById(R.id.scan_file_root));
        database = new ScanDatabase(this);
        file = database.getFile(getIntent().getLongExtra(EXTRA_FILE_ID, -1));
        if (file == null || file.isFolder()) { finish(); return; }
        ((TextView) findViewById(R.id.scan_file_title)).setText(file.name);
        summary = findViewById(R.id.scan_file_summary);
        empty = findViewById(R.id.scan_file_empty);
        filter = findViewById(R.id.scan_file_filter);
        sortView = findViewById(R.id.scan_file_sort);
        RecyclerView list = findViewById(R.id.scan_file_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ScanEntryAdapter(file.type == ScanRecordFile.TYPE_WEIGHT, this::openDetail);
        list.setAdapter(adapter);
        findViewById(R.id.scan_file_back).setOnClickListener(view -> finish());
        findViewById(R.id.scan_file_export).setOnClickListener(view -> exportLauncher.launch(safeName(file.name) + ".csv"));
        findViewById(R.id.scan_file_clear).setOnClickListener(view -> clearAll());
        findViewById(R.id.scan_file_copy).setOnClickListener(view -> copyAll());
        findViewById(R.id.scan_file_photo).setOnClickListener(view -> savePhoto());
        findViewById(R.id.scan_file_generate).setOnClickListener(view -> batchGenerate());
        findViewById(R.id.scan_file_continue).setOnClickListener(view -> openScanner());
        sortView.setOnClickListener(view -> { descending = !descending; refresh(); });
        filter.setOnClickListener(view -> showFilter());
    }

    @Override protected void onResume() { super.onResume(); refresh(); }
    @Override protected void onDestroy() { ioExecutor.shutdown(); database.close(); super.onDestroy(); }

    private void refresh() {
        file = database.getFile(file.id);
        List<ScanEntry> all = database.queryEntries(file.id, descending);
        long threshold = timeFilterDays <= 0 ? 0 : System.currentTimeMillis() - timeFilterDays * 86_400_000L;
        visibleEntries = new ArrayList<>();
        for (ScanEntry entry : all) if (entry.updatedAt >= threshold) visibleEntries.add(entry);
        adapter.submit(visibleEntries);
        empty.setVisibility(visibleEntries.isEmpty() ? View.VISIBLE : View.GONE);
        summary.setText(file.type == ScanRecordFile.TYPE_WEIGHT
                ? getString(R.string.scan_weight_summary, file.barcodeCount, file.totalQuantity, file.totalWeight)
                : getString(R.string.scan_count_summary, file.barcodeCount, file.totalQuantity));
        sortView.setText(descending ? R.string.scan_sort_desc : R.string.scan_sort_asc);
        filter.setText(timeFilterDays == 0 ? getString(R.string.scan_filter_all)
                : "创建人：全部　时间：近 " + timeFilterDays + " 天");
    }

    private void showFilter() {
        String[] choices = {"全部时间", "今天", "近 7 天", "近 30 天"};
        new AlertDialog.Builder(this).setTitle("筛选更新时间").setSingleChoiceItems(choices,
                timeFilterDays == 0 ? 0 : timeFilterDays == 1 ? 1 : timeFilterDays == 7 ? 2 : 3,
                (dialog, which) -> { timeFilterDays = which == 0 ? 0 : which == 1 ? 1 : which == 2 ? 7 : 30; dialog.dismiss(); refresh(); })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void openScanner() {
        Intent intent = new Intent(this, BarcodeScannerActivity.class);
        intent.putExtra(BarcodeScannerActivity.EXTRA_FILE_ID, file.id);
        startActivity(intent);
    }

    private void openDetail(ScanEntry entry) {
        Intent intent = new Intent(this, ScanDetailActivity.class);
        intent.putExtra(ScanDetailActivity.EXTRA_ENTRY_ID, entry.id);
        startActivity(intent);
    }

    private void clearAll() {
        if (visibleEntries.isEmpty()) return;
        new AlertDialog.Builder(this).setMessage(R.string.scan_clear_confirm)
                .setPositiveButton(R.string.scan_clear, (dialog, which) -> { database.clearEntries(file.id); refresh(); })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void copyAll() {
        StringBuilder text = new StringBuilder();
        for (ScanEntry entry : visibleEntries) text.append(entry.content).append('\t').append(entry.quantity).append('\n');
        ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText(file.name, text.toString()));
        Toast.makeText(this, R.string.scan_copied, Toast.LENGTH_SHORT).show();
    }

    private void savePhoto() {
        List<ScanEntry> snapshot = new ArrayList<>(visibleEntries);
        ioExecutor.execute(() -> {
            try {
                ScanCodeGenerator.saveRecordSummary(this, file, snapshot);
                runOnUiThread(() -> Toast.makeText(this, R.string.scan_photo_saved, Toast.LENGTH_LONG).show());
            } catch (Exception error) {
                runOnUiThread(() -> Toast.makeText(this, getString(R.string.save_failed, error.getMessage()), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void batchGenerate() {
        if (visibleEntries.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle(R.string.scan_batch_generate)
                .setItems(new String[]{getString(R.string.scan_generate_barcode), getString(R.string.scan_generate_qr)},
                        (dialog, which) -> generateAll(which == 1)).show();
    }

    private void generateAll(boolean qr) {
        List<ScanEntry> snapshot = new ArrayList<>(visibleEntries);
        ioExecutor.execute(() -> {
            int success = 0;
            for (ScanEntry entry : snapshot) {
                try { ScanCodeGenerator.saveCode(this, entry.content, qr); success++; }
                catch (Exception ignored) { }
            }
            int count = success;
            runOnUiThread(() -> Toast.makeText(this, getString(R.string.scan_batch_saved, count), Toast.LENGTH_LONG).show());
        });
    }

    private void writeCsv(Uri uri) {
        if (uri == null) return;
        try (OutputStream output = getContentResolver().openOutputStream(uri, "w")) {
            if (output == null) throw new IllegalStateException("无法打开目标文件");
            StringBuilder csv = new StringBuilder("内容,格式,数量,重量,创建时间,修改时间,备注1,备注2,备注3,备注4,备注5\r\n");
            SimpleDateFormat date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
            for (ScanEntry e : visibleEntries) {
                csv.append(csv(e.content)).append(',').append(csv(e.format)).append(',').append(e.quantity).append(',')
                        .append(String.format(Locale.US, "%.3f", e.weight)).append(',')
                        .append(csv(date.format(new Date(e.createdAt)))).append(',').append(csv(date.format(new Date(e.updatedAt))))
                        .append(',').append(csv(e.note1)).append(',').append(csv(e.note2)).append(',').append(csv(e.note3))
                        .append(',').append(csv(e.note4)).append(',').append(csv(e.note5)).append("\r\n");
            }
            output.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
            output.write(csv.toString().getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, R.string.scan_export_success, Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            Toast.makeText(this, getString(R.string.scan_export_failed, error.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private static String csv(String value) { return "\"" + (value == null ? "" : value.replace("\"", "\"\"")) + "\""; }
    private static String safeName(String value) { return value.replaceAll("[\\\\/:*?\"<>|]", "_"); }
}
