package com.percy.typhoto;

import androidx.annotation.NonNull;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public final class TodoTimeUtils {
    public static final String REPEAT_NONE = "NONE";
    public static final String REPEAT_DAILY = "DAILY";
    public static final String REPEAT_WEEKLY = "WEEKLY";
    public static final String REPEAT_MONTHLY = "MONTHLY";
    public static final String REPEAT_YEARLY = "YEARLY";

    private TodoTimeUtils() {
    }

    public static long startOfDay(long time) {
        Calendar calendar = Calendar.getInstance(Locale.CHINA);
        calendar.setTimeInMillis(time);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    public static long combineDateAndTime(long date, int hour, int minute) {
        Calendar calendar = Calendar.getInstance(Locale.CHINA);
        calendar.setTimeInMillis(date);
        calendar.set(Calendar.HOUR_OF_DAY, hour);
        calendar.set(Calendar.MINUTE, minute);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    public static long nextOccurrence(long dueAt, @NonNull String repeatRule) {
        if (dueAt <= 0 || REPEAT_NONE.equals(repeatRule)) return 0;
        Calendar calendar = Calendar.getInstance(Locale.CHINA);
        calendar.setTimeInMillis(dueAt);
        switch (repeatRule) {
            case REPEAT_DAILY:
                calendar.add(Calendar.DAY_OF_YEAR, 1);
                break;
            case REPEAT_WEEKLY:
                calendar.add(Calendar.WEEK_OF_YEAR, 1);
                break;
            case REPEAT_MONTHLY:
                calendar.add(Calendar.MONTH, 1);
                break;
            case REPEAT_YEARLY:
                calendar.add(Calendar.YEAR, 1);
                break;
            default:
                return 0;
        }
        return calendar.getTimeInMillis();
    }

    @NonNull
    public static String formatDue(long dueAt, boolean hasTime) {
        if (dueAt <= 0) return "没有日期";
        String pattern = hasTime ? "yyyy-MM-dd HH:mm" : "yyyy-MM-dd";
        return new SimpleDateFormat(pattern, Locale.CHINA).format(new Date(dueAt));
    }

    @NonNull
    public static String formatShortDue(long dueAt, boolean hasTime) {
        if (dueAt <= 0) return "无日期";
        String pattern = hasTime ? "MM月dd日 HH:mm" : "MM月dd日";
        return new SimpleDateFormat(pattern, Locale.CHINA).format(new Date(dueAt));
    }

    @NonNull
    public static String repeatLabel(@NonNull String rule) {
        switch (rule) {
            case REPEAT_DAILY: return "每天";
            case REPEAT_WEEKLY: return "每周";
            case REPEAT_MONTHLY: return "每月";
            case REPEAT_YEARLY: return "每年";
            default: return "不重复";
        }
    }

    @NonNull
    public static String quadrantName(boolean important, boolean urgent) {
        if (important && urgent) return "Ⅰ 重要且紧急";
        if (important) return "Ⅱ 重要不紧急";
        if (urgent) return "Ⅲ 不重要但紧急";
        return "Ⅳ 不重要不紧急";
    }
}
