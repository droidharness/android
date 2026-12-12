package dev.droidharness.core.tool;

import java.io.IOException;

/** 真正的进程拉起。Android 侧用 ProcessBuilder + 启动器施加沙箱；测试用假实现。 */
public interface ToolLauncher {

    ToolResult launch(ToolInvocation invocation) throws IOException, InterruptedException;
}
