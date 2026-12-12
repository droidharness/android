# 许可证

各仓库分工不同，不要笼统说"本项目基于 X"：

| 位置 | 许可证 | 覆盖内容 |
|---|---|---|
| `android/` | **Apache-2.0**（`LICENSE` + `NOTICE`） | 应用与 `core/` 契约层实现 |
| `android/docs/` | **CC BY 4.0**（`docs/LICENSE`） | manifest / 源 schema、错误码表、平台设计文档 |
| `plugins/` | **MIT**（`LICENSE`） | 官方插件与订阅源 |
| `plugin-template/` | 随使用者的仓库 | 新建插件源的模板 |

第三方组件与分发义务见同目录 `THIRD-PARTY.md`（QuickJS-ng，MIT）。
对应源码从哪里拿见 `SOURCE.md`。

## 为什么这样分

- **应用用 Apache-2.0**：带明确的专利授权，厂商和商店可以直接集成，不必开源自己的
  改动——换的是装机量与生态，而不是“改了必须开源”。
- **协议文档用 CC BY 4.0**：规范和文档会被转载、翻译、拿去做实现，署名即可最省事；
  它不是软件许可，所以 schema 里的示例代码按 Apache-2.0 处理。
- **插件用 MIT**：写插件的人不该先读一堆协议条款才能上手。
- 这不是被依赖逼出来的：随包的 QuickJS-ng 是 MIT，其余没有运行时依赖。

## 如果你在分发

APK 里至少要能翻到：Apache-2.0 全文、`NOTICE`、QuickJS-ng 的 MIT 声明。
应用内「设置 → 关于」已给出许可证与源码地址。
