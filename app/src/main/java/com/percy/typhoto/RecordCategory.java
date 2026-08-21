package com.percy.typhoto;

import androidx.annotation.NonNull;

/** 用户可增加和改名的文件记录类别标签。 */
public final class RecordCategory {
    private final long id;
    private final String name;
    private final long modifiedAt;

    public RecordCategory(long id, @NonNull String name, long modifiedAt) {
        this.id = id;
        this.name = name;
        this.modifiedAt = modifiedAt;
    }

    public long getId() {
        return id;
    }

    @NonNull
    public String getName() {
        return name;
    }

    public long getModifiedAt() {
        return modifiedAt;
    }
}
