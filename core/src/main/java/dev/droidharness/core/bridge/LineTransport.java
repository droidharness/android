package dev.droidharness.core.bridge;

import java.io.IOException;

/**
 * 宿主桥的物理通道。Android 上是一个 socketpair 的 fd（C 侧 poll）或
 * 子进程的 stdin/stdout；测试里是一对内存队列。
 */
public interface LineTransport {

    /** 读一行；返回 null 表示对端关闭。 */
    String readLine() throws IOException;

    void writeLine(String line) throws IOException;

    void close() throws IOException;
}
