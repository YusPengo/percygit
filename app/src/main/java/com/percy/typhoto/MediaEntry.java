package com.percy.typhoto;

import android.net.Uri;

/**
 * 照片和视频列表使用的统一只读数据模型。
 */
public interface MediaEntry {
    enum Kind {
        PHOTO,
        VIDEO
    }

    Kind getKind();

    /**
     * 列表显示和分享使用的媒体地址。照片可能指向最近一次保存的标注结果。
     */
    Uri getUri();

    /**
     * 编辑时使用的原始媒体地址。
     */
    Uri getOriginalUri();

    String getDisplayName();

    long getCapturedAtMillis();

    /**
     * 仅用于媒体列表排序。导入、拼接和编辑结果按最近进入媒体库的时间排列，
     * 不改变界面右侧显示的拍摄/导入时间。
     */
    long getListOrderAtMillis();

    long getDurationMs();

    String getMimeType();
}
