package dev.droidharness.core.tool;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 客户端内置工具的描述。它由 APK 提供，源与用户都不能新增。
 * surface=true 表示该工具需要一块 Surface（目前只有播放器），
 * 因而不能走无界面的 tool.exec。
 */
public record ToolDescriptor(
        String id,
        String version,
        boolean surface,
        Set<String> capabilities) {

    public ToolDescriptor {
        capabilities = capabilities == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(capabilities));
    }
}
