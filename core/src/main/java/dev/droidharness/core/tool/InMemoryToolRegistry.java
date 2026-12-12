package dev.droidharness.core.tool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class InMemoryToolRegistry implements ToolRegistry {

    private final Map<String, ToolDescriptor> tools = new LinkedHashMap<>();

    public InMemoryToolRegistry add(ToolDescriptor descriptor) {
        tools.put(descriptor.id(), descriptor);
        return this;
    }

    @Override
    public Optional<ToolDescriptor> find(String toolId) {
        return Optional.ofNullable(tools.get(toolId));
    }

    @Override
    public List<ToolDescriptor> list() {
        return Collections.unmodifiableList(new ArrayList<>(tools.values()));
    }
}
