package dev.droidharness.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;

/**
 * 调系统安装器。
 *
 * <p>Android 8 起「安装未知来源应用」是按应用授权的：先看
 * {@link android.content.pm.PackageManager#canRequestPackageInstalls()}，
 * 没授权就把用户送到本应用的授权页，回来再点一次安装。
 *
 * <p>APK 不能直接给 {@code file://} URI（7.0 起 FileUriExposedException），
 * 走 {@link FileProvider} 授权读权限。
 */
final class UpdateInstaller {

    static final String AUTHORITY_SUFFIX = ".fileprovider";

    private UpdateInstaller() {
    }

    static boolean canInstall(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return true;
        }
        return ctx.getPackageManager().canRequestPackageInstalls();
    }

    /** 打开本应用的「安装未知应用」授权页。 */
    static void openSettings(Activity activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + activity.getPackageName()));
        try {
            activity.startActivity(intent);
        } catch (RuntimeException e) {
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES));
        }
    }

    /** 调起安装界面。返回 false 表示没有可用的安装器。 */
    static boolean install(Context ctx, File apk) {
        Uri uri = FileProvider.getUriForFile(ctx,
                ctx.getPackageName() + AUTHORITY_SUFFIX, apk);
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(intent);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
