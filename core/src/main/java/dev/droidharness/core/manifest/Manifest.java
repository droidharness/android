package dev.droidharness.core.manifest;

import dev.droidharness.core.engine.EngineRequirement;

import java.util.List;
import java.util.Objects;

/** 已校验的 manifest。字段权威定义在 docs/schemas/manifest.schema.json。 */
public record Manifest(
        String id,
        String version,
        String name,
        String description,
        Kind kind,
        Packaging packaging,
        EngineRequirement engine,
        String entry,
        List<FileEntry> files,
        List<CapabilityDecl> capabilities,
        List<Require> requires,
        long timeoutMillis) {

    public Manifest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(engine, "engine");
        files = files == null ? List.of() : List.copyOf(files);
        capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
        requires = requires == null ? List.of() : List.copyOf(requires);
    }

    public boolean isLibrary() {
        return kind == Kind.LIBRARY;
    }
}
