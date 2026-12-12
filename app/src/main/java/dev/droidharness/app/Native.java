package dev.droidharness.app;

/** 平台级原生命令：Landlock 探测、进程身份、内核版本。对应 cpp/platform_jni.c。 */
final class Native {

    static {
        System.loadLibrary("platform");
    }

    private Native() {
    }

    /** Landlock ABI 版本；0 表示内核不支持（约束 §1.5）。 */
    static native int landlockAbi();

    /** 上一次探测的 errno，用来区分 ENOSYS 与 EOPNOTSUPP。 */
    static native int landlockErrno();

    static native int uid();

    static native String kernelRelease();
}
