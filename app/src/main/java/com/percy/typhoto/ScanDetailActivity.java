package com.percy.typhoto;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ScanDetailActivity extends AppCompatActivity {
    public static final String EXTRA_ENTRY_ID = "scan_entry_id";
    private ScanDatabase database;
    private ScanEntry entry;
    private ScanRecordFile file;
    private EditText content;
    private EditText quantity;
    private EditText weight;
    private final List<EditText> notes = new ArrayList<>();
    private LinearLayout customContainer;
    private ImageView photo;
    private EditText pendingScanTarget;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ActivityResultLauncher<Intent> scanFillLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null && pendingScanTarget != null) {
                    pendingScanTarget.setText(result.getData().getStringExtra(BarcodeScannerActivity.RESULT_CONTENT));
                }
                pendingScanTarget = null;
            });
    private final ActivityResultLauncher<String[]> photoPicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
                catch (SecurityException ignored) { }
                entry.photoUri = uri.toString();
                showPhoto();
            });

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scan_detail);
        UiInsets.applySafeDrawing(findViewById(R.id.scan_detail_root));
        database = new ScanDatabase(this);
        entry = database.getEntry(getIntent().getLongExtra(EXTRA_ENTRY_ID, -1));
        if (entry == null) { finish(); return; }
        file = database.getFile(entry.fileId);
        content = findViewById(R.id.scan_detail_content);
        quantity = findViewById(R.id.scan_detail_quantity);
        weight = findViewById(R.id.scan_detail_weight);
        customContainer = findViewById(R.id.scan_custom_container);
        photo = findViewById(R.id.scan_detail_photo);
        content.setText(entry.content);
        quantity.setText(String.valueOf(entry.quantity));
        weight.setText(String.format(Locale.US, "%.3f", entry.weight));
        weight.setVisibility(file != null && file.type == ScanRecordFile.TYPE_WEIGHT ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.scan_detail_format)).setText(entry.format);
        ((TextView) findViewById(R.id.scan_detail_time)).setText(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(entry.updatedAt)));
        createNotes();
        loadCustomFields();
        showPhoto();
        findViewById(R.id.scan_detail_back).setOnClickListener(view -> finish());
        findViewById(R.id.scan_detail_log).setOnClickListener(view -> showLog());
        findViewById(R.id.scan_detail_copy).setOnClickListener(view -> copyContent());
        findViewById(R.id.scan_detail_barcode).setOnClickListener(view -> generate(false));
        findViewById(R.id.scan_detail_qr).setOnClickListener(view -> generate(true));
        findViewById(R.id.scan_custom_add).setOnClickListener(view -> addCustomField("", ""));
        findViewById(R.id.scan_detail_upload).setOnClickListener(view -> photoPicker.launch(new String[]{"image/*"}));
        findViewById(R.id.scan_detail_delete).setOnClickListener(view -> delete());
        findViewById(R.id.scan_detail_save).setOnClickListener(view -> save());
    }

    @Override protected void onDestroy() { ioExecutor.shutdown(); database.close(); super.onDestroy(); }

    private void createNotes() {
        LinearLayout container = findViewById(R.id.scan_note_container);
        String[] values = {entry.note1, entry.note2, entry.note3, entry.note4, entry.note5};
        for (int i = 0; i < values.length; i++) {
            View row = LayoutInflater.from(this).inflate(R.layout.item_scan_note, container, false);
            EditText input = row.findViewById(R.id.scan_note_input);
            input.setHint(getString(R.string.scan_note_hint, i + 1));
            input.setText(values[i]);
            row.findViewById(R.id.scan_note_fill).setOnClickListener(view -> launchScanFill(input));
            notes.add(input);
            container.addView(row);
        }
    }

    private void launchScanFill(EditText target) {
        pendingScanTarget = target;
        Intent intent = new Intent(this, BarcodeScannerActivity.class);
        intent.putExtra(BarcodeScannerActivity.EXTRA_FILE_ID, entry.fileId);
        intent.putExtra(BarcodeScannerActivity.EXTRA_RETURN_ONLY, true);
        scanFillLauncher.launch(intent);
    }

    private void loadCustomFields() {
        if (entry.customFields == null || entry.customFields.isEmpty()) return;
        try {
            JSONArray array = new JSONArray(entry.customFields);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                addCustomField(item.optString("name"), item.optString("value"));
            }
        } catch (Exception ignored) { }
    }

    private void addCustomField(String name, String value) {
        View row = LayoutInflater.from(this).inflate(R.layout.item_scan_custom_field, customContainer, false);
        ((EditText) row.findViewById(R.id.scan_custom_name)).setText(name);
        ((EditText) row.findViewById(R.id.scan_custom_value)).setText(value);
        row.findViewById(R.id.scan_custom_remove).setOnClickListener(view -> customContainer.removeView(row));
        customContainer.addView(row);
    }

    private String collectCustomFields() {
        JSONArray array = new JSONArray();
        for (int i = 0; i < customContainer.getChildCount(); i++) {
            View row = customContainer.getChildAt(i);
            String name = ((EditText) row.findViewById(R.id.scan_custom_name)).getText().toString().trim();
            String value = ((EditText) row.findViewById(R.id.scan_custom_value)).getText().toString().trim();
            if (name.isEmpty() && value.isEmpty()) continue;
            JSONObject item = new JSONObject();
            try { item.put("name", name); item.put("value", value); array.put(item); }
            catch (Exception ignored) { }
        }
        return array.toString();
    }

    private void save() {
        try {
            int count = Integer.parseInt(quantity.getText().toString().trim());
            if (count <= 0) throw new NumberFormatException();
            entry.content = content.getText().toString().trim();
            if (entry.content.isEmpty()) { Toast.makeText(this, R.string.name_empty, Toast.LENGTH_SHORT).show(); return; }
            entry.quantity = count;
            entry.weight = weight.getVisibility() == View.VISIBLE && !weight.getText().toString().trim().isEmpty()
                    ? Double.parseDouble(weight.getText().toString().trim()) : 0;
            entry.note1 = notes.get(0).getText().toString(); entry.note2 = notes.get(1).getText().toString();
            entry.note3 = notes.get(2).getText().toString(); entry.note4 = notes.get(3).getText().toString();
            entry.note5 = notes.get(4).getText().toString(); entry.customFields = collectCustomFields();
            database.saveEntry(entry);
            Toast.makeText(this, R.string.scan_saved, Toast.LENGTH_SHORT).show();
            finish();
        } catch (NumberFormatException error) {
            Toast.makeText(this, R.string.scan_invalid_quantity, Toast.LENGTH_SHORT).show();
        } catch (Exception error) {
            Toast.makeText(this, getString(R.string.save_failed, error.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private void delete() {
        new AlertDialog.Builder(this).setMessage("删除该条扫码记录？此操作无法撤销。")
                .setPositiveButton(R.string.scan_delete, (dialog, which) -> { database.deleteEntry(entry.id); finish(); })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void copyContent() {
        ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(
                ClipData.newPlainText("扫码内容", content.getText().toString()));
        Toast.makeText(this, R.string.scan_copied, Toast.LENGTH_SHORT).show();
    }

    private void showLog() {
        List<ScanEvent> events = database.queryEvents(entry.id);
        if (events.isEmpty()) {
            new AlertDialog.Builder(this).setTitle(R.string.scan_log_title)
                    .setMessage(R.string.scan_log_empty).setPositiveButton(R.string.confirm, null).show();
            return;
        }
        SimpleDateFormat date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
        String[] rows = new String[events.size()];
        for (int i = 0; i < events.size(); i++) {
            ScanEvent event = events.get(i);
            rows[i] = (i + 1) + ".  " + date.format(new Date(event.scannedAt)) + "\n     " + event.source;
        }
        new AlertDialog.Builder(this).setTitle(R.string.scan_log_title).setItems(rows, null)
                .setPositiveButton(R.string.confirm, null).show();
    }

    private void generate(boolean qr) {
        String value = content.getText().toString().trim();
        if (value.isEmpty()) return;
        ioExecutor.execute(() -> {
            try {
                ScanCodeGenerator.saveCode(this, value, qr);
                runOnUiThread(() -> Toast.makeText(this, R.string.scan_code_saved, Toast.LENGTH_LONG).show());
            } catch (Exception error) {
                runOnUiThread(() -> Toast.makeText(this, getString(R.string.save_failed, error.getMessage()), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void showPhoto() {
        if (entry.photoUri == null || entry.photoUri.isEmpty()) { photo.setVisibility(View.GONE); return; }
        try { photo.setImageURI(Uri.parse(entry.photoUri)); photo.setVisibility(View.VISIBLE); }
        catch (Exception error) { photo.setVisibility(View.GONE); }
    }
}
