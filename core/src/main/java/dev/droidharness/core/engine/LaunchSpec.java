package dev.droidharness.core.engine;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 引擎交给启动器的东西。启动器只认这个结构：argv 由引擎给，
 * 资源与沙箱策略由启动器自己算，引擎无权参与。
 */
public record LaunchSpec(
        List<String> argv,
        Map<String, String> env,
        String bridgeEndpoint,
        List<Path> readOnlyPaths) {

    public LaunchSpec {
        Objects.requireNonNull(argv, "argv");
        env = env == null ? Map.of() : Map.copyOf(env);
        readOnlyPaths = readOnlyPaths == null ? List.of() : List.copyOf(readOnlyPaths);
    }

    /**
     * 宿主进程内承载的引擎（目前只有随 APK 内置的 QuickJS）：不 exec 二进制，
     * 因此没有 argv。沙箱仍由调用方按 run 限制（内存/时长），而不是靠进程边界。
     */
    public static LaunchSpec inProcess(String bridgeEndpoint) {
        return new LaunchSpec(List.of(), Map.of(), bridgeEndpoint, List.of());
    }

    public boolean isInProcess() {
        return argv.isEmpty();
    }
}
