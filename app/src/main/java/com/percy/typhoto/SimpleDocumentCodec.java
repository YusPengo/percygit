package com.percy.typhoto;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.AlignmentSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.BulletSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.util.AtomicFile;
import android.util.Xml;

import androidx.annotation.NonNull;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 无第三方依赖的基础 DOCX、XLSX、PDF 编解码器。
 *
 * <p>该类仅覆盖 Ty 新建文档和普通导入文档的基础内容：DOCX 读取正文段落，
 * XLSX 读取单元格显示值，PDF 使用 Android 原生 API 生成和校验。复杂样式、
 * 公式计算、宏、批注、修订和导入 PDF 正文提取不在此轻量编解码器范围内。</p>
 */
public final class SimpleDocumentCodec {
    public static final String FORMAT_DOCX = "docx";
    public static final String FORMAT_XLSX = "xlsx";
    public static final String FORMAT_PDF = "pdf";
    public static final String FORMAT_MARKDOWN = "md";

    private static final String MIME_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String MIME_XLSX =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String MIME_PDF = "application/pdf";
    private static final String MIME_MARKDOWN = "text/markdown";

    private static final String WORD_NAMESPACE =
            "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String WORD_STRICT_NAMESPACE =
            "http://purl.oclc.org/ooxml/wordprocessingml/main";
    private static final String SPREADSHEET_NAMESPACE =
            "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String SPREADSHEET_STRICT_NAMESPACE =
            "http://purl.oclc.org/ooxml/spreadsheetml/main";

    private static final int COPY_BUFFER_SIZE = 32 * 1024;
    private static final int MAX_ZIP_ENTRIES = 512;
    private static final long MAX_ZIP_ENTRY_BYTES = 20L * 1024L * 1024L;
    private static final long MAX_ZIP_TOTAL_BYTES = 200L * 1024L * 1024L;
    private static final long MAX_ZIP_FILE_BYTES = 100L * 1024L * 1024L;
    private static final int MAX_ZIP_ENTRY_NAME_LENGTH = 512;
    private static final int MAX_EDITABLE_TEXT_CHARS = 2_000_000;
    private static final int MAX_XLSX_CELLS = 50_000;
    private static final int MAX_XLSX_COLUMNS = 1_024;
    private static final int MAX_XLSX_ROWS = 50_000;

    private static final int PDF_PAGE_WIDTH = 595;
    private static final int PDF_PAGE_HEIGHT = 842;
    private static final float PDF_MARGIN = 48f;
    private static final float PDF_BODY_TEXT_SIZE = 13f;
    private static final float PDF_BODY_LINE_HEIGHT = 20f;
    private static final float PDF_TITLE_TEXT_SIZE = 20f;
    private static final float PDF_TITLE_LINE_HEIGHT = 29f;

    private SimpleDocumentCodec() {
    }

    /**
     * 根据扩展名、格式别名或 MIME 类型写入文档。已有文件使用 AtomicFile 安全替换。
     */
    public static void write(
            @NonNull File file,
            @NonNull String format,
            String title,
            String text) throws IOException {
        String normalizedFormat = normalizeFormat(format);
        String safeTitle = title == null ? "" : title;
        String safeText = text == null ? "" : text;
        ensureTextSize(safeTitle, "标题");
        ensureTextSize(safeText, "正文");
        ensureWritableTarget(file);

        if (FORMAT_DOCX.equals(normalizedFormat)) {
            writeDocx(file, safeTitle, safeText);
        } else if (FORMAT_XLSX.equals(normalizedFormat)) {
            writeXlsx(file, safeTitle, safeText);
        } else if (FORMAT_PDF.equals(normalizedFormat)) {
            writePdf(file, safeTitle, safeText);
        } else {
            writeMarkdown(file, safeText);
        }
    }

    /**
     * 读取可编辑基础内容。XLSX 返回制表符分列、换行符分行的文本；
     * Android 原生 PDF API 不提供通用正文提取，因此有效 PDF 返回空字符串。
     */
    @NonNull
    public static String read(
            @NonNull File file,
            @NonNull String format) throws IOException {
        String normalizedFormat = normalizeFormat(format);
        ensureReadableFile(file);
        if (FORMAT_DOCX.equals(normalizedFormat)) {
            return readDocx(file);
        }
        if (FORMAT_XLSX.equals(normalizedFormat)) {
            return readXlsx(file);
        }
        if (FORMAT_PDF.equals(normalizedFormat)) {
            validatePdfOrThrow(file);
            return "";
        }
        return readMarkdown(file);
    }

    /**
     * 验证格式及基本结构。任何解析、安全限制或密码错误均返回 false。
     */
    public static boolean validate(File file, String format) {
        if (file == null || format == null) {
            return false;
        }
        try {
            String normalizedFormat = normalizeFormat(format);
            ensureReadableFile(file);
            if (FORMAT_DOCX.equals(normalizedFormat)) {
                readDocx(file);
            } else if (FORMAT_XLSX.equals(normalizedFormat)) {
                readXlsx(file);
            } else if (FORMAT_PDF.equals(normalizedFormat)) {
                validatePdfOrThrow(file);
            } else {
                readMarkdown(file);
            }
            return true;
        } catch (IOException | RuntimeException error) {
            return false;
        }
    }

    /** 兼容记录仓库的简化新建接口。 */
    public static void createDocument(
            @NonNull File file,
            @NonNull String format,
            String editableText) throws IOException {
        write(file, format, baseName(file), editableText);
    }

    /** 兼容记录仓库的简化覆盖保存接口。 */
    public static void writeDocument(
            @NonNull File file,
            @NonNull String format,
            String editableText) throws IOException {
        write(file, format, baseName(file), editableText);
    }

    /** 兼容记录仓库的简化读取接口。 */
    @NonNull
    public static String readDocument(
            @NonNull File file,
            @NonNull String format) throws IOException {
        return read(file, format);
    }

    private static void writeDocx(File file, String title, String text) throws IOException {
        final Map<String, String> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", docxContentTypesXml());
        parts.put("_rels/.rels", docxRootRelationshipsXml());
        parts.put("docProps/core.xml", corePropertiesXml(title));
        parts.put("docProps/app.xml", appPropertiesXml("Ty"));
        parts.put("word/document.xml", docxDocumentXml(text));
        writeZipAtomically(file, parts);
    }

    private static void writeXlsx(File file, String title, String text) throws IOException {
        String sheetName = safeSheetName(title);
        final Map<String, String> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", xlsxContentTypesXml());
        parts.put("_rels/.rels", xlsxRootRelationshipsXml());
        parts.put("docProps/core.xml", corePropertiesXml(title));
        parts.put("docProps/app.xml", appPropertiesXml("Ty"));
        parts.put("xl/workbook.xml", workbookXml(sheetName));
        parts.put("xl/_rels/workbook.xml.rels", workbookRelationshipsXml());
        parts.put("xl/worksheets/sheet1.xml", worksheetXml(text));
        writeZipAtomically(file, parts);
    }

    private static void writeMarkdown(File file, String text) throws IOException {
        byte[] bytes = (text.isEmpty() ? "\n" : text).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_ZIP_ENTRY_BYTES) {
            throw new IOException("Markdown 文档超过 20 MB 安全上限");
        }
        atomicWrite(file, output -> output.write(bytes));
    }

    @NonNull
    private static String readMarkdown(File file) throws IOException {
        if (file.length() > MAX_ZIP_ENTRY_BYTES) {
            throw new IOException("Markdown 文档超过 20 MB 安全上限");
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream(
                (int) Math.min(file.length(), 64L * 1024L));
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        try (InputStream input = new BufferedInputStream(new FileInputStream(file))) {
            int count;
            while ((count = input.read(buffer)) >= 0) {
                output.write(buffer, 0, count);
                if (output.size() > MAX_ZIP_ENTRY_BYTES) {
                    throw new IOException("Markdown 文档超过 20 MB 安全上限");
                }
            }
        }
        String text = new String(output.toByteArray(), StandardCharsets.UTF_8);
        ensureTextSize(text, "正文");
        return text;
    }

    private static void writePdf(File file, String title, String text) throws IOException {
        final PdfDocument document = new PdfDocument();
        try {
            Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            titlePaint.setColor(0xFF111827);
            titlePaint.setTextSize(PDF_TITLE_TEXT_SIZE);
            titlePaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));

            Paint bodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            bodyPaint.setColor(0xFF111827);
            bodyPaint.setTextSize(PDF_BODY_TEXT_SIZE);
            bodyPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

            List<PdfLine> lines = new ArrayList<>();
            if (!title.trim().isEmpty()) {
                addWrappedPdfText(
                        lines,
                        sanitizeXmlText(title),
                        titlePaint,
                        PDF_PAGE_WIDTH - 2f * PDF_MARGIN,
                        true);
            }
            addWrappedPdfText(
                    lines,
                    sanitizeXmlText(text),
                    bodyPaint,
                    PDF_PAGE_WIDTH - 2f * PDF_MARGIN,
                    false);
            if (lines.isEmpty()) {
                lines.add(new PdfLine("", false));
            }

            int pageNumber = 0;
            PdfDocument.Page page = null;
            float y = PDF_MARGIN;
            for (int index = 0; index < lines.size(); index++) {
                PdfLine line = lines.get(index);
                float lineHeight = line.title
                        ? PDF_TITLE_LINE_HEIGHT : PDF_BODY_LINE_HEIGHT;
                if (page == null || y + lineHeight > PDF_PAGE_HEIGHT - PDF_MARGIN) {
                    if (page != null) {
                        drawPdfPageNumber(page.getCanvas(), pageNumber);
                        document.finishPage(page);
                    }
                    pageNumber++;
                    PdfDocument.PageInfo pageInfo =
                            new PdfDocument.PageInfo.Builder(
                                    PDF_PAGE_WIDTH,
                                    PDF_PAGE_HEIGHT,
                                    pageNumber)
                                    .create();
                    page = document.startPage(pageInfo);
                    y = PDF_MARGIN;
                }
                Paint paint = line.title ? titlePaint : bodyPaint;
                y += lineHeight - 5f;
                page.getCanvas().drawText(line.text, PDF_MARGIN, y, paint);
                y += 5f;
                if (line.title
                        && (index + 1 >= lines.size() || !lines.get(index + 1).title)) {
                    y += 9f;
                }
            }
            if (page != null) {
                drawPdfPageNumber(page.getCanvas(), pageNumber);
                document.finishPage(page);
            }

            atomicWrite(file, output -> document.writeTo(output));
        } finally {
            document.close();
        }
    }

    @NonNull
    private static String readDocx(File file) throws IOException {
        validateZipLimits(file);
        try (ZipFile zip = new ZipFile(file)) {
            Map<String, ZipEntry> entries = inspectZipDirectory(zip);
            requireEntry(entries, "[Content_Types].xml");
            requireEntry(entries, "_rels/.rels");
            ZipEntry documentEntry = requireEntry(entries, "word/document.xml");
            byte[] xml = readZipEntry(zip, documentEntry);
            rejectDangerousXml(xml);
            return parseDocxText(xml);
        }
    }

    @NonNull
    private static String readXlsx(File file) throws IOException {
        validateZipLimits(file);
        try (ZipFile zip = new ZipFile(file)) {
            Map<String, ZipEntry> entries = inspectZipDirectory(zip);
            requireEntry(entries, "[Content_Types].xml");
            requireEntry(entries, "_rels/.rels");
            ZipEntry workbookEntry = requireEntry(entries, "xl/workbook.xml");

            byte[] workbookXml = readZipEntry(zip, workbookEntry);
            rejectDangerousXml(workbookXml);
            List<SheetReference> sheetReferences = parseWorkbookSheets(workbookXml);

            Map<String, String> relationships = Collections.emptyMap();
            ZipEntry relationshipEntry = entries.get("xl/_rels/workbook.xml.rels");
            if (relationshipEntry != null) {
                byte[] relationshipXml = readZipEntry(zip, relationshipEntry);
                rejectDangerousXml(relationshipXml);
                relationships = parseRelationships(relationshipXml);
            }

            List<String> sharedStrings = Collections.emptyList();
            ZipEntry sharedStringsEntry = entries.get("xl/sharedStrings.xml");
            if (sharedStringsEntry != null) {
                byte[] stringsXml = readZipEntry(zip, sharedStringsEntry);
                rejectDangerousXml(stringsXml);
                sharedStrings = parseSharedStrings(stringsXml);
            }

            List<ResolvedSheet> sheets =
                    resolveSheets(sheetReferences, relationships, entries);
            if (sheets.isEmpty()) {
                sheets = fallbackSheets(entries);
            }
            if (sheets.isEmpty()) {
                throw new IOException("XLSX 不包含可读取的工作表");
            }

            StringBuilder result = new StringBuilder();
            boolean includeSheetTitles = sheets.size() > 1;
            int[] totalCells = new int[]{0};
            for (int index = 0; index < sheets.size(); index++) {
                ResolvedSheet sheet = sheets.get(index);
                ZipEntry sheetEntry = entries.get(sheet.path);
                if (sheetEntry == null || sheetEntry.isDirectory()) {
                    throw new IOException("XLSX 工作表部件不存在：" + sheet.path);
                }
                if (includeSheetTitles) {
                    if (result.length() > 0) {
                        appendLimited(result, "\n");
                    }
                    appendLimited(result, "# " + normalizeCellForText(sheet.name) + "\n");
                }
                byte[] sheetXml = readZipEntry(zip, sheetEntry);
                rejectDangerousXml(sheetXml);
                String sheetText = parseWorksheet(sheetXml, sharedStrings, totalCells);
                appendLimited(result, sheetText);
                if (index + 1 < sheets.size() && !sheetText.endsWith("\n")) {
                    appendLimited(result, "\n");
                }
            }
            return result.toString();
        }
    }

    private static void validatePdfOrThrow(File file) throws IOException {
        if (file.length() < 5L) {
            throw new IOException("PDF 文件过短");
        }
        byte[] header = new byte[5];
        try (InputStream input = new FileInputStream(file)) {
            readFully(input, header);
        }
        if (header[0] != '%'
                || header[1] != 'P'
                || header[2] != 'D'
                || header[3] != 'F'
                || header[4] != '-') {
            throw new IOException("PDF 文件头无效");
        }

        try (ParcelFileDescriptor descriptor =
                     ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(descriptor)) {
            if (renderer.getPageCount() <= 0) {
                throw new IOException("PDF 不包含页面");
            }
        } catch (SecurityException error) {
            throw new IOException("PDF 已加密或没有读取权限", error);
        } catch (IllegalArgumentException error) {
            throw new IOException("PDF 结构无效", error);
        }
    }

    private static String docxContentTypesXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" "
                + "ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\""
                + MIME_DOCX + ".main+xml\"/>"
                + "<Override PartName=\"/docProps/core.xml\" "
                + "ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>"
                + "<Override PartName=\"/docProps/app.xml\" "
                + "ContentType=\"application/vnd.openxmlformats-officedocument."
                + "extended-properties+xml\"/>"
                + "</Types>";
    }

    private static String docxRootRelationshipsXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships "
                + "xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/"
                + "officeDocument/2006/relationships/officeDocument\" "
                + "Target=\"word/document.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/"
                + "package/2006/relationships/metadata/core-properties\" "
                + "Target=\"docProps/core.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/"
                + "officeDocument/2006/relationships/extended-properties\" "
                + "Target=\"docProps/app.xml\"/>"
                + "</Relationships>";
    }

    private static String docxDocumentXml(String text) throws IOException {
        StringBuilder xml = new StringBuilder(Math.min(text.length() * 2 + 512, 4_000_000));
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<w:document xmlns:w=\"").append(WORD_NAMESPACE).append("\">")
                .append("<w:body>");
        Spanned styled = DocumentRichText.decode(text);
        int paragraphStart = 0;
        while (paragraphStart <= styled.length()) {
            int paragraphEnd = paragraphStart;
            while (paragraphEnd < styled.length()
                    && styled.charAt(paragraphEnd) != '\r'
                    && styled.charAt(paragraphEnd) != '\n') {
                paragraphEnd++;
            }
            xml.append("<w:p>");
            appendDocxParagraphProperties(xml, styled, paragraphStart, paragraphEnd);
            appendDocxRuns(xml, styled, paragraphStart, paragraphEnd);
            xml.append("</w:p>");
            if (paragraphEnd >= styled.length()) {
                break;
            }
            if (styled.charAt(paragraphEnd) == '\r'
                    && paragraphEnd + 1 < styled.length()
                    && styled.charAt(paragraphEnd + 1) == '\n') {
                paragraphEnd++;
            }
            paragraphStart = paragraphEnd + 1;
        }
        xml.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
                .append("<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" ")
                .append("w:left=\"1440\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>")
                .append("</w:sectPr></w:body></w:document>");
        ensureGeneratedPartSize(xml);
        return xml.toString();
    }

    private static void appendDocxParagraphProperties(
            StringBuilder xml, Spanned text, int start, int end) {
        int queryEnd = Math.min(text.length(), Math.max(start + 1, end));
        AlignmentSpan[] alignments = queryEnd > start
                ? text.getSpans(start, queryEnd, AlignmentSpan.class)
                : new AlignmentSpan[0];
        LeadingMarginSpan[] margins = queryEnd > start
                ? text.getSpans(start, queryEnd, LeadingMarginSpan.class)
                : new LeadingMarginSpan[0];
        BulletSpan[] bullets = queryEnd > start
                ? text.getSpans(start, queryEnd, BulletSpan.class)
                : new BulletSpan[0];
        if (alignments.length == 0 && margins.length == 0 && bullets.length == 0) {
            return;
        }
        xml.append("<w:pPr>");
        if (alignments.length > 0) {
            Layout.Alignment alignment = alignments[alignments.length - 1].getAlignment();
            String value = alignment == Layout.Alignment.ALIGN_CENTER ? "center"
                    : alignment == Layout.Alignment.ALIGN_OPPOSITE ? "right" : "left";
            xml.append("<w:jc w:val=\"").append(value).append("\"/>");
        }
        int indent = 0;
        if (margins.length > 0) {
            indent = Math.max(0, margins[margins.length - 1].getLeadingMargin(true));
        }
        if (bullets.length > 0) {
            indent = Math.max(indent, 32);
        }
        if (indent > 0) {
            xml.append("<w:ind w:left=\"")
                    .append(Math.min(7200, indent * 15))
                    .append("\"/>");
        }
        xml.append("</w:pPr>");
        if (bullets.length > 0) {
            appendDocxTextRun(xml, "•\t", "");
        }
    }

    private static void appendDocxRuns(
            StringBuilder xml, Spanned text, int start, int end) {
        int segmentStart = start;
        while (segmentStart < end) {
            if (text.charAt(segmentStart) == '\t') {
                xml.append("<w:r><w:tab/></w:r>");
                segmentStart++;
                continue;
            }
            int transition = text.nextSpanTransition(segmentStart, end, Object.class);
            int tab = indexOf(text, '\t', segmentStart, transition);
            int segmentEnd = tab >= 0 ? tab : transition;
            String properties = docxRunProperties(text, segmentStart, segmentEnd);
            appendDocxTextRun(xml, text.subSequence(segmentStart, segmentEnd).toString(), properties);
            segmentStart = segmentEnd;
        }
    }

    private static String docxRunProperties(Spanned text, int start, int end) {
        int queryEnd = Math.min(text.length(), Math.max(start + 1, end));
        if (queryEnd <= start) {
            return "";
        }
        StringBuilder properties = new StringBuilder();
        boolean bold = false;
        boolean italic = false;
        for (StyleSpan span : text.getSpans(start, queryEnd, StyleSpan.class)) {
            bold |= span.getStyle() == Typeface.BOLD || span.getStyle() == Typeface.BOLD_ITALIC;
            italic |= span.getStyle() == Typeface.ITALIC || span.getStyle() == Typeface.BOLD_ITALIC;
        }
        if (bold) properties.append("<w:b/>");
        if (italic) properties.append("<w:i/>");
        if (text.getSpans(start, queryEnd, UnderlineSpan.class).length > 0) {
            properties.append("<w:u w:val=\"single\"/>");
        }
        if (text.getSpans(start, queryEnd, StrikethroughSpan.class).length > 0) {
            properties.append("<w:strike/>");
        }
        AbsoluteSizeSpan[] sizes = text.getSpans(start, queryEnd, AbsoluteSizeSpan.class);
        if (sizes.length > 0) {
            int halfPoints = Math.max(16, Math.min(144, sizes[sizes.length - 1].getSize() * 2));
            properties.append("<w:sz w:val=\"").append(halfPoints).append("\"/>");
            properties.append("<w:szCs w:val=\"").append(halfPoints).append("\"/>");
        }
        ForegroundColorSpan[] colors =
                text.getSpans(start, queryEnd, ForegroundColorSpan.class);
        if (colors.length > 0) {
            properties.append("<w:color w:val=\"")
                    .append(rgbHex(colors[colors.length - 1].getForegroundColor()))
                    .append("\"/>");
        }
        BackgroundColorSpan[] backgrounds =
                text.getSpans(start, queryEnd, BackgroundColorSpan.class);
        if (backgrounds.length > 0) {
            properties.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"")
                    .append(rgbHex(backgrounds[backgrounds.length - 1].getBackgroundColor()))
                    .append("\"/>");
        }
        return properties.toString();
    }

    private static int indexOf(CharSequence text, char needle, int start, int end) {
        for (int index = start; index < end; index++) {
            if (text.charAt(index) == needle) return index;
        }
        return -1;
    }

    private static String rgbHex(int color) {
        return String.format(Locale.ROOT, "%02X%02X%02X",
                Color.red(color), Color.green(color), Color.blue(color));
    }

    private static void appendDocxTextRun(
            StringBuilder xml, String value, String properties) {
        if (value.isEmpty()) {
            return;
        }
        xml.append("<w:r>");
        if (properties != null && !properties.isEmpty()) {
            xml.append("<w:rPr>").append(properties).append("</w:rPr>");
        }
        if ("\t".equals(value)) {
            xml.append("<w:tab/>");
        } else if (value.endsWith("\t")) {
            xml.append("<w:t xml:space=\"preserve\">")
                    .append(xmlEscape(value.substring(0, value.length() - 1)))
                    .append("</w:t><w:tab/>");
        } else {
            xml.append("<w:t xml:space=\"preserve\">")
                .append(xmlEscape(value))
                .append("</w:t>");
        }
        xml.append("</w:r>");
    }

    private static String xlsxContentTypesXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" "
                + "ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\""
                + MIME_XLSX + ".main+xml\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" "
                + "ContentType=\"application/vnd.openxmlformats-officedocument."
                + "spreadsheetml.worksheet+xml\"/>"
                + "<Override PartName=\"/docProps/core.xml\" "
                + "ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>"
                + "<Override PartName=\"/docProps/app.xml\" "
                + "ContentType=\"application/vnd.openxmlformats-officedocument."
                + "extended-properties+xml\"/>"
                + "</Types>";
    }

    private static String xlsxRootRelationshipsXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships "
                + "xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/"
                + "officeDocument/2006/relationships/officeDocument\" "
                + "Target=\"xl/workbook.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/"
                + "package/2006/relationships/metadata/core-properties\" "
                + "Target=\"docProps/core.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/"
                + "officeDocument/2006/relationships/extended-properties\" "
                + "Target=\"docProps/app.xml\"/>"
                + "</Relationships>";
    }

    private static String workbookXml(String sheetName) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<workbook xmlns=\"" + SPREADSHEET_NAMESPACE + "\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/"
                + "officeDocument/2006/relationships\">"
                + "<sheets><sheet name=\"" + xmlEscape(sheetName)
                + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>";
    }

    private static String workbookRelationshipsXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships "
                + "xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/"
                + "officeDocument/2006/relationships/worksheet\" "
                + "Target=\"worksheets/sheet1.xml\"/>"
                + "</Relationships>";
    }

    private static String worksheetXml(String text) throws IOException {
        StringBuilder xml = new StringBuilder(Math.min(text.length() * 2 + 512, 4_000_000));
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<worksheet xmlns=\"").append(SPREADSHEET_NAMESPACE).append("\">")
                .append("<sheetData>");
        List<String> rows = splitLines(text);
        if (rows.isEmpty()) {
            rows.add("");
        }
        int cellCount = 0;
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            if (rowIndex + 1 > MAX_XLSX_ROWS) {
                throw new IOException("XLSX 行数超过限制");
            }
            List<String> cells = splitTabs(rows.get(rowIndex));
            if (cells.size() > MAX_XLSX_COLUMNS) {
                throw new IOException("XLSX 列数超过限制");
            }
            xml.append("<row r=\"").append(rowIndex + 1).append("\">");
            for (int columnIndex = 0; columnIndex < cells.size(); columnIndex++) {
                cellCount++;
                if (cellCount > MAX_XLSX_CELLS) {
                    throw new IOException("XLSX 单元格数量超过限制");
                }
                String reference = columnName(columnIndex) + (rowIndex + 1);
                xml.append("<c r=\"").append(reference)
                        .append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                        .append(xmlEscape(cells.get(columnIndex)))
                        .append("</t></is></c>");
            }
            xml.append("</row>");
        }
        xml.append("</sheetData></worksheet>");
        ensureGeneratedPartSize(xml);
        return xml.toString();
    }

    private static String corePropertiesXml(String title) {
        String now = utcTimestamp();
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<cp:coreProperties "
                + "xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/"
                + "core-properties\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
                + "xmlns:dcterms=\"http://purl.org/dc/terms/\" "
                + "xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
                + "<dc:title>" + xmlEscape(title) + "</dc:title>"
                + "<dc:creator>Ty</dc:creator>"
                + "<cp:lastModifiedBy>Ty</cp:lastModifiedBy>"
                + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + now
                + "</dcterms:created>"
                + "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">" + now
                + "</dcterms:modified>"
                + "</cp:coreProperties>";
    }

    private static String appPropertiesXml(String application) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Properties xmlns=\"http://schemas.openxmlformats.org/"
                + "officeDocument/2006/extended-properties\" "
                + "xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/"
                + "docPropsVTypes\">"
                + "<Application>" + xmlEscape(application) + "</Application>"
                + "</Properties>";
    }

    @NonNull
    private static String parseDocxText(byte[] xml) throws IOException {
        XmlPullParser parser = newSafeParser(xml);
        StringBuilder result = new StringBuilder();
        int paragraphDepth = 0;
        try {
            int event;
            while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
                String name = parser.getName();
                String namespace = parser.getNamespace();
                if (event == XmlPullParser.START_TAG
                        && "p".equals(name)
                        && isWordNamespace(namespace)) {
                    paragraphDepth++;
                } else if (event == XmlPullParser.START_TAG
                        && "t".equals(name)
                        && isWordNamespace(namespace)) {
                    appendLimited(result, parser.nextText());
                } else if (event == XmlPullParser.START_TAG
                        && "tab".equals(name)
                        && isWordNamespace(namespace)) {
                    appendLimited(result, "\t");
                } else if (event == XmlPullParser.START_TAG
                        && ("br".equals(name) || "cr".equals(name))
                        && isWordNamespace(namespace)) {
                    appendLimited(result, "\n");
                } else if (event == XmlPullParser.END_TAG
                        && "p".equals(name)
                        && isWordNamespace(namespace)) {
                    paragraphDepth--;
                    if (paragraphDepth <= 0) {
                        paragraphDepth = 0;
                        appendLimited(result, "\n");
                    }
                }
            }
        } catch (XmlPullParserException error) {
            throw new IOException("DOCX 正文 XML 无效", error);
        }
        removeLastLineBreak(result);
        return result.toString();
    }

    private static List<SheetReference> parseWorkbookSheets(byte[] xml) throws IOException {
        XmlPullParser parser = newSafeParser(xml);
        List<SheetReference> result = new ArrayList<>();
        try {
            int event;
            while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
                if (event != XmlPullParser.START_TAG
                        || !"sheet".equals(parser.getName())
                        || !isSpreadsheetNamespace(parser.getNamespace())) {
                    continue;
                }
                String name = attribute(parser, "name");
                String relationshipId = attribute(parser, "id");
                if (relationshipId != null && !relationshipId.isEmpty()) {
                    result.add(new SheetReference(
                            name == null || name.isEmpty()
                                    ? "Sheet" + (result.size() + 1) : name,
                            relationshipId));
                }
            }
        } catch (XmlPullParserException error) {
            throw new IOException("XLSX 工作簿 XML 无效", error);
        }
        return result;
    }

    private static Map<String, String> parseRelationships(byte[] xml) throws IOException {
        XmlPullParser parser = newSafeParser(xml);
        Map<String, String> result = new HashMap<>();
        try {
            int event;
            while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
                if (event != XmlPullParser.START_TAG
                        || !"Relationship".equals(parser.getName())) {
                    continue;
                }
                String id = attribute(parser, "Id");
                String target = attribute(parser, "Target");
                String targetMode = attribute(parser, "TargetMode");
                if (id != null && target != null
                        && !"External".equalsIgnoreCase(targetMode)) {
                    result.put(id, target);
                }
            }
        } catch (XmlPullParserException error) {
            throw new IOException("XLSX 关系 XML 无效", error);
        }
        return result;
    }

    private static List<String> parseSharedStrings(byte[] xml) throws IOException {
        XmlPullParser parser = newSafeParser(xml);
        List<String> result = new ArrayList<>();
        StringBuilder current = null;
        try {
            int event;
            while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
                String name = parser.getName();
                if (event == XmlPullParser.START_TAG && "si".equals(name)) {
                    current = new StringBuilder();
                } else if (event == XmlPullParser.START_TAG
                        && "t".equals(name)
                        && current != null) {
                    appendLimited(current, parser.nextText());
                } else if (event == XmlPullParser.END_TAG
                        && "si".equals(name)
                        && current != null) {
                    result.add(current.toString());
                    if (result.size() > MAX_XLSX_CELLS) {
                        throw new IOException("XLSX 共享字符串数量超过限制");
                    }
                    current = null;
                }
            }
        } catch (XmlPullParserException error) {
            throw new IOException("XLSX 共享字符串 XML 无效", error);
        }
        return result;
    }

    private static String parseWorksheet(
            byte[] xml,
            List<String> sharedStrings,
            int[] totalCells) throws IOException {
        XmlPullParser parser = newSafeParser(xml);
        StringBuilder result = new StringBuilder();
        TreeMap<Integer, String> rowCells = null;
        String cellType = null;
        String cellValue = null;
        StringBuilder inlineText = null;
        int currentColumn = 0;
        int currentRow = -1;
        int lastCompletedRow = -1;
        try {
            int event;
            while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
                String name = parser.getName();
                String namespace = parser.getNamespace();
                if (event == XmlPullParser.START_TAG
                        && "row".equals(name)
                        && isSpreadsheetNamespace(namespace)) {
                    int parsedRow = worksheetRowIndex(attribute(parser, "r"));
                    currentRow = parsedRow >= 0
                            ? parsedRow : lastCompletedRow + 1;
                    if (currentRow < 0 || currentRow >= MAX_XLSX_ROWS) {
                        throw new IOException("XLSX 行数超过限制");
                    }
                    if (currentRow <= lastCompletedRow) {
                        throw new IOException("XLSX 行索引顺序无效");
                    }
                    rowCells = new TreeMap<>();
                    currentColumn = 0;
                } else if (event == XmlPullParser.START_TAG
                        && "c".equals(name)
                        && isSpreadsheetNamespace(namespace)) {
                    String reference = attribute(parser, "r");
                    int parsedColumn = columnIndex(reference);
                    if (parsedColumn >= 0) {
                        currentColumn = parsedColumn;
                    }
                    if (currentColumn >= MAX_XLSX_COLUMNS) {
                        throw new IOException("XLSX 列数超过限制");
                    }
                    cellType = attribute(parser, "t");
                    cellValue = null;
                    inlineText = new StringBuilder();
                } else if (event == XmlPullParser.START_TAG
                        && "v".equals(name)
                        && rowCells != null) {
                    cellValue = parser.nextText();
                } else if (event == XmlPullParser.START_TAG
                        && "t".equals(name)
                        && rowCells != null
                        && inlineText != null) {
                    appendLimited(inlineText, parser.nextText());
                } else if (event == XmlPullParser.END_TAG
                        && "c".equals(name)
                        && rowCells != null) {
                    String value = resolveCellValue(
                            cellType, cellValue, inlineText, sharedStrings);
                    rowCells.put(currentColumn, normalizeCellForText(value));
                    currentColumn++;
                    cellType = null;
                    cellValue = null;
                    inlineText = null;
                } else if (event == XmlPullParser.END_TAG
                        && "row".equals(name)
                        && rowCells != null) {
                    int skippedRows = currentRow - lastCompletedRow - 1;
                    int rowSlots = rowCells.isEmpty() ? 1 : rowCells.lastKey() + 1;
                    long updatedCells =
                            (long) totalCells[0] + skippedRows + rowSlots;
                    if (updatedCells > MAX_XLSX_CELLS) {
                        throw new IOException("XLSX 单元格数量超过限制");
                    }
                    totalCells[0] = (int) updatedCells;
                    for (int skipped = 0; skipped < skippedRows; skipped++) {
                        appendLimited(result, "\n");
                    }
                    appendWorksheetRow(result, rowCells);
                    lastCompletedRow = currentRow;
                    currentRow = -1;
                    rowCells = null;
                }
            }
        } catch (XmlPullParserException error) {
            throw new IOException("XLSX 工作表 XML 无效", error);
        }
        removeLastLineBreak(result);
        return result.toString();
    }

    private static String resolveCellValue(
            String cellType,
            String cellValue,
            StringBuilder inlineText,
            List<String> sharedStrings) {
        if ("inlineStr".equals(cellType)) {
            return inlineText == null ? "" : inlineText.toString();
        }
        if ("s".equals(cellType)) {
            try {
                int index = Integer.parseInt(cellValue == null ? "" : cellValue.trim());
                return index >= 0 && index < sharedStrings.size()
                        ? sharedStrings.get(index) : "";
            } catch (NumberFormatException ignored) {
                return "";
            }
        }
        if ("b".equals(cellType)) {
            return "1".equals(cellValue) ? "TRUE" : "FALSE";
        }
        if ("str".equals(cellType) && inlineText != null && inlineText.length() > 0) {
            return inlineText.toString();
        }
        return cellValue == null ? "" : cellValue;
    }

    private static void appendWorksheetRow(
            StringBuilder result,
            TreeMap<Integer, String> cells) throws IOException {
        if (!cells.isEmpty()) {
            int lastColumn = cells.lastKey();
            for (int column = 0; column <= lastColumn; column++) {
                if (column > 0) {
                    appendLimited(result, "\t");
                }
                String value = cells.get(column);
                if (value != null) {
                    appendLimited(result, value);
                }
            }
        }
        appendLimited(result, "\n");
    }

    private static List<ResolvedSheet> resolveSheets(
            List<SheetReference> references,
            Map<String, String> relationships,
            Map<String, ZipEntry> entries) throws IOException {
        List<ResolvedSheet> result = new ArrayList<>();
        for (SheetReference reference : references) {
            String target = relationships.get(reference.relationshipId);
            if (target == null) {
                continue;
            }
            String path = resolvePackagePath("xl/workbook.xml", target);
            if (entries.containsKey(path)) {
                result.add(new ResolvedSheet(reference.name, path));
            }
        }
        return result;
    }

    private static List<ResolvedSheet> fallbackSheets(Map<String, ZipEntry> entries) {
        List<String> paths = new ArrayList<>();
        for (Map.Entry<String, ZipEntry> entry : entries.entrySet()) {
            String path = entry.getKey();
            if (!entry.getValue().isDirectory()
                    && path.startsWith("xl/worksheets/")
                    && path.endsWith(".xml")) {
                paths.add(path);
            }
        }
        Collections.sort(paths);
        List<ResolvedSheet> result = new ArrayList<>();
        for (int index = 0; index < paths.size(); index++) {
            result.add(new ResolvedSheet("Sheet" + (index + 1), paths.get(index)));
        }
        return result;
    }

    private static String resolvePackagePath(String basePart, String target)
            throws IOException {
        if (target == null || target.indexOf('\\') >= 0 || target.indexOf('\0') >= 0) {
            throw new IOException("OOXML 关系目标路径无效");
        }
        String combined;
        if (target.startsWith("/")) {
            combined = target.substring(1);
        } else {
            int separator = basePart.lastIndexOf('/');
            String parent = separator < 0 ? "" : basePart.substring(0, separator + 1);
            combined = parent + target;
        }
        Deque<String> segments = new ArrayDeque<>();
        for (String segment : combined.split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                if (segments.isEmpty()) {
                    throw new IOException("OOXML 关系目标越出包根目录");
                }
                segments.removeLast();
            } else {
                segments.addLast(segment);
            }
        }
        StringBuilder path = new StringBuilder();
        for (String segment : segments) {
            if (path.length() > 0) {
                path.append('/');
            }
            path.append(segment);
        }
        String value = path.toString();
        validateZipEntryName(value);
        return value;
    }

    private static void validateZipLimits(File file) throws IOException {
        if (file.length() <= 0L || file.length() > MAX_ZIP_FILE_BYTES) {
            throw new IOException("OOXML 文件大小不在允许范围内");
        }
        Set<String> names = new HashSet<>();
        int entries = 0;
        long total = 0L;
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        try (ZipInputStream zip = new ZipInputStream(
                new BufferedInputStream(new FileInputStream(file)))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ZIP_ENTRIES) {
                    throw new IOException("OOXML ZIP 条目数量超过限制");
                }
                String name = validateZipEntryName(entry.getName());
                if (!names.add(name)) {
                    throw new IOException("OOXML ZIP 包含重复条目：" + name);
                }
                long entryBytes = 0L;
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    entryBytes += read;
                    total += read;
                    if (entryBytes > MAX_ZIP_ENTRY_BYTES) {
                        throw new IOException("OOXML ZIP 单个条目超过限制：" + name);
                    }
                    if (total > MAX_ZIP_TOTAL_BYTES) {
                        throw new IOException("OOXML ZIP 总解压大小超过限制");
                    }
                }
                zip.closeEntry();
            }
        }
        if (entries == 0) {
            throw new IOException("OOXML ZIP 不包含条目");
        }
    }

    private static Map<String, ZipEntry> inspectZipDirectory(ZipFile zip)
            throws IOException {
        Map<String, ZipEntry> result = new LinkedHashMap<>();
        Enumeration<? extends ZipEntry> enumeration = zip.entries();
        int count = 0;
        long total = 0L;
        while (enumeration.hasMoreElements()) {
            ZipEntry entry = enumeration.nextElement();
            count++;
            if (count > MAX_ZIP_ENTRIES) {
                throw new IOException("OOXML ZIP 条目数量超过限制");
            }
            String name = validateZipEntryName(entry.getName());
            long size = entry.getSize();
            if (size > MAX_ZIP_ENTRY_BYTES) {
                throw new IOException("OOXML ZIP 单个条目超过限制：" + name);
            }
            if (size >= 0L) {
                total += size;
                if (total > MAX_ZIP_TOTAL_BYTES) {
                    throw new IOException("OOXML ZIP 总解压大小超过限制");
                }
            }
            if (result.put(name, entry) != null) {
                throw new IOException("OOXML ZIP 包含重复条目：" + name);
            }
        }
        return result;
    }

    private static String validateZipEntryName(String name) throws IOException {
        if (name == null
                || name.isEmpty()
                || name.length() > MAX_ZIP_ENTRY_NAME_LENGTH
                || name.startsWith("/")
                || name.startsWith("\\")
                || name.indexOf('\\') >= 0
                || name.indexOf('\0') >= 0
                || name.indexOf(':') >= 0) {
            throw new IOException("OOXML ZIP 条目路径无效");
        }
        for (String segment : name.split("/")) {
            if ("..".equals(segment) || ".".equals(segment)) {
                throw new IOException("OOXML ZIP 条目包含不安全路径：" + name);
            }
        }
        return name;
    }

    private static ZipEntry requireEntry(Map<String, ZipEntry> entries, String name)
            throws IOException {
        ZipEntry entry = entries.get(name);
        if (entry == null || entry.isDirectory()) {
            throw new IOException("OOXML 缺少必要部件：" + name);
        }
        return entry;
    }

    private static byte[] readZipEntry(ZipFile zip, ZipEntry entry) throws IOException {
        long declaredSize = entry.getSize();
        if (declaredSize > MAX_ZIP_ENTRY_BYTES) {
            throw new IOException("OOXML ZIP 单个条目超过限制：" + entry.getName());
        }
        int initialSize = declaredSize > 0L
                ? (int) Math.min(declaredSize, 64L * 1024L) : 8 * 1024;
        ByteArrayOutputStream output = new ByteArrayOutputStream(initialSize);
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        long total = 0L;
        try (InputStream input = new BufferedInputStream(zip.getInputStream(entry))) {
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_ZIP_ENTRY_BYTES) {
                    throw new IOException(
                            "OOXML ZIP 单个条目实际大小超过限制：" + entry.getName());
                }
                output.write(buffer, 0, read);
            }
        }
        return output.toByteArray();
    }

    private static void writeZipAtomically(
            File file,
            final Map<String, String> parts) throws IOException {
        atomicWrite(file, output -> {
            ZipOutputStream zip = new ZipOutputStream(
                    new BufferedOutputStream(new NonClosingOutputStream(output)));
            try {
                for (Map.Entry<String, String> part : parts.entrySet()) {
                    addZipEntry(zip, part.getKey(), part.getValue());
                }
                zip.finish();
            } finally {
                zip.close();
            }
        });
    }

    private static void addZipEntry(
            ZipOutputStream zip,
            String name,
            String content) throws IOException {
        validateZipEntryName(name);
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_ZIP_ENTRY_BYTES) {
            throw new IOException("生成的 OOXML 部件超过限制：" + name);
        }
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(System.currentTimeMillis());
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }

    private static void atomicWrite(File file, StreamWriter writer) throws IOException {
        ensureWritableTarget(file);
        AtomicFile atomicFile = new AtomicFile(file);
        FileOutputStream output = null;
        try {
            output = atomicFile.startWrite();
            writer.write(output);
            output.flush();
            atomicFile.finishWrite(output);
            output = null;
        } catch (IOException | RuntimeException error) {
            if (output != null) {
                atomicFile.failWrite(output);
            }
            throw error;
        }
    }

    private static XmlPullParser newSafeParser(byte[] xml) throws IOException {
        rejectDangerousXml(xml);
        XmlPullParser parser = Xml.newPullParser();
        try {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
            parser.setInput(new ByteArrayInputStream(xml), "UTF-8");
        } catch (XmlPullParserException error) {
            throw new IOException("XML 解析器初始化失败", error);
        }
        return parser;
    }

    private static void rejectDangerousXml(byte[] xml) throws IOException {
        if (containsAsciiIgnoreCase(xml, "<!DOCTYPE")
                || containsAsciiIgnoreCase(xml, "<!ENTITY")) {
            throw new IOException("OOXML XML 包含不允许的外部实体声明");
        }
    }

    private static boolean containsAsciiIgnoreCase(byte[] data, String pattern) {
        byte[] expected = pattern.getBytes(StandardCharsets.US_ASCII);
        if (expected.length == 0 || data.length < expected.length) {
            return false;
        }
        for (int start = 0; start <= data.length - expected.length; start++) {
            boolean matches = true;
            for (int offset = 0; offset < expected.length; offset++) {
                int value = data[start + offset] & 0xFF;
                if (value >= 'a' && value <= 'z') {
                    value -= ('a' - 'A');
                }
                int wanted = expected[offset] & 0xFF;
                if (wanted >= 'a' && wanted <= 'z') {
                    wanted -= ('a' - 'A');
                }
                if (value != wanted) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return true;
            }
        }
        return false;
    }

    private static void addWrappedPdfText(
            List<PdfLine> destination,
            String text,
            Paint paint,
            float maximumWidth,
            boolean title) {
        List<String> logicalLines = splitLines(text);
        if (logicalLines.isEmpty()) {
            return;
        }
        for (String logicalLine : logicalLines) {
            if (logicalLine.isEmpty()) {
                destination.add(new PdfLine("", title));
                continue;
            }
            char[] characters = logicalLine.toCharArray();
            int start = 0;
            while (start < characters.length) {
                int count = paint.breakText(
                        characters,
                        start,
                        characters.length - start,
                        maximumWidth,
                        null);
                if (count <= 0) {
                    count = Character.charCount(
                            Character.codePointAt(characters, start, characters.length));
                }
                int end = Math.min(characters.length, start + count);
                if (end < characters.length
                        && end > start
                        && Character.isHighSurrogate(characters[end - 1])
                        && Character.isLowSurrogate(characters[end])) {
                    end--;
                }
                if (end <= start) {
                    end = Math.min(characters.length, start + 1);
                }
                destination.add(new PdfLine(
                        new String(characters, start, end - start),
                        title));
                start = end;
            }
        }
    }

    private static void drawPdfPageNumber(Canvas canvas, int pageNumber) {
        Paint pagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pagePaint.setColor(0xFF6B7280);
        pagePaint.setTextSize(9f);
        pagePaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        String label = String.valueOf(pageNumber);
        float width = pagePaint.measureText(label);
        canvas.drawText(
                label,
                PDF_PAGE_WIDTH - PDF_MARGIN - width,
                PDF_PAGE_HEIGHT - 20f,
                pagePaint);
    }

    private static List<String> splitLines(String text) {
        List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        int start = 0;
        for (int index = 0; index < text.length(); index++) {
            char value = text.charAt(index);
            if (value != '\r' && value != '\n') {
                continue;
            }
            result.add(text.substring(start, index));
            if (value == '\r'
                    && index + 1 < text.length()
                    && text.charAt(index + 1) == '\n') {
                index++;
            }
            start = index + 1;
        }
        result.add(text.substring(start));
        return result;
    }

    private static List<String> splitTabs(String row) {
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int index = 0; index < row.length(); index++) {
            if (row.charAt(index) == '\t') {
                result.add(row.substring(start, index));
                start = index + 1;
            }
        }
        result.add(row.substring(start));
        return result;
    }

    private static String safeSheetName(String title) {
        String value = sanitizeXmlText(title == null ? "" : title).trim();
        if (value.isEmpty()) {
            value = "记录";
        }
        value = value.replaceAll("[\\\\/:?*\\[\\]]", "_");
        while (value.startsWith("'")) {
            value = value.substring(1);
        }
        while (value.endsWith("'")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isEmpty()) {
            value = "记录";
        }
        if (value.length() > 31) {
            value = value.substring(0, 31);
            if (Character.isHighSurrogate(value.charAt(value.length() - 1))) {
                value = value.substring(0, value.length() - 1);
            }
        }
        return value;
    }

    private static String columnName(int zeroBasedIndex) {
        StringBuilder result = new StringBuilder();
        int value = zeroBasedIndex + 1;
        while (value > 0) {
            int remainder = (value - 1) % 26;
            result.append((char) ('A' + remainder));
            value = (value - 1) / 26;
        }
        return result.reverse().toString();
    }

    private static int columnIndex(String reference) {
        if (reference == null || reference.isEmpty()) {
            return -1;
        }
        long value = 0L;
        boolean found = false;
        for (int index = 0; index < reference.length(); index++) {
            char character = reference.charAt(index);
            if (character == '$') {
                continue;
            }
            if (character >= 'a' && character <= 'z') {
                character = (char) (character - ('a' - 'A'));
            }
            if (character < 'A' || character > 'Z') {
                break;
            }
            found = true;
            value = value * 26L + (character - 'A' + 1);
            if (value > MAX_XLSX_COLUMNS) {
                return MAX_XLSX_COLUMNS;
            }
        }
        return found ? (int) value - 1 : -1;
    }

    private static int worksheetRowIndex(String reference) {
        if (reference == null || reference.trim().isEmpty()) {
            return -1;
        }
        String value = reference.trim();
        long row = 0L;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                return -1;
            }
            row = row * 10L + character - '0';
            if (row > MAX_XLSX_ROWS) {
                return MAX_XLSX_ROWS;
            }
        }
        return row <= 0L ? -1 : (int) row - 1;
    }

    private static String attribute(XmlPullParser parser, String localName) {
        for (int index = 0; index < parser.getAttributeCount(); index++) {
            if (localName.equals(parser.getAttributeName(index))) {
                return parser.getAttributeValue(index);
            }
        }
        return null;
    }

    private static boolean isWordNamespace(String namespace) {
        return WORD_NAMESPACE.equals(namespace) || WORD_STRICT_NAMESPACE.equals(namespace);
    }

    private static boolean isSpreadsheetNamespace(String namespace) {
        return SPREADSHEET_NAMESPACE.equals(namespace)
                || SPREADSHEET_STRICT_NAMESPACE.equals(namespace);
    }

    private static String normalizeCellForText(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return value.replace('\t', ' ')
                .replace('\r', ' ')
                .replace('\n', ' ');
    }

    private static String xmlEscape(String value) {
        String sanitized = sanitizeXmlText(value);
        StringBuilder result = new StringBuilder(sanitized.length() + 16);
        for (int index = 0; index < sanitized.length(); index++) {
            char character = sanitized.charAt(index);
            if (character == '&') {
                result.append("&amp;");
            } else if (character == '<') {
                result.append("&lt;");
            } else if (character == '>') {
                result.append("&gt;");
            } else if (character == '"') {
                result.append("&quot;");
            } else if (character == '\'') {
                result.append("&apos;");
            } else {
                result.append(character);
            }
        }
        return result.toString();
    }

    private static String sanitizeXmlText(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder result = new StringBuilder(value.length());
        for (int offset = 0; offset < value.length(); ) {
            int codePoint = value.codePointAt(offset);
            if (codePoint == 0x9
                    || codePoint == 0xA
                    || codePoint == 0xD
                    || (codePoint >= 0x20 && codePoint <= 0xD7FF)
                    || (codePoint >= 0xE000 && codePoint <= 0xFFFD)
                    || (codePoint >= 0x10000 && codePoint <= 0x10FFFF)) {
                result.appendCodePoint(codePoint);
            } else {
                result.append('\uFFFD');
            }
            offset += Character.charCount(codePoint);
        }
        return result.toString();
    }

    private static String normalizeFormat(String format) throws IOException {
        String value = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        while (value.startsWith(".")) {
            value = value.substring(1);
        }
        if (FORMAT_DOCX.equals(value)
                || "word".equals(value)
                || MIME_DOCX.equals(value)) {
            return FORMAT_DOCX;
        }
        if (FORMAT_XLSX.equals(value)
                || "excel".equals(value)
                || MIME_XLSX.equals(value)) {
            return FORMAT_XLSX;
        }
        if (FORMAT_PDF.equals(value) || MIME_PDF.equals(value)) {
            return FORMAT_PDF;
        }
        if (FORMAT_MARKDOWN.equals(value)
                || "markdown".equals(value)
                || MIME_MARKDOWN.equals(value)
                || "text/x-markdown".equals(value)) {
            return FORMAT_MARKDOWN;
        }
        throw new IOException("不支持的文档格式：" + format);
    }

    private static void ensureWritableTarget(File file) throws IOException {
        if (file == null) {
            throw new IOException("目标文件为空");
        }
        if (file.exists() && file.isDirectory()) {
            throw new IOException("目标路径是目录");
        }
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent == null) {
            throw new IOException("目标文件没有父目录");
        }
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("无法创建目标目录：" + parent);
        }
        if (!parent.isDirectory()) {
            throw new IOException("目标父路径不是目录");
        }
    }

    private static void ensureReadableFile(File file) throws IOException {
        if (file == null || !file.isFile() || !file.canRead()) {
            throw new IOException("文档不存在或不可读取");
        }
    }

    private static void ensureTextSize(String value, String label) throws IOException {
        if (value.length() > MAX_EDITABLE_TEXT_CHARS) {
            throw new IOException(label + "字符数量超过限制");
        }
    }

    private static void ensureGeneratedPartSize(StringBuilder content) throws IOException {
        if (content.length() > MAX_ZIP_ENTRY_BYTES) {
            throw new IOException("生成的 OOXML XML 部件超过限制");
        }
    }

    private static void appendLimited(StringBuilder destination, String value)
            throws IOException {
        if (value == null || value.isEmpty()) {
            return;
        }
        if ((long) destination.length() + value.length() > MAX_EDITABLE_TEXT_CHARS) {
            throw new IOException("文档可编辑内容超过限制");
        }
        destination.append(value);
    }

    private static void removeLastLineBreak(StringBuilder value) {
        if (value.length() > 0 && value.charAt(value.length() - 1) == '\n') {
            value.deleteCharAt(value.length() - 1);
        }
    }

    private static void readFully(InputStream input, byte[] target) throws IOException {
        int offset = 0;
        while (offset < target.length) {
            int read = input.read(target, offset, target.length - offset);
            if (read < 0) {
                throw new IOException("文件意外结束");
            }
            offset += read;
        }
    }

    private static String utcTimestamp() {
        SimpleDateFormat format =
                new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(System.currentTimeMillis());
    }

    private static String baseName(File file) {
        String name = file == null ? "记录" : file.getName();
        int separator = name.lastIndexOf('.');
        return separator > 0 ? name.substring(0, separator) : name;
    }

    private interface StreamWriter {
        void write(OutputStream output) throws IOException;
    }

    private static final class NonClosingOutputStream extends FilterOutputStream {
        private NonClosingOutputStream(OutputStream output) {
            super(output);
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }

    private static final class PdfLine {
        private final String text;
        private final boolean title;

        private PdfLine(String text, boolean title) {
            this.text = text;
            this.title = title;
        }
    }

    private static final class SheetReference {
        private final String name;
        private final String relationshipId;

        private SheetReference(String name, String relationshipId) {
            this.name = name;
            this.relationshipId = relationshipId;
        }
    }

    private static final class ResolvedSheet {
        private final String name;
        private final String path;

        private ResolvedSheet(String name, String path) {
            this.name = name;
            this.path = path;
        }
    }
}
