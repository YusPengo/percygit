package com.percy.typhoto;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.BulletSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import androidx.annotation.NonNull;

/** 无网络依赖的基础 Markdown 预览渲染器。 */
public final class MarkdownRenderer {
    private MarkdownRenderer() {
    }

    @NonNull
    public static Spanned render(String source, boolean darkMode) {
        String safe = source == null ? "" : source.replace("\r\n", "\n");
        SpannableStringBuilder result = new SpannableStringBuilder();
        boolean codeBlock = false;
        String[] lines = safe.split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (line.trim().startsWith("```")) {
                codeBlock = !codeBlock;
                continue;
            }
            int start = result.length();
            int heading = headingLevel(line);
            boolean bullet = line.startsWith("- ") || line.startsWith("* ");
            boolean quote = line.startsWith("> ");
            String content = heading > 0 ? line.substring(heading + 1)
                    : bullet || quote ? line.substring(2) : line;
            appendInline(result, content, darkMode);
            int end = result.length();
            if (heading > 0 && end > start) {
                int size = heading == 1 ? 28 : heading == 2 ? 23 : 19;
                result.setSpan(new StyleSpan(Typeface.BOLD), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                result.setSpan(new AbsoluteSizeSpan(size, true), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (bullet && end > start) {
                result.setSpan(new BulletSpan(24), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (quote && end > start) {
                result.setSpan(new LeadingMarginSpan.Standard(28), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                result.setSpan(new ForegroundColorSpan(
                                darkMode ? 0xFFB8C4D8 : 0xFF475467), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (codeBlock && end > start) {
                result.setSpan(new TypefaceSpan("monospace"), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                result.setSpan(new BackgroundColorSpan(
                                darkMode ? 0xFF303641 : 0xFFF2F4F7), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (index + 1 < lines.length) {
                result.append('\n');
            }
        }
        return result;
    }

    private static int headingLevel(String line) {
        int count = 0;
        while (count < line.length() && count < 3 && line.charAt(count) == '#') {
            count++;
        }
        return count > 0 && count < line.length() && line.charAt(count) == ' ' ? count : 0;
    }

    private static void appendInline(
            SpannableStringBuilder output, String line, boolean darkMode) {
        int cursor = 0;
        while (cursor < line.length()) {
            int bold = line.indexOf("**", cursor);
            int code = line.indexOf('`', cursor);
            int next = bold < 0 ? code : code < 0 ? bold : Math.min(bold, code);
            if (next < 0) {
                output.append(line.substring(cursor));
                return;
            }
            output.append(line.substring(cursor, next));
            if (next == bold) {
                int close = line.indexOf("**", next + 2);
                if (close < 0) {
                    output.append(line.substring(next));
                    return;
                }
                int start = output.length();
                output.append(line.substring(next + 2, close));
                output.setSpan(new StyleSpan(Typeface.BOLD), start, output.length(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                cursor = close + 2;
            } else {
                int close = line.indexOf('`', next + 1);
                if (close < 0) {
                    output.append(line.substring(next));
                    return;
                }
                int start = output.length();
                output.append(line.substring(next + 1, close));
                output.setSpan(new TypefaceSpan("monospace"), start, output.length(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                output.setSpan(new BackgroundColorSpan(
                                darkMode ? 0xFF303641 : 0xFFF2F4F7), start, output.length(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                cursor = close + 1;
            }
        }
    }
}
