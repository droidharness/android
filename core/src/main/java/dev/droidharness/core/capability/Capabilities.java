package dev.droidharness.core.capability;

/** 能力 id 常量。权威清单在 docs/platform/constraints.md §4.2。 */
public final class Capabilities {

    public static final String FS_READ = "fs.read";
    public static final String FS_WRITE = "fs.write";
    public static final String NET_HTTP = "net.http";
    public static final String INVOKE_PLUGIN = "invoke.plugin";
    public static final String TOOL_EXEC = "tool.exec";
    public static final String MEDIA_PLAY = "media.play";
    public static final String API_PACKAGE = "api.package";
    public static final String API_SETTINGS = "api.settings";
    public static final String API_SHELL = "api.shell";
    public static final String API_ROOT = "api.root";

    private Capabilities() {
    }
}
