package com.percy.typhoto;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

public final class ScanHomeActivity extends AppCompatActivity {
    public static final String EXTRA_PARENT_ID = "scan_parent_id";
    private ScanDatabase database;
    private ScanFileAdapter adapter;
    private TextView empty;
    private TextView sort;
    private EditText search;
    private long parentId;
    private boolean descending = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scan_home);
        UiInsets.applySafeDrawing(findViewById(R.id.scan_home_root));
        database = new ScanDatabase(this);
        parentId = getIntent().getLongExtra(EXTRA_PARENT_ID, 0);
        empty = findViewById(R.id.scan_home_empty);
        sort = findViewById(R.id.scan_home_sort);
        search = findViewById(R.id.scan_home_search);
        TextView title = findViewById(R.id.scan_home_title);
        if (parentId > 0) {
            ScanRecordFile folder = database.getFile(parentId);
            if (folder != null) title.setText(folder.name);
        }
        RecyclerView list = findViewById(R.id.scan_home_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ScanFileAdapter(new ScanFileAdapter.Listener() {
            @Override public void onOpen(ScanRecordFile file) { open(file); }
            @Override public void onManage(ScanRecordFile file) { manage(file); }
        });
        list.setAdapter(adapter);
        findViewById(R.id.scan_home_back).setOnClickListener(view -> finish());
        findViewById(R.id.scan_home_add).setOnClickListener(view -> showCreateMenu());
        findViewById(R.id.scan_home_camera).setOnClickListener(view -> openQuickScanner());
        sort.setOnClickListener(view -> {
            descending = !descending;
            sort.setText(descending ? R.string.scan_sort_desc : R.string.scan_sort_asc);
            refresh();
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { refresh(); }
            @Override public void afterTextChanged(Editable s) { }
        });
    }

    @Override protected void onResume() { super.onResume(); refresh(); }
    @Override protected void onDestroy() { database.close(); super.onDestroy(); }

    private void refresh() {
        List<ScanRecordFile> files = database.queryFiles(parentId,
                search == null ? "" : search.getText().toString(), descending);
        adapter.submit(files);
        empty.setVisibility(files.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void showCreateMenu() {
        String[] items = {getString(R.string.scan_create_count), getString(R.string.scan_create_weight),
                getString(R.string.scan_create_folder), getString(R.string.scan_create_document)};
        new AlertDialog.Builder(this).setTitle(R.string.scan_home_add).setItems(items, (dialog, which) -> {
            int[] types = {ScanRecordFile.TYPE_COUNT, ScanRecordFile.TYPE_WEIGHT,
                    ScanRecordFile.TYPE_FOLDER, ScanRecordFile.TYPE_OCR_DOCUMENT};
            int[] names = {R.string.scan_default_count_name, R.string.scan_default_weight_name,
                    R.string.scan_default_folder_name, R.string.scan_default_document_name};
            int type = types[which];
            int defaultName = names[which];
            askName(type, getString(defaultName), null);
        }).setNegativeButton(R.string.cancel, null).show();
    }

    private void askName(int type, String initial, ScanRecordFile existing) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setSingleLine(true);
        input.setText(initial);
        input.setSelection(input.length());
        int horizontal = Math.round(24 * getResources().getDisplayMetrics().density);
        input.setPadding(horizontal, 0, horizontal, 0);
        new AlertDialog.Builder(this).setTitle(existing == null ? R.string.scan_input_name : R.string.scan_rename)
                .setView(input).setPositiveButton(R.string.confirm, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) { Toast.makeText(this, R.string.name_empty, Toast.LENGTH_SHORT).show(); return; }
                    if (existing == null) {
                        long id = database.createFile(parentId, name, type);
                        Toast.makeText(this, getString(R.string.scan_created, name), Toast.LENGTH_SHORT).show();
                        if (type != ScanRecordFile.TYPE_FOLDER) open(database.getFile(id));
                    } else {
                        database.renameFile(existing.id, name);
                        refresh();
                    }
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void open(ScanRecordFile file) {
        if (file == null) return;
        if (file.isFolder()) {
            Intent intent = new Intent(this, ScanHomeActivity.class);
            intent.putExtra(EXTRA_PARENT_ID, file.id);
            startActivity(intent);
        } else if (file.isOcrDocument()) {
            Intent intent = new Intent(this, ScanDocumentActivity.class);
            intent.putExtra(ScanDocumentActivity.EXTRA_FILE_ID, file.id);
            startActivity(intent);
        } else {
            Intent intent = new Intent(this, ScanFileActivity.class);
            intent.putExtra(ScanFileActivity.EXTRA_FILE_ID, file.id);
            startActivity(intent);
        }
    }

    private void manage(ScanRecordFile file) {
        new AlertDialog.Builder(this).setTitle(file.name)
                .setItems(new String[]{getString(R.string.scan_rename), getString(R.string.scan_delete)}, (dialog, which) -> {
                    if (which == 0) askName(file.type, file.name, file);
                    else new AlertDialog.Builder(this).setMessage(getString(R.string.scan_delete_file_confirm, file.name))
                            .setPositiveButton(R.string.scan_delete, (d, w) -> {
                                if (file.isOcrDocument()) {
                                    ScanDocumentStorage.deleteDocument(this, file.id);
                                }
                                database.deleteFile(file.id);
                                refresh();
                            })
                            .setNegativeButton(R.string.cancel, null).show();
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void openQuickScanner() {
        List<ScanRecordFile> files = database.queryFiles(parentId, "", true);
        ScanRecordFile selected = null;
        for (ScanRecordFile file : files) {
            if (!file.isFolder() && !file.isOcrDocument()) { selected = file; break; }
        }
        if (selected == null) {
            long id = database.createFile(parentId, getString(R.string.scan_default_count_name), ScanRecordFile.TYPE_COUNT);
            selected = database.getFile(id);
        }
        Intent intent = new Intent(this, BarcodeScannerActivity.class);
        intent.putExtra(BarcodeScannerActivity.EXTRA_FILE_ID, selected.id);
        startActivity(intent);
    }
}
