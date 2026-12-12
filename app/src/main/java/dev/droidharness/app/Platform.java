package dev.droidharness.app;

import android.content.Context;

import java.io.File;
import java.util.List;
import java.util.Set;

import dev.droidharness.core.engine.Engine;
import dev.droidharness.core.engine.EngineDescriptor;
import dev.droidharness.core.engine.EngineRegistry;
import dev.droidharness.core.engine.LaunchSpec;
import dev.droidharness.core.engine.Mediation;
import dev.droidharness.core.engine.ProbeResult;
import dev.droidharness.core.engine.RunSpec;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.tool.InMemoryToolRegistry;
import dev.droidharness.core.tool.ToolDescriptor;
import dev.droidharness.core.tool.ToolRegistry;

/**
 * 客户端内置的东西都从这里出：引擎集合 + 工具注册表。
 * 两个都由 APK 决定，源与用户都不能往里加（constraints.md §2、§5.1）。
 */
public final class Platform {

    private Platform() {
    }

    /** nativeLibraryDir 里存在才算有；缺了就是缺了，不降级、不猜。 */
    public static EngineRegistry engines(Context ctx) {
        String libDir = ctx.getApplicationInfo().nativeLibraryDir;

        return new EngineRegistry()
                // 内置 QuickJS：in-process（JNI），不 exec 二进制
                .register(new JsrtEngine())
                .register(new BinaryEngine("node", "22.4.0", 1, Set.of("worker", "stream", "longrun"),
                        libDir, List.of("libnode.so"), "-e"))
                .register(new BinaryEngine("wasm", "1.0.0", 1, Set.of(), libDir,
                        List.of("libwasmrt.so"), null));
    }

    public static ToolRegistry tools() {
        // 当前 APK 没有编入任何原生工具；注册表为空是如实反映，不摆样子。
        return new InMemoryToolRegistry();
    }

    /**
     * 站在 nativeLibraryDir 上的引擎：argv 由这里构造，沙箱由启动器施加，
     * 引擎本身不参与策略。
     */
    static final class BinaryEngine implements Engine {

        private final EngineDescriptor descriptor;
        private final File binary;
        private final String evalFlag;

        BinaryEngine(String id, String version, int abi, Set<String> features, String libDir,
                List<String> libNames, String evalFlag) {
            this.descriptor = new EngineDescriptor(id, version, abi, features, Mediation.PER_CALL);
            File found = null;
            for (String name : libNames) {
                File f = new File(libDir, name);
                if (f.isFile()) {
                    found = f;
                    break;
                }
            }
            this.binary = found;
            this.evalFlag = evalFlag;
        }

        @Override
        public EngineDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public ProbeResult probe() {
            if (binary == null) {
                return ProbeResult.missing("missing " + descriptor.id() + " in nativeLibraryDir");
            }
            if (!binary.canExecute()) {
                return ProbeResult.missing("not executable: " + binary);
            }
            return ProbeResult.available(descriptor.version(), descriptor.features());
        }

        @Override
        public LaunchSpec prepare(RunSpec run) {
            if (binary == null) {
                throw new PlatformException(ErrorCode.ENGINE_UNAVAILABLE, descriptor.id());
            }
            if (evalFlag == null) {
                // wasm 引擎直接吃 .wasm 文件，不需要 eval 参数
                return new LaunchSpec(List.of(binary.getAbsolutePath(), run.entry()),
                        java.util.Map.of("BRIDGE_ENDPOINT", run.bridgeEndpoint()), run.bridgeEndpoint(),
                        List.of(run.packageDir()));
            }
            return new LaunchSpec(
                    List.of(binary.getAbsolutePath(), evalFlag, run.entry()),
                    java.util.Map.of("BRIDGE_ENDPOINT", run.bridgeEndpoint()),
                    run.bridgeEndpoint(),
                    List.of(run.packageDir()));
        }
    }
}
