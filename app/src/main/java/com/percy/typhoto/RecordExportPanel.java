package com.percy.typhoto;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 文件记录的统一导出与分享面板。
 *
 * <p>“保存到本地”由调用方通过回调启动自己的
 * {@link Intent#ACTION_CREATE_DOCUMENT} 流程；分享选项统一使用
 * {@link RecordStorage#contentUri(android.content.Context, FileRecordEntry)}
 * 生成的受控 FileProvider URI。
 */
public final class RecordExportPanel {
    private static final String PACKAGE_WECHAT = "com.tencent.mm";
    private static final String PACKAGE_WECOM = "com.tencent.wework";
    private static final int MAX_PANEL_WIDTH_DP = 480;
    private static final int PANEL_HORIZONTAL_MARGIN_DP = 24;

    /** 调用方在这里启动“保存到本地”的文件选择流程。 */
    @FunctionalInterface
    public interface SaveToLocalCallback {
        void onSaveToLocal(@NonNull FileRecordEntry entry);
    }

    /** 批量保存时由调用页面启动系统文件夹选择器。 */
    @FunctionalInterface
    public interface SaveBatchToLocalCallback {
        void onSaveToLocal(@NonNull List<FileRecordEntry> entries);
    }

    private enum ShareTarget {
        BLUETOOTH,
        WECHAT,
        WECOM,
        OTHER
    }

    private RecordExportPanel() {
    }

    /**
     * 显示纵向导出与分享选项。
     *
     * @param activity 当前前台 Activity
     * @param entry 待导出的文件记录
     * @param saveToLocalCallback “保存到本地”回调
     */
    public static void show(
            @NonNull Activity activity,
            @NonNull FileRecordEntry entry,
            @NonNull SaveToLocalCallback saveToLocalCallback) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_record_export);
        dialog.setCanceledOnTouchOutside(true);

        View content = dialog.findViewById(R.id.record_export_panel);
        content.findViewById(R.id.button_record_export_local).setOnClickListener(view -> {
            dialog.dismiss();
            saveToLocalCallback.onSaveToLocal(entry);
        });
        content.findViewById(R.id.button_record_export_bluetooth).setOnClickListener(view -> {
            dialog.dismiss();
            share(activity, entry, ShareTarget.BLUETOOTH);
        });
        content.findViewById(R.id.button_record_export_wechat).setOnClickListener(view -> {
            dialog.dismiss();
            share(activity, entry, ShareTarget.WECHAT);
        });
        content.findViewById(R.id.button_record_export_wecom).setOnClickListener(view -> {
            dialog.dismiss();
            share(activity, entry, ShareTarget.WECOM);
        });
        content.findViewById(R.id.button_record_export_other).setOnClickListener(view -> {
            dialog.dismiss();
            share(activity, entry, ShareTarget.OTHER);
        });
        content.findViewById(R.id.button_record_export_cancel)
                .setOnClickListener(view -> dialog.dismiss());

        dialog.show();
        configureWindow(activity, dialog);
    }

    /** 显示与单文件一致的批量分享目标面板。 */
    public static void showBatch(
            @NonNull Activity activity,
            @NonNull List<FileRecordEntry> entries,
            @NonNull SaveBatchToLocalCallback saveToLocalCallback) {
        if (activity.isFinishing() || activity.isDestroyed() || entries.isEmpty()) {
            return;
        }
        List<FileRecordEntry> selected = new ArrayList<>(entries);
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_record_export);
        dialog.setCanceledOnTouchOutside(true);

        View content = dialog.findViewById(R.id.record_export_panel);
        content.findViewById(R.id.button_record_export_local).setOnClickListener(view -> {
            dialog.dismiss();
            saveToLocalCallback.onSaveToLocal(selected);
        });
        content.findViewById(R.id.button_record_export_bluetooth).setOnClickListener(view -> {
            dialog.dismiss();
            share(activity, selected, ShareTarget.BLUETOOTH);
        });
        content.findViewById(R.id.button_record_export_wechat).setOnClickListener(view -> {
            dialog.dismiss();
            share(activity, selected, ShareTarget.WECHAT);
        });
        content.findViewById(R.id.button_record_export_wecom).setOnClickListener(view -> {
            dialog.dismiss();
            share(activity, selected, ShareTarget.WECOM);
        });
        content.findViewById(R.id.button_record_export_other).setOnClickListener(view -> {
            dialog.dismiss();
            share(activity, selected, ShareTarget.OTHER);
        });
        content.findViewById(R.id.button_record_export_cancel)
                .setOnClickListener(view -> dialog.dismiss());

        dialog.show();
        configureWindow(activity, dialog);
    }

    private static void configureWindow(Activity activity, Dialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.dimAmount = 0.55f;
        window.setAttributes(attributes);

        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        int horizontalMargin = Math.round(
                PANEL_HORIZONTAL_MARGIN_DP * metrics.density) * 2;
        int maximumWidth = Math.round(MAX_PANEL_WIDTH_DP * metrics.density);
        int availableWidth = Math.max(1, metrics.widthPixels - horizontalMargin);
        window.setLayout(Math.min(maximumWidth, availableWidth),
                WindowManager.LayoutParams.WRAP_CONTENT);
    }

    private static void share(
            Activity activity,
            FileRecordEntry entry,
            ShareTarget target) {
        Uri contentUri;
        try {
            contentUri = RecordStorage.contentUri(activity, entry);
        } catch (IOException | RuntimeException error) {
            Toast.makeText(
                    activity,
                    activity.getString(
                            R.string.record_export_prepare_failed,
                            safeMessage(error)),
                    Toast.LENGTH_LONG).show();
            return;
        }

        Intent baseIntent = createShareIntent(activity, entry, contentUri);
        if (target == ShareTarget.BLUETOOTH) {
            shareToBluetooth(activity, baseIntent);
        } else if (target == ShareTarget.WECHAT) {
            shareToPackage(
                    activity,
                    baseIntent,
                    PACKAGE_WECHAT,
                    R.string.record_export_target_wechat);
        } else if (target == ShareTarget.WECOM) {
            shareToPackage(
                    activity,
                    baseIntent,
                    PACKAGE_WECOM,
                    R.string.record_export_target_wecom);
        } else {
            shareToOtherApplication(activity, baseIntent);
        }
    }

    private static void share(
            Activity activity,
            List<FileRecordEntry> entries,
            ShareTarget target) {
        ArrayList<Uri> contentUris = new ArrayList<>();
        try {
            for (FileRecordEntry entry : entries) {
                contentUris.add(RecordStorage.contentUri(activity, entry));
            }
        } catch (IOException | RuntimeException error) {
            Toast.makeText(
                    activity,
                    activity.getString(
                            R.string.record_export_prepare_failed,
                            safeMessage(error)),
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (contentUris.isEmpty()) {
            return;
        }
        Intent baseIntent = createBatchShareIntent(activity, entries, contentUris);
        if (target == ShareTarget.BLUETOOTH) {
            shareToBluetooth(activity, baseIntent);
        } else if (target == ShareTarget.WECHAT) {
            shareToPackage(
                    activity,
                    baseIntent,
                    PACKAGE_WECHAT,
                    R.string.record_export_target_wechat);
        } else if (target == ShareTarget.WECOM) {
            shareToPackage(
                    activity,
                    baseIntent,
                    PACKAGE_WECOM,
                    R.string.record_export_target_wecom);
        } else {
            shareToOtherApplication(activity, baseIntent);
        }
    }

    private static Intent createShareIntent(
            Activity activity,
            FileRecordEntry entry,
            Uri contentUri) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(resolveMimeType(activity, entry, contentUri));
        intent.putExtra(Intent.EXTRA_STREAM, contentUri);
        intent.putExtra(Intent.EXTRA_TITLE, entry.getName());
        intent.setClipData(ClipData.newRawUri(
                activity.getString(R.string.record_export_clip_label),
                contentUri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    private static Intent createBatchShareIntent(
            Activity activity,
            List<FileRecordEntry> entries,
            ArrayList<Uri> contentUris) {
        Intent intent = new Intent(Intent.ACTION_SEND_MULTIPLE);
        intent.setType(resolveBatchMimeType(entries));
        intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, contentUris);
        intent.putExtra(
                Intent.EXTRA_TITLE,
                activity.getString(R.string.camera_batch_share_count, entries.size()));
        ClipData clipData = ClipData.newRawUri(
                activity.getString(R.string.record_export_clip_label),
                contentUris.get(0));
        for (int index = 1; index < contentUris.size(); index++) {
            clipData.addItem(new ClipData.Item(contentUris.get(index)));
        }
        intent.setClipData(clipData);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    private static String resolveBatchMimeType(List<FileRecordEntry> entries) {
        boolean photos = true;
        boolean videos = true;
        boolean audio = true;
        for (FileRecordEntry entry : entries) {
            photos &= entry.isPhoto();
            videos &= entry.isVideo();
            audio &= entry.isAudio();
        }
        if (photos) {
            return "image/*";
        }
        if (videos) {
            return "video/*";
        }
        if (audio) {
            return "audio/*";
        }
        return "*/*";
    }

    private static void shareToBluetooth(
            Activity activity,
            Intent baseIntent) {
        ResolveInfo target = findBluetoothTarget(activity, baseIntent);
        if (target == null || target.activityInfo == null) {
            Toast.makeText(
                    activity,
                    R.string.record_export_bluetooth_unavailable,
                    Toast.LENGTH_LONG).show();
            return;
        }

        String packageName = target.activityInfo.packageName;
        Intent explicitIntent = new Intent(baseIntent);
        explicitIntent.setComponent(new ComponentName(
                packageName,
                target.activityInfo.name));
        startExplicitShare(
                activity,
                explicitIntent,
                R.string.record_export_target_bluetooth);
    }

    private static void shareToPackage(
            Activity activity,
            Intent baseIntent,
            String packageName,
            int targetNameResource) {
        Intent packageIntent = new Intent(baseIntent);
        packageIntent.setPackage(packageName);
        List<ResolveInfo> candidates;
        try {
            candidates = activity.getPackageManager().queryIntentActivities(
                    packageIntent,
                    PackageManager.MATCH_DEFAULT_ONLY);
        } catch (RuntimeException error) {
            showShareFailure(activity, targetNameResource, error);
            return;
        }
        if (candidates.isEmpty()) {
            Toast.makeText(
                    activity,
                    activity.getString(
                            R.string.record_export_app_unavailable,
                            activity.getString(targetNameResource)),
                    Toast.LENGTH_LONG).show();
            return;
        }
        startExplicitShare(
                activity,
                packageIntent,
                targetNameResource);
    }

    private static void startExplicitShare(
            Activity activity,
            Intent intent,
            int targetNameResource) {
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            Toast.makeText(
                    activity,
                    activity.getString(
                            R.string.record_export_app_unavailable,
                            activity.getString(targetNameResource)),
                    Toast.LENGTH_LONG).show();
        } catch (RuntimeException error) {
            showShareFailure(activity, targetNameResource, error);
        }
    }

    private static void shareToOtherApplication(Activity activity, Intent baseIntent) {
        Intent chooser = Intent.createChooser(
                baseIntent,
                activity.getString(R.string.record_export_chooser_title));
        chooser.setClipData(baseIntent.getClipData());
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivity(chooser);
        } catch (ActivityNotFoundException error) {
            Toast.makeText(
                    activity,
                    R.string.record_export_no_share_application,
                    Toast.LENGTH_LONG).show();
        } catch (RuntimeException error) {
            showShareFailure(activity, R.string.record_export_target_other, error);
        }
    }

    private static ResolveInfo findBluetoothTarget(
            Activity activity,
            Intent baseIntent) {
        List<ResolveInfo> candidates;
        try {
            candidates = activity.getPackageManager().queryIntentActivities(
                    baseIntent,
                    PackageManager.MATCH_DEFAULT_ONLY);
        } catch (RuntimeException error) {
            return null;
        }

        PackageManager packageManager = activity.getPackageManager();
        for (ResolveInfo candidate : candidates) {
            if (candidate.activityInfo == null) {
                continue;
            }
            String packageName = candidate.activityInfo.packageName == null
                    ? "" : candidate.activityInfo.packageName;
            String className = candidate.activityInfo.name == null
                    ? "" : candidate.activityInfo.name;
            CharSequence labelValue = candidate.loadLabel(packageManager);
            String label = labelValue == null ? "" : labelValue.toString();
            String packageLower = packageName.toLowerCase(Locale.ROOT);
            String classLower = className.toLowerCase(Locale.ROOT);
            String labelLower = label.toLowerCase(Locale.ROOT);
            if (packageLower.contains("bluetooth")
                    || classLower.contains("bluetoothopp")
                    || classLower.contains(".opp.")
                    || classLower.endsWith(".opp")
                    || classLower.contains("btshare")
                    || labelLower.contains("蓝牙")) {
                return candidate;
            }
        }
        return null;
    }

    private static String resolveMimeType(
            Activity activity,
            FileRecordEntry entry,
            Uri contentUri) {
        String mimeType = entry.getMimeType().trim();
        if (isUsableMimeType(mimeType)) {
            return mimeType;
        }

        mimeType = activity.getContentResolver().getType(contentUri);
        if (isUsableMimeType(mimeType)) {
            return mimeType;
        }

        if (FileRecordEntry.FORMAT_DOCX.equals(entry.getFormat())) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if (FileRecordEntry.FORMAT_XLSX.equals(entry.getFormat())) {
            return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        }
        if (FileRecordEntry.FORMAT_PDF.equals(entry.getFormat())) {
            return "application/pdf";
        }

        String extension = MimeTypeMap.getFileExtensionFromUrl(
                Uri.encode(entry.getName(), "@#&=*+-_.,:!?()/~'%"));
        if (!TextUtils.isEmpty(extension)) {
            String inferred = MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(extension.toLowerCase(Locale.ROOT));
            if (isUsableMimeType(inferred)) {
                return inferred;
            }
        }
        if (entry.isAudio()) {
            return "audio/*";
        }
        if (entry.isVideo()) {
            return "video/*";
        }
        return "application/octet-stream";
    }

    private static boolean isUsableMimeType(String value) {
        return !TextUtils.isEmpty(value)
                && value.indexOf('/') > 0
                && value.indexOf('/') < value.length() - 1;
    }

    private static void showShareFailure(
            Activity activity,
            int targetNameResource,
            Throwable error) {
        Toast.makeText(
                activity,
                activity.getString(
                        R.string.record_export_share_failed,
                        activity.getString(targetNameResource),
                        safeMessage(error)),
                Toast.LENGTH_LONG).show();
    }

    private static String safeMessage(Throwable error) {
        return TextUtils.isEmpty(error.getMessage())
                ? error.getClass().getSimpleName()
                : error.getMessage();
    }
}
