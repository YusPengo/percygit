package com.percy.typhoto;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class MainActivity extends AppCompatActivity {
    private static final String STATE_SELECTED_PAGE = "selected_page";
    private static final String FEATURE_CAPTURE_CENTER = "capture_center";
    private static final String FEATURE_FILE_RECORDS = "file_records";
    private static final String FEATURE_SCAN = "scan";
    private static final String FEATURE_OBJECT_RECOGNITION = "object_recognition";
    private static final String FEATURE_TODO = "todo";
    private static final String FEATURE_COUNTDOWN_REMINDER = "countdown_reminder";
    private static final String FEATURE_SCREEN_CAPTURE = "screen_capture";
    private static final int SEARCH_PRIORITY_LABEL = 1;
    private static final int SEARCH_PRIORITY_DIRECT = 2;

    private static final int PAGE_FEATURE_HOME = 0;
    private static final int PAGE_CAPTURE_LANDING = 1;
    private static final int PAGE_CAPTURE_TOOLS = 2;

    private static final int TAB_HOME = 0;
    private static final int TAB_CAPTURE = 1;

    private View[] pages;
    private AppCompatButton[] tabs;
    private GridLayout homeFeatureGrid;
    private EditText homeFeatureSearch;
    private TextView homeFeatureEmpty;
    private final List<HomeFeature> homeFeatures = new ArrayList<>();
    private final Map<String, HomeFeature> homeFeaturesById = new LinkedHashMap<>();
    private final List<HomeFeature> visibleHomeFeatures = new ArrayList<>();
    private int currentPage = PAGE_FEATURE_HOME;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        UiInsets.applySafeDrawing(findViewById(R.id.main_root));

        pages = new View[]{
                findViewById(R.id.page_feature_home),
                findViewById(R.id.page_home),
                findViewById(R.id.page_capture)
        };
        tabs = new AppCompatButton[]{
                findViewById(R.id.tab_home),
                findViewById(R.id.tab_capture)
        };
        homeFeatureGrid = findViewById(R.id.home_feature_grid);
        homeFeatureSearch = findViewById(R.id.home_feature_search);
        homeFeatureEmpty = findViewById(R.id.home_feature_empty);

        tabs[TAB_HOME].setOnClickListener(view -> showTab(TAB_HOME));
        tabs[TAB_CAPTURE].setOnClickListener(
                view -> openCamera(CameraActivity.INITIAL_MODE_PHOTO));
        findViewById(R.id.tab_file_records).setOnClickListener(
                view -> openFileRecords());
        findViewById(R.id.tab_scan).setOnClickListener(view -> openScanHome());
        findViewById(R.id.tab_object_recognition).setOnClickListener(
                view -> openObjectRecognition());
        findViewById(R.id.tab_todo).setOnClickListener(view -> openTodo());

        findViewById(R.id.button_home_capture).setOnClickListener(
                view -> openCamera(CameraActivity.INITIAL_MODE_PHOTO));
        findViewById(R.id.button_home_media).setOnClickListener(
                view -> openFileRecords());

        findViewById(R.id.button_capture_photo).setOnClickListener(
                view -> openCamera(CameraActivity.INITIAL_MODE_PHOTO));
        findViewById(R.id.button_capture_video).setOnClickListener(
                view -> openCamera(CameraActivity.INITIAL_MODE_VIDEO));

        registerHomeFeatures();
        attachRenamableLabels();
        configureHomeSearch();

        int restoredPage = savedInstanceState == null
                ? PAGE_FEATURE_HOME
                : savedInstanceState.getInt(STATE_SELECTED_PAGE, PAGE_FEATURE_HOME);
        showPage(restoredPage, tabForPage(restoredPage));
        handleIncomingShare(getIntent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (homeFeatureSearch != null) {
            filterHomeFeatures(homeFeatureSearch.getText().toString());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingShare(intent);
    }

    @SuppressWarnings("deprecation")
    private void handleIncomingShare(Intent source) {
        if (source == null
                || (!Intent.ACTION_SEND.equals(source.getAction())
                && !Intent.ACTION_SEND_MULTIPLE.equals(source.getAction()))) {
            return;
        }
        LinkedHashSet<Uri> uniqueUris = new LinkedHashSet<>();
        if (Intent.ACTION_SEND.equals(source.getAction())) {
            Uri single = source.getParcelableExtra(Intent.EXTRA_STREAM);
            if (single != null) {
                uniqueUris.add(single);
            }
        } else {
            ArrayList<Uri> multiple =
                    source.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (multiple != null) {
                uniqueUris.addAll(multiple);
            }
        }
        ClipData incomingClip = source.getClipData();
        if (incomingClip != null) {
            for (int index = 0; index < incomingClip.getItemCount(); index++) {
                Uri uri = incomingClip.getItemAt(index).getUri();
                if (uri != null) {
                    uniqueUris.add(uri);
                }
            }
        }
        if (uniqueUris.isEmpty()) {
            return;
        }
        ArrayList<Uri> sharedUris = new ArrayList<>();
        for (Uri uri : uniqueUris) {
            if (sharedUris.size() >= 100) {
                break;
            }
            if (uri != null && "content".equalsIgnoreCase(uri.getScheme())) {
                sharedUris.add(uri);
            }
        }
        if (sharedUris.isEmpty()) {
            Toast.makeText(this, R.string.main_share_no_supported_files, Toast.LENGTH_LONG)
                    .show();
            return;
        }
        Intent target = new Intent(this, FileRecordActivity.class);
        target.putParcelableArrayListExtra(FileRecordActivity.EXTRA_SHARED_URIS, sharedUris);
        target.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ClipData targetClip = ClipData.newRawUri("Ty shared file", sharedUris.get(0));
        for (int index = 1; index < sharedUris.size(); index++) {
            targetClip.addItem(new ClipData.Item(sharedUris.get(index)));
        }
        target.setClipData(targetClip);
        source.setAction(null);
        source.removeExtra(Intent.EXTRA_STREAM);
        source.setClipData(null);
        startActivity(target);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_SELECTED_PAGE, currentPage);
    }

    private void showTab(int selectedTab) {
        if (selectedTab == TAB_CAPTURE) {
            showPage(PAGE_CAPTURE_LANDING, TAB_CAPTURE);
        } else {
            showPage(PAGE_FEATURE_HOME, TAB_HOME);
        }
    }

    private void showPage(int selectedPage, int selectedTab) {
        int requestedPage = selectedPage == PAGE_CAPTURE_TOOLS
                ? PAGE_CAPTURE_LANDING
                : selectedPage;
        int safePage = requestedPage >= 0 && requestedPage < pages.length
                ? requestedPage
                : PAGE_FEATURE_HOME;
        int safeTab = selectedTab >= 0 && selectedTab < tabs.length
                ? selectedTab
                : TAB_HOME;
        for (int index = 0; index < pages.length; index++) {
            pages[index].setVisibility(index == safePage ? View.VISIBLE : View.GONE);
        }
        for (int index = 0; index < tabs.length; index++) {
            boolean selected = index == safeTab;
            tabs[index].setSelected(selected);
        }
        currentPage = safePage;
    }

    private int tabForPage(int page) {
        if (page == PAGE_CAPTURE_LANDING
                || page == PAGE_CAPTURE_TOOLS) {
            return TAB_CAPTURE;
        }
        return TAB_HOME;
    }

    private void openCamera(String initialMode) {
        // 相机“返回主页面”通过 finish() 返回当前 Activity；
        // 启动前先把底层页面切回首页，确保返回后不会停留在拍摄落地页。
        showPage(PAGE_FEATURE_HOME, TAB_HOME);
        Intent intent = new Intent(this, CameraActivity.class);
        intent.putExtra(CameraActivity.EXTRA_INITIAL_CAPTURE_MODE, initialMode);
        startActivity(intent);
    }

    private void registerHomeFeatures() {
        HomeFeature captureCenter = addHomeFeature(
                FEATURE_CAPTURE_CENTER,
                R.id.home_feature_capture_center,
                "拍摄中心 功能入口 camera capture",
                () -> openCamera(CameraActivity.INITIAL_MODE_PHOTO));
        addSearchTarget(
                captureCenter,
                R.id.button_home_capture,
                null,
                "进入拍摄 拍摄界面 camera capture",
                () -> openCamera(CameraActivity.INITIAL_MODE_PHOTO));
        addSearchTarget(
                captureCenter,
                R.id.button_home_media,
                null,
                "照片和视频 图库 媒体列表 查看结果 gallery media",
                () -> openFileRecords());
        addSearchTarget(
                captureCenter,
                R.id.button_capture_photo,
                null,
                "拍照 照片 相机 photo camera",
                () -> openCamera(CameraActivity.INITIAL_MODE_PHOTO));
        addSearchTarget(
                captureCenter,
                R.id.button_capture_video,
                null,
                "录像 录制 视频 相机 video record",
                () -> openCamera(CameraActivity.INITIAL_MODE_VIDEO));
        addPersistedSearchTarget(
                captureCenter,
                "main_open_gallery",
                R.string.main_open_gallery,
                "照片和视频 媒体列表 查看结果 时间标注 gallery media",
                () -> openFileRecords());
        addPersistedSearchTarget(
                captureCenter,
                "media_import_photo",
                R.string.import_photo,
                "图片 相册 importphoto import image",
                () -> openFileRecords(FileRecordActivity.ACTION_IMPORT_PHOTO));
        addPersistedSearchTarget(
                captureCenter,
                "media_import_video",
                R.string.import_video,
                "影片 importvideo import video",
                () -> openFileRecords(FileRecordActivity.ACTION_IMPORT_VIDEO));
        addPersistedSearchTarget(
                captureCenter,
                "media_photo_collage",
                R.string.photo_collage,
                "照片拼接 多图 视窗布局 photocollage collage photo",
                () -> openFileRecords(FileRecordActivity.ACTION_PHOTO_COLLAGE));
        addPersistedSearchTarget(
                captureCenter,
                "media_video_concat",
                R.string.video_concat,
                "合并 多视频 剪辑 videoconcat concat video merge",
                () -> openFileRecords(FileRecordActivity.ACTION_VIDEO_CONCAT));
        addPersistedSearchTarget(
                captureCenter,
                "main_media_import",
                R.string.main_media_import,
                "导入 媒体 import",
                () -> openFileRecords());
        addPersistedSearchTarget(
                captureCenter,
                "main_media_combine",
                R.string.main_media_combine,
                "组合 拼图 拼接 combine",
                () -> openFileRecords());
        addPersistedSearchTarget(
                captureCenter,
                "main_media_edit",
                R.string.main_media_edit,
                "标注 编辑 裁剪 旋转 框选 箭头 文本 马赛克 edit crop rotate mosaic",
                () -> openFileRecords());
        addPersistedSearchTarget(
                captureCenter,
                "main_media_output",
                R.string.main_media_output,
                "背景音乐 持续时间 保存 分享 本地 蓝牙 微信 企业微信 输出 "
                        + "music duration save share export",
                () -> openFileRecords());
        HomeFeature fileRecords = addHomeFeature(
                FEATURE_FILE_RECORDS,
                R.id.home_feature_file_records,
                "文件记录 记录分类 类别标签 文字记录 语音记录 视频记录 "
                        + "word excel pdf docx xlsx 文档 录音 导入 编辑 保存 导出",
                this::openFileRecords);
        addPersistedSearchTarget(
                fileRecords,
                "file_records_new_document",
                R.string.file_records_new_document,
                "新建文档 新增word excel pdf docx xlsx 文字记录 newdoc",
                () -> openFileRecords(FileRecordActivity.ACTION_NEW_DOCUMENT));
        addPersistedSearchTarget(
                fileRecords,
                "file_records_import_document",
                R.string.file_records_import_document,
                "导入文档 word excel pdf docx xlsx 文字记录 importdoc",
                () -> openFileRecords(FileRecordActivity.ACTION_IMPORT_DOCUMENT));
        addPersistedSearchTarget(
                fileRecords,
                "file_records_new_audio",
                R.string.file_records_new_audio,
                "录音 新建录音 新增语音 语音记录 newaudio",
                () -> openFileRecords(FileRecordActivity.ACTION_NEW_AUDIO));
        addPersistedSearchTarget(
                fileRecords,
                "file_records_import_audio",
                R.string.file_records_import_audio,
                "导入录音 音频 语音记录 importaudio",
                () -> openFileRecords(FileRecordActivity.ACTION_IMPORT_AUDIO));
        addPersistedSearchTarget(
                fileRecords,
                "file_records_new_video",
                R.string.file_records_new_video,
                "录像 新建录像 新增视频 视频记录 newvideo",
                () -> openFileRecords(FileRecordActivity.ACTION_NEW_VIDEO));
        addPersistedSearchTarget(
                fileRecords,
                "file_records_import_video",
                R.string.file_records_import_video,
                "导入录像 影片 视频记录 importvideo",
                () -> openFileRecords(FileRecordActivity.ACTION_IMPORT_VIDEO));
        HomeFeature scan = addHomeFeature(
                FEATURE_SCAN,
                R.id.home_feature_scan,
                "扫描 扫码 条码 二维码 QR Code128 盘点 计数 称重 OCR 文档 书籍 扫描枪 扫码枪",
                this::openScanHome);
        addPersistedSearchTarget(scan, "scan_create_count", R.string.scan_create_count,
                "新建扫码计数文件 盘点 batch scan", this::openScanHome);
        addPersistedSearchTarget(scan, "scan_create_weight", R.string.scan_create_weight,
                "新建扫码称重文件 重量 weight", this::openScanHome);
        addPersistedSearchTarget(scan, "scan_continue", R.string.scan_continue,
                "连续扫码 相机识别 手输 OCR 相册导入", this::openScanHome);
        addPersistedSearchTarget(scan, "scan_create_document", R.string.scan_create_document,
                "OCR扫描 单拍 连拍 连续拍照 扫描一本书 原色 黑白 PDF Word 文件夹", this::openScanHome);
        HomeFeature objectRecognition = addHomeFeature(
                FEATURE_OBJECT_RECOGNITION,
                R.id.home_feature_object_recognition,
                "识物 物品识别 目标检测 图像分类 联网查询 物品记录 object recognition",
                this::openObjectRecognition);
        addPersistedSearchTarget(
                objectRecognition,
                "object_identify",
                R.string.object_identify,
                "识别物品 圈选目标 离线识别 联网查询 识物结果",
                this::openObjectRecognition);
        HomeFeature todo = addHomeFeature(
                FEATURE_TODO,
                R.id.home_feature_todo,
                "待办 任务 日程 提醒 重复 子任务 附件 日历 四象限 重要 紧急 todo task",
                this::openTodo);
        addPersistedSearchTarget(
                todo,
                "todo_new",
                R.string.todo_new,
                "新建待办 新增任务 准备做什么 task create",
                () -> startActivity(new Intent(this, TodoEditActivity.class)));
        addPersistedSearchTarget(
                todo,
                "todo_quadrant",
                R.string.todo_quadrant_title,
                "四象限 重要且紧急 重要不紧急 不重要但紧急 eisenhower",
                () -> startActivity(new Intent(this, TodoQuadrantActivity.class)));
        addPersistedSearchTarget(
                todo,
                "todo_calendar",
                R.string.todo_calendar_title,
                "待办日历 日期 时间 提醒 calendar schedule",
                () -> startActivity(new Intent(this, TodoCalendarActivity.class)));
        HomeFeature countdownReminder = addHomeFeature(
                FEATURE_COUNTDOWN_REMINDER,
                R.id.home_feature_countdown_reminder,
                "倒记提醒 倒计时 到期提醒 闹钟 后台通知 弹窗 countdown timer alarm reminder",
                this::openCountdownReminder);
        addPersistedSearchTarget(
                countdownReminder,
                "countdown_reminder_new",
                R.string.countdown_new,
                "新建倒记提醒 新增倒计时 定时通知 到期弹窗",
                this::openCountdownReminder);
        HomeFeature screenCapture = addHomeFeature(
                FEATURE_SCREEN_CAPTURE,
                R.id.home_feature_screen_capture,
                "录屏截图 屏幕录制 屏幕截图 截屏 悬浮控制 批量分享 screen capture record",
                this::openScreenCapture);
        addPersistedSearchTarget(
                screenCapture,
                "screen_capture_start",
                R.string.screen_capture_title,
                "开始录屏 开始截图 停止录屏 悬浮栏 分享录制文件",
                this::openScreenCapture);
    }

    private void openScanHome() {
        startActivity(new Intent(this, ScanHomeActivity.class));
    }

    private void openObjectRecognition() {
        startActivity(new Intent(this, ObjectRecognitionActivity.class));
    }

    private void openTodo() {
        startActivity(new Intent(this, TodoActivity.class));
    }

    private void openCountdownReminder() {
        startActivity(new Intent(this, CountdownReminderActivity.class));
    }

    private void openScreenCapture() {
        startActivity(new Intent(this, ScreenCaptureActivity.class));
    }

    private void openFileRecords() {
        startActivity(new Intent(this, FileRecordActivity.class));
    }

    private void openFileRecords(String startAction) {
        Intent intent = new Intent(this, FileRecordActivity.class);
        intent.putExtra(FileRecordActivity.EXTRA_START_ACTION, startAction);
        startActivity(intent);
    }

    private HomeFeature addHomeFeature(
            String featureId,
            int viewId,
            String keywords,
            Runnable action) {
        if (homeFeaturesById.containsKey(featureId)) {
            throw new IllegalStateException("Duplicate home feature id: " + featureId);
        }
        AppCompatButton button = findViewById(viewId);
        HomeFeature feature = new HomeFeature(button, keywords, action);
        button.setOnClickListener(view -> {
            if (feature.filteredAction != null) {
                feature.filteredAction.run();
            } else {
                feature.defaultAction.run();
            }
        });
        homeFeatures.add(feature);
        homeFeaturesById.put(featureId, feature);
        return feature;
    }

    private void addSearchTarget(
            HomeFeature feature,
            int labelViewId,
            String primaryName,
            String keywords,
            Runnable action) {
        TextView labelView = labelViewId == View.NO_ID
                ? null
                : findViewById(labelViewId);
        feature.searchTargets.add(
                new SearchTarget(
                        labelView,
                        null,
                        primaryName,
                        keywords,
                        SEARCH_PRIORITY_LABEL,
                        action));
    }

    private void addPersistedSearchTarget(
            HomeFeature feature,
            String preferenceKey,
            int defaultNameResource,
            String keywords,
            Runnable action) {
        String defaultName = getString(defaultNameResource);
        feature.searchTargets.add(
                new SearchTarget(
                        null,
                        preferenceKey,
                        defaultName,
                        keywords,
                        SEARCH_PRIORITY_DIRECT,
                        action));
    }

    private void configureHomeSearch() {
        homeFeatureSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(
                    CharSequence text, int start, int count, int after) {
                // 无需处理。
            }

            @Override
            public void onTextChanged(
                    CharSequence text, int start, int before, int count) {
                filterHomeFeatures(text == null ? "" : text.toString());
            }

            @Override
            public void afterTextChanged(Editable editable) {
                // 无需处理。
            }
        });
        homeFeatureSearch.setOnClickListener(
                view -> filterHomeFeatures(homeFeatureSearch.getText().toString()));
        homeFeatureSearch.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) {
                return false;
            }
            filterHomeFeatures(homeFeatureSearch.getText().toString());
            if (visibleHomeFeatures.size() == 1) {
                visibleHomeFeatures.get(0).button.performClick();
            }
            return true;
        });
        filterHomeFeatures("");
    }

    private void filterHomeFeatures(String query) {
        String normalizedQuery = normalizeSearchText(query);
        visibleHomeFeatures.clear();
        homeFeatureGrid.removeAllViews();
        for (HomeFeature feature : homeFeatures) {
            feature.filteredAction = null;
            String searchable = normalizeSearchText(
                    feature.button.getText() + " " + feature.keywords);
            List<SearchTarget> matchedTargets = new ArrayList<>();
            List<SearchTarget> exactTargets = new ArrayList<>();
            if (!normalizedQuery.isEmpty()) {
                for (SearchTarget target : feature.searchTargets) {
                    if (target.matches(normalizedQuery)) {
                        matchedTargets.add(target);
                        if (target.isExact(normalizedQuery)) {
                            exactTargets.add(target);
                        }
                    }
                }
            }
            boolean featureMatches = normalizedQuery.isEmpty()
                    || searchable.contains(normalizedQuery)
                    || !matchedTargets.isEmpty();
            if (featureMatches) {
                SearchTarget exactTarget =
                        selectUniqueHighestPriority(exactTargets);
                if (exactTarget != null) {
                    feature.filteredAction = exactTarget.action;
                } else if (matchedTargets.size() == 1) {
                    feature.filteredAction = matchedTargets.get(0).action;
                }
                visibleHomeFeatures.add(feature);
                int visibleIndex = visibleHomeFeatures.size() - 1;
                GridLayout.LayoutParams layoutParams =
                        (GridLayout.LayoutParams) feature.button.getLayoutParams();
                layoutParams.columnSpec = GridLayout.spec(visibleIndex % 2, 1, 1f);
                layoutParams.rowSpec = GridLayout.spec(visibleIndex / 2, 1);
                feature.button.setLayoutParams(layoutParams);
                homeFeatureGrid.addView(feature.button);
            }
        }
        homeFeatureGrid.setVisibility(
                visibleHomeFeatures.isEmpty() ? View.GONE : View.VISIBLE);
        homeFeatureEmpty.setVisibility(
                visibleHomeFeatures.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private static SearchTarget selectUniqueHighestPriority(
            List<SearchTarget> targets) {
        SearchTarget selected = null;
        boolean duplicatedPriority = false;
        for (SearchTarget target : targets) {
            if (selected == null || target.priority > selected.priority) {
                selected = target;
                duplicatedPriority = false;
            } else if (target.priority == selected.priority) {
                duplicatedPriority = true;
            }
        }
        return duplicatedPriority ? null : selected;
    }

    private void refreshHomeSearchAfterRename() {
        if (homeFeatureGrid == null || homeFeatureSearch == null) {
            return;
        }
        homeFeatureGrid.post(
                () -> {
                    filterHomeFeatures(homeFeatureSearch.getText().toString());
                });
    }

    private static String normalizeSearchText(CharSequence value) {
        return value == null
                ? ""
                : value.toString()
                        .toLowerCase(Locale.ROOT)
                        .replace(" ", "")
                        .replace("\n", "")
                        .trim();
    }

    private void attachRenamableLabels() {
        attach(R.id.home_feature_title, "main_feature_home_title", 20);
        attach(R.id.home_feature_subtitle, "main_feature_home_subtitle", 48);
        attachHomeFeature(
                R.id.home_feature_capture_center, "main_feature_capture_center", 16);
        attachHomeFeature(
                R.id.home_feature_file_records, "main_feature_file_records", 16);
        attachHomeFeature(R.id.home_feature_scan, "main_feature_scan", 16);
        attachHomeFeature(
                R.id.home_feature_object_recognition,
                "main_feature_object_recognition",
                16);
        attachHomeFeature(R.id.home_feature_todo, "main_feature_todo", 16);
        attachHomeFeature(
                R.id.home_feature_countdown_reminder,
                "main_feature_countdown_reminder",
                16);
        attachHomeFeature(
                R.id.home_feature_screen_capture,
                "main_feature_screen_capture",
                16);
        attach(R.id.main_title, "main_title", 24);
        attach(R.id.main_subtitle, "main_subtitle", 40);
        attachSearchable(R.id.button_home_capture, "main_home_capture", 12);
        attachSearchable(R.id.button_home_media, "main_home_media", 16);

        attach(R.id.capture_page_title, "main_capture_title", 20);
        attach(R.id.capture_page_subtitle, "main_capture_subtitle", 48);
        attachSearchable(R.id.button_capture_photo, "main_capture_photo", 12);
        attachSearchable(R.id.button_capture_video, "main_capture_video", 12);

        attach(R.id.rename_note, "main_rename_note", 36);
        attach(R.id.tab_home, "main_tab_home", 8);
        attach(R.id.tab_capture, "main_tab_capture", 8);
        attach(R.id.tab_file_records, "main_tab_file_records", 12);
        attach(R.id.tab_scan, "main_tab_scan", 8);
        attach(R.id.tab_object_recognition, "main_tab_object_recognition", 8);
        attach(R.id.tab_todo, "main_tab_todo", 8);
    }

    private void attachHomeFeature(int viewId, String key, int maxLength) {
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(viewId),
                key,
                maxLength,
                this::refreshHomeSearchAfterRename);
    }

    private void attachSearchable(int viewId, String key, int maxLength) {
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(viewId),
                key,
                maxLength,
                this::refreshHomeSearchAfterRename);
    }

    private void attach(int viewId, String key, int maxLength) {
        LabelRenameHelper.attach(
                this,
                (TextView) findViewById(viewId),
                key,
                maxLength);
    }

    private static final class HomeFeature {
        private final AppCompatButton button;
        private final String keywords;
        private final Runnable defaultAction;
        private final List<SearchTarget> searchTargets = new ArrayList<>();
        private Runnable filteredAction;

        private HomeFeature(
                AppCompatButton button,
                String keywords,
                Runnable action) {
            this.button = button;
            this.keywords = keywords;
            this.defaultAction = action;
        }
    }

    private final class SearchTarget {
        private final TextView labelView;
        private final String preferenceKey;
        private final String primaryName;
        private final String keywords;
        private final int priority;
        private final Runnable action;

        private SearchTarget(
                TextView labelView,
                String preferenceKey,
                String primaryName,
                String keywords,
                int priority,
                Runnable action) {
            this.labelView = labelView;
            this.preferenceKey = preferenceKey;
            this.primaryName = primaryName == null ? "" : primaryName;
            this.keywords = keywords;
            this.priority = priority;
            this.action = action;
        }

        private boolean matches(String normalizedQuery) {
            return searchableText().contains(normalizedQuery);
        }

        private boolean isExact(String normalizedQuery) {
            String currentLabel = normalizeSearchText(currentLabel());
            String normalizedPrimary = normalizeSearchText(primaryName);
            return (!currentLabel.isEmpty() && currentLabel.equals(normalizedQuery))
                    || (!normalizedPrimary.isEmpty()
                    && normalizedPrimary.equals(normalizedQuery));
        }

        private String searchableText() {
            return normalizeSearchText(
                    currentLabel() + " " + primaryName + " " + keywords);
        }

        private String currentLabel() {
            if (labelView != null) {
                return labelView.getText().toString();
            }
            if (preferenceKey == null || preferenceKey.isEmpty()) {
                return "";
            }
            return LabelRenameHelper.getDisplayName(
                    MainActivity.this,
                    preferenceKey,
                    primaryName);
        }
    }
}
