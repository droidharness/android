package dev.droidharness.core.tool;

import java.util.List;
import java.util.Optional;

/** 工具注册表。只有客户端能往里加东西。 */
public interface ToolRegistry {

    Optional<ToolDescriptor> find(String toolId);

    List<ToolDescriptor> list();
}
