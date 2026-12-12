#include <jni.h>
#include <errno.h>
#include <sys/syscall.h>
#include <sys/utsname.h>
#include <unistd.h>

/* docs/platform/constraints.md §1.5：Landlock 靠 syscall 探测，不猜内核版本。
 * arm64 / x86_64 上 landlock_create_ruleset 都是 444。 */
#ifndef __NR_landlock_create_ruleset
#define __NR_landlock_create_ruleset 444
#endif

#define LANDLOCK_CREATE_RULESET_VERSION (1U << 0)

static int last_errno = 0;

JNIEXPORT jint JNICALL
Java_dev_droidharness_app_Native_landlockAbi(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    errno = 0;
    long ret = syscall(__NR_landlock_create_ruleset, NULL, 0,
                       LANDLOCK_CREATE_RULESET_VERSION);
    if (ret < 0) {
        last_errno = errno;
        return 0; /* 0 = 不支持（ENOSYS / EOPNOTSUPP 都落在这里） */
    }
    last_errno = 0;
    return (jint) ret;
}

JNIEXPORT jint JNICALL
Java_dev_droidharness_app_Native_landlockErrno(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return last_errno;
}

JNIEXPORT jint JNICALL
Java_dev_droidharness_app_Native_uid(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return (jint) getuid();
}

JNIEXPORT jstring JNICALL
Java_dev_droidharness_app_Native_kernelRelease(JNIEnv *env, jclass clazz) {
    (void) clazz;
    struct utsname u;
    if (uname(&u) != 0) {
        return NULL;
    }
    return (*env)->NewStringUTF(env, u.release);
}
