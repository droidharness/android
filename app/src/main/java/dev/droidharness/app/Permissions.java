package dev.droidharness.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/**
 * 运行时权限申请。
 *
 * 清单里声明的"危险权限"必须运行时申请才会被授予——只改 Manifest 是没用的，
 * 这就是"装了以后什么权限都没有"的原因。
 *
 * 发布版应该按插件实际声明的能力裁剪，不要全量申请（见 LICENSES/CONSTRAINTS 的说明）。
 */
final class Permissions {

    private Permissions() {
    }

    /** 需要运行时申请的那部分；按 SDK 版本挑对应的名字，老的别名在 33+ 会被忽略。 */
    static List<String> runtime() {
        List<String> p = new ArrayList<>();
        p.add(Manifest.permission.CAMERA);
        p.add(Manifest.permission.RECORD_AUDIO);
        p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        p.add(Manifest.permission.ACCESS_COARSE_LOCATION);

        if (Build.VERSION.SDK_INT >= 31) {
            p.add(Manifest.permission.BLUETOOTH_SCAN);
            p.add(Manifest.permission.BLUETOOTH_CONNECT);
            p.add(Manifest.permission.BLUETOOTH_ADVERTISE);
        }

        if (Build.VERSION.SDK_INT >= 33) {
            p.add(Manifest.permission.POST_NOTIFICATIONS);
            p.add(Manifest.permission.NEARBY_WIFI_DEVICES);
            p.add(Manifest.permission.READ_MEDIA_IMAGES);
            p.add(Manifest.permission.READ_MEDIA_VIDEO);
            p.add(Manifest.permission.READ_MEDIA_AUDIO);
        } else {
            p.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        return p;
    }

    static List<String> missing(Activity activity) {
        List<String> out = new ArrayList<>();
        for (String perm : runtime()) {
            if (activity.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                out.add(perm);
            }
        }
        return out;
    }

    static void requestAll(Activity activity, int requestCode) {
        List<String> missing = missing(activity);
        if (missing.isEmpty()) {
            return;
        }
        activity.requestPermissions(missing.toArray(new String[0]), requestCode);
    }

    /**
     * 两个特殊权限不走 requestPermissions，只能跳系统设置：
     * 全盘文件访问（Android 11+）与电池优化豁免。返回是否真的拉起了设置页。
     */
    static boolean openSpecialSettings(Activity activity) {
        try {
            if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(i);
                return true;
            }
            if (Build.VERSION.SDK_INT >= 23) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(i);
                return true;
            }
        } catch (RuntimeException ignored) {
            // 部分定制系统没有这两个页面；不阻断
        }
        return false;
    }

    /** 给界面用的一行摘要。 */
    static String summary(Activity activity) {
        List<String> missing = missing(activity);
        int total = runtime().size();
        if (missing.isEmpty()) {
            return "运行时权限：" + total + "/" + total + " 已授予";
        }
        StringBuilder sb = new StringBuilder("运行时权限：缺 " + missing.size() + "/" + total + " → ");
        for (int i = 0; i < missing.size(); i++) {
            if (i > 0) {
                sb.append('、');
            }
            sb.append(missing.get(i).substring(missing.get(i).lastIndexOf('.') + 1));
        }
        return sb.toString();
    }
}
