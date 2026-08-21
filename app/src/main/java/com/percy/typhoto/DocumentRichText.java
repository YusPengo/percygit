package com.percy.typhoto;

import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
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
import android.util.Base64;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/** Ty Word 编辑器使用的轻量富文本持久化格式。 */
public final class DocumentRichText {
    private static final String PREFIX = "TYRICH1:";

    private DocumentRichText() {
    }

    @NonNull
    public static String encode(@NonNull Spanned source) {
        JSONArray spans = new JSONArray();
        for (Object span : source.getSpans(0, source.length(), Object.class)) {
            JSONObject item = serializeSpan(source, span);
            if (item != null) {
                spans.put(item);
            }
        }
        if (spans.length() == 0) {
            return source.toString();
        }
        try {
            JSONObject root = new JSONObject();
            root.put("text", source.toString());
            root.put("spans", spans);
            String encoded = Base64.encodeToString(
                    root.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            return PREFIX + encoded;
        } catch (JSONException error) {
            return source.toString();
        }
    }

    @NonNull
    public static Spanned decode(String stored) {
        String safe = stored == null ? "" : stored;
        if (!safe.startsWith(PREFIX)) {
            return new SpannableString(safe);
        }
        try {
            byte[] bytes = Base64.decode(safe.substring(PREFIX.length()), Base64.DEFAULT);
            JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            SpannableString result = new SpannableString(root.optString("text", ""));
            JSONArray spans = root.optJSONArray("spans");
            if (spans == null) {
                return result;
            }
            for (int index = 0; index < spans.length(); index++) {
                JSONObject item = spans.optJSONObject(index);
                if (item == null) {
                    continue;
                }
                int start = clamp(item.optInt("start"), 0, result.length());
                int end = clamp(item.optInt("end"), start, result.length());
                Object span = deserializeSpan(item);
                if (span != null && end > start) {
                    result.setSpan(span, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            return result;
        } catch (IllegalArgumentException | JSONException error) {
            return new SpannableString(safe);
        }
    }

    @NonNull
    public static String plainText(String stored) {
        return decode(stored).toString();
    }

    private static JSONObject serializeSpan(Spanned source, Object span) {
        String type;
        int value = 0;
        if (span instanceof StyleSpan) {
            type = "style";
            value = ((StyleSpan) span).getStyle();
        } else if (span instanceof UnderlineSpan) {
            type = "underline";
        } else if (span instanceof StrikethroughSpan) {
            type = "strike";
        } else if (span instanceof AbsoluteSizeSpan) {
            type = "size";
            value = ((AbsoluteSizeSpan) span).getSize();
        } else if (span instanceof ForegroundColorSpan) {
            type = "foreground";
            value = ((ForegroundColorSpan) span).getForegroundColor();
        } else if (span instanceof BackgroundColorSpan) {
            type = "background";
            value = ((BackgroundColorSpan) span).getBackgroundColor();
        } else if (span instanceof AlignmentSpan) {
            type = "alignment";
            Layout.Alignment alignment = ((AlignmentSpan) span).getAlignment();
            value = alignment == Layout.Alignment.ALIGN_CENTER ? 1
                    : alignment == Layout.Alignment.ALIGN_OPPOSITE ? 2 : 0;
        } else if (span instanceof BulletSpan) {
            type = "bullet";
        } else if (span instanceof LeadingMarginSpan) {
            type = "margin";
            value = ((LeadingMarginSpan) span).getLeadingMargin(true);
        } else {
            return null;
        }
        try {
            JSONObject item = new JSONObject();
            item.put("type", type);
            item.put("start", source.getSpanStart(span));
            item.put("end", source.getSpanEnd(span));
            item.put("value", value);
            return item;
        } catch (JSONException error) {
            return null;
        }
    }

    private static Object deserializeSpan(JSONObject item) {
        String type = item.optString("type", "");
        int value = item.optInt("value");
        switch (type) {
            case "style":
                return new StyleSpan(value);
            case "underline":
                return new UnderlineSpan();
            case "strike":
                return new StrikethroughSpan();
            case "size":
                return new AbsoluteSizeSpan(Math.max(8, Math.min(72, value)), true);
            case "foreground":
                return new ForegroundColorSpan(value);
            case "background":
                return new BackgroundColorSpan(value);
            case "alignment":
                return new AlignmentSpan.Standard(value == 1
                        ? Layout.Alignment.ALIGN_CENTER
                        : value == 2 ? Layout.Alignment.ALIGN_OPPOSITE
                        : Layout.Alignment.ALIGN_NORMAL);
            case "bullet":
                return new BulletSpan(24);
            case "margin":
                return new LeadingMarginSpan.Standard(Math.max(0, Math.min(240, value)));
            default:
                return null;
        }
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
