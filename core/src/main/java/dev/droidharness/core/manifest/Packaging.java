package dev.droidharness.core.manifest;

/** 打包形态。bundle 加载快但内容去重失效；flat 才能让 blobs 去重生效。 */
public enum Packaging {
    BUNDLE,
    FLAT
}
