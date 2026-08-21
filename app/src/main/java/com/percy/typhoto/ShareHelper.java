package com.percy.typhoto;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.text.TextUtils;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

public final class ShareHelper {
    public enum Target {
        BLUETOOTH,
        WECHAT,
        WECOM,
        OTHER
    }

    private ShareHelper() {
    }

    public static void share(Activity activity, Uri uri, Target target) {
        Intent intent = baseIntent(activity, uri);
        String targetName = "";
        if (target == Target.WECHAT) {
            intent.setPackage("com.tencent.mm");
            targetName = activity.getString(R.string.share_wechat);
        } else if (target == Target.WECOM) {
            intent.setPackage("com.tencent.wework");
            targetName = activity.getString(R.string.share_wecom);
        } else if (target == Target.BLUETOOTH) {
            ResolveInfo bluetooth = findBluetoothTarget(activity, intent);
            if (bluetooth != null && bluetooth.activityInfo != null) {
                intent.setClassName(
                        bluetooth.activityInfo.packageName,
                        bluetooth.activityInfo.name);
            } else {
                targetName = activity.getString(R.string.share_bluetooth);
            }
        }

        try {
            if (target == Target.OTHER || (target == Target.BLUETOOTH && !targetName.isEmpty())) {
                activity.startActivity(Intent.createChooser(intent, activity.getString(R.string.share_target_title)));
                if (!targetName.isEmpty()) {
                    Toast.makeText(
                            activity,
                            activity.getString(R.string.app_not_installed, targetName),
                            Toast.LENGTH_SHORT).show();
                }
            } else {
                activity.startActivity(intent);
            }
        } catch (ActivityNotFoundException error) {
            if (!targetName.isEmpty()) {
                Toast.makeText(
                        activity,
                        activity.getString(R.string.app_not_installed, targetName),
                        Toast.LENGTH_SHORT).show();
            }
            activity.startActivity(Intent.createChooser(
                    baseIntent(activity, uri), activity.getString(R.string.share_target_title)));
        } catch (RuntimeException error) {
            Toast.makeText(
                    activity,
                    activity.getString(R.string.share_failed, safeMessage(error)),
                    Toast.LENGTH_LONG).show();
        }
    }

    private static Intent baseIntent(Activity activity, Uri uri) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        String mimeType = activity.getContentResolver().getType(uri);
        if (TextUtils.isEmpty(mimeType)) {
            String value = uri.toString().toLowerCase(Locale.ROOT);
            mimeType = value.endsWith(".mp4") ? "video/mp4" : "image/jpeg";
        }
        intent.setType(mimeType);
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClipData(ClipData.newRawUri("Ty media", uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    private static ResolveInfo findBluetoothTarget(Activity activity, Intent base) {
        List<ResolveInfo> candidates = activity.getPackageManager()
                .queryIntentActivities(base, 0);
        for (ResolveInfo candidate : candidates) {
            String packageName = candidate.activityInfo == null
                    ? "" : candidate.activityInfo.packageName.toLowerCase(Locale.ROOT);
            CharSequence labelValue = candidate.loadLabel(activity.getPackageManager());
            String label = labelValue == null ? "" : labelValue.toString().toLowerCase(Locale.ROOT);
            if (packageName.contains("bluetooth")
                    || label.contains("bluetooth")
                    || label.contains("蓝牙")) {
                return candidate;
            }
        }
        return null;
    }

    private static String safeMessage(Throwable error) {
        return TextUtils.isEmpty(error.getMessage())
                ? error.getClass().getSimpleName() : error.getMessage();
    }
}
