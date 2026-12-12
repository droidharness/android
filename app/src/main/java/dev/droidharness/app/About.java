package dev.droidharness.app;

/** 许可证与源码入口。分发时应能看到这些信息，见仓库根目录 SOURCE.md / LICENSES.md。 */
public final class About {

    /** 源码地址。scripts/build-apk.sh 仍会检查 example.invalid 之类的占位地址。 */
    public static final String SOURCE_URL = "https://github.com/droidharness/droidharness";

    public static final String LICENSE = "Apache-2.0";

    private About() {
    }

    public static boolean isPlaceholder() {
        return SOURCE_URL.contains("example.invalid");
    }
}
