package com.percy.typhoto;

public final class ScanRecordFile {
    public static final int TYPE_COUNT = 1;
    public static final int TYPE_WEIGHT = 2;
    public static final int TYPE_FOLDER = 3;
    public static final int TYPE_OCR_DOCUMENT = 4;

    public long id;
    public long parentId;
    public String name;
    public int type;
    public String creator;
    public long createdAt;
    public long updatedAt;
    public int barcodeCount;
    public int totalQuantity;
    public double totalWeight;
    public int documentPageCount;

    public boolean isFolder() {
        return type == TYPE_FOLDER;
    }

    public boolean isOcrDocument() {
        return type == TYPE_OCR_DOCUMENT;
    }
}
