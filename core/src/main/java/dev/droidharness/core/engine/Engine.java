package dev.droidharness.core.engine;

/**
 * 引擎实现必须满足的接口。加一个引擎 = 写一个实现 + 过一份 abi-1 用例，
 * 不需要改生命周期、授权、审计。
 */
public interface Engine {

    EngineDescriptor descriptor();

    /** 探测存在性与成本。必须便宜、可重复调用、不抛异常。 */
    ProbeResult probe();

    /** 计算启动参数。做不到就抛 PlatformException(ENGINE_CONTRACT)。 */
    LaunchSpec prepare(RunSpec run);
}
