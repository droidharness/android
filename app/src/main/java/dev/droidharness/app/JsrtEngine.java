package dev.droidharness.app;

import java.util.Set;

import dev.droidharness.core.engine.Engine;
import dev.droidharness.core.engine.EngineDescriptor;
import dev.droidharness.core.engine.LaunchSpec;
import dev.droidharness.core.engine.Mediation;
import dev.droidharness.core.engine.ProbeResult;
import dev.droidharness.core.engine.RunSpec;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;

/**
 * 随 APK 内置的 QuickJS 引擎。
 *
 * 与 node/wasm 的区别：它以 in-process（JNI）方式承载，不走 exec，
 * 所以 prepare 返回没有 argv 的 LaunchSpec。仍受"引擎集合由客户端固定"约束。
 */
final class JsrtEngine implements Engine {

    static final String ID = "quickjs";
    static final String VERSION = "quickjs-ng-0.10.1";

    private final boolean available;
    private final String unavailableReason;

    JsrtEngine() {
        boolean ok = true;
        String reason = "";
        try {
            System.loadLibrary("jsrt");
        } catch (Throwable t) {
            ok = false;
            reason = "libjsrt.so 未编入：" + t.getMessage();
        }
        this.available = ok;
        this.unavailableReason = reason;
    }

    @Override
    public EngineDescriptor descriptor() {
        return new EngineDescriptor(ID, VERSION, 1, Set.of(), Mediation.PER_CALL);
    }

    @Override
    public ProbeResult probe() {
        return available
                ? ProbeResult.available(VERSION, Set.of())
                : ProbeResult.missing(unavailableReason);
    }

    @Override
    public LaunchSpec prepare(RunSpec run) {
        if (!available) {
            throw new PlatformException(ErrorCode.ENGINE_UNAVAILABLE, unavailableReason);
        }
        return LaunchSpec.inProcess(run.bridgeEndpoint());
    }
}
