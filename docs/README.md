# 设计文档

平台的设计说明与机器可读约定。**这里写的是"要什么"，不是"已经有什么"**——
实现进度见下表，逐条判据在 [features.md](features.md)。

## 现状

| 设计 | 实现 |
|---|---|
| QuickJS 随 APK（`libjsrt.so`），in-process 承载 | ✅ 只有引擎内上限（32 MB / 5 s） |
| 引擎契约（descriptor / probe / bridge） | ✅ 已接，仅 quickjs 一个 provider |
| 独立进程 + rlimit / Landlock / seccomp | ❌ 未接 |
| Node / WASM 引擎 | ❌ 未接 |
| 插件 = `SKILL.md` + 单文件脚本 + `manifest.json` | ✅ 随 APK 安装到 `filesDir/plugins/<ns>/<name>/` |
| 订阅源、验签、版本不可变、blobs、library 包 | ⚠️ 订阅源 + ed25519 验签 + 指纹已接（`core/source/`）；版本不可变、blobs、library 包未接 |
| 能力三态授权、Shizuku / root 通道、插件互调 | ❌ 未接 |
| 会话、主题、模型身份 | ✅ 客户端的，不属于插件平台 |

## 文件

```
architecture.md   组件分解、核心模型、生命周期、存储布局、引擎层
constraints.md    事实与边界：物理限制、能力授权、承诺与不承诺、威胁模型
features.md       逐条功能与判据、界面要求、错误码解说、开发顺序、未决项
plugin-api.md     插件契约：manifest 字段、ABI 1 面、宿主导入白名单
vision.md         定位与目标：三层目标、设计约束与度量口径、范围之外
schemas/          机器可读定义，由 make schemas 校验
  manifest.schema.json   插件 manifest
  source.schema.json     订阅源清单
  errors.json            稳定错误码
```

## 约定

1. 跨文件引用写**路径 + 章节**，不用"见上文"。
2. 事实与决定分开：`constraints.md` §1 是核实过的事实，只增不改；其余是可讨论的选择。
3. 每样东西只定义一次：manifest 字段只在 `schemas/manifest.schema.json`，错误码只在
   `schemas/errors.json`，能力清单只在 `constraints.md` §4。
4. 改字段先改 schema，再改解释文档。
5. 不写变更记录：版本演进看提交历史。

## 校验

```sh
make schemas      # 校验 docs/schemas 下的三个 json
```

## 许可证

文档与 schema 以 **CC BY 4.0** 发布（`LICENSE`）：转载、翻译、拿去做实现都可以，
署名即可。代码按仓库根的 Apache-2.0。
