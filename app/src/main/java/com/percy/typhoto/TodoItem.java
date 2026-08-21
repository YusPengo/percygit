package com.percy.typhoto;

import java.util.ArrayList;
import java.util.List;

public final class TodoItem {
    public long id;
    public String title = "";
    public String description = "";
    public long dueAt;
    public boolean hasTime;
    public long reminderAt;
    public String repeatRule = TodoTimeUtils.REPEAT_NONE;
    public long repeatUntil;
    public boolean important;
    public boolean urgent;
    public boolean flagged;
    public String tag = "";
    public boolean completed;
    public long completedAt;
    public boolean repeatGenerated;
    public long createdAt;
    public long updatedAt;
    public int subtaskCount;
    public int completedSubtaskCount;
    public int attachmentCount;
    public final List<TodoSubtask> subtasks = new ArrayList<>();
    public final List<TodoAttachment> attachments = new ArrayList<>();
}
