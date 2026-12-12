package dev.droidharness.core.manifest;

import java.util.Objects;

public record FileEntry(String path, String sha256, long size) {

    public FileEntry {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(sha256, "sha256");
    }
}
