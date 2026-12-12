# 插件开发手册

**写插件只需要读这一份。** 不用懂沙箱、不用懂平台内部实现。

你写的是**代码包**，不是应用。平台提供一个执行引擎（JS 或 WASM）和一个受控的能力接口，你的代码在里面跑，边界之外的事情平台不让你碰，也不需要你碰。

---

## 1. 三分钟了解你会得到什么

| 你有的 | 你没有的 |
|---|---|
| 一个执行引擎：JS（QuickJS 默认 / Node 可选）或 WASM | 进程创建、shell、系统命令 |
| 一个受控的 `skill` 对象（文件、网络、KV、系统 API） | 任意路径读写 |
| 每次运行独立的临时工作目录 | 原生模块（`node-gyp` 产物） |
| 客户端内置的原生工具（经 `tool.exec` 申请） | 自带的二进制、自己装可执行文件 |
| 稳定的错误码 | 自己提权的可能 |

**能力按声明授予。** 你没声明的，调用会失败并留下审计记录；你声明了的，用户可以选择不给。

---

## 2. 第一个插件

从 `../../plugin-template/` 起步：那儿有骨架脚本、开发指引和发布用的 GitHub
Actions。**你只写代码和参数说明**，清单与制品全部自动生成。

目录结构：

```
my-source/
├── main.yaml              源的身份（写一次）
└── src/
    └── hello/
        ├── index.js       ← 你写的：meta（模型需要的）+ run（做什么）
        └── SKILL.md       可选：给人看的说明正文
```

`src/hello/index.js`：

```js
export const meta = {
  tool: 'hello',                                   // 模型看到的工具名
  description: '把名字套进一句中文问候。需要示例输出「你好，X！」时使用。',
  parameters: {
    type: 'object',
    properties: {
      name: { type: 'string', description: '要问候的人，例如 张三' },
    },
    required: ['name'],
    additionalProperties: false,
  },
  example: { name: '张三' },                        // 冒烟用例，可省
};

export function run(input, entry) {
  if (entry && entry !== meta.tool) throw new Error(`未知入口：${entry}`);
  return { text: `你好，${String(input?.name ?? '').trim() || '世界'}！` };
}
```

`npm run build` 从这份代码生成：

| 生成物 | 内容 |
|---|---|
| `dist/<名字>/main.js` | esbuild 打成的单文件（源码可以多文件、可以 `import`） |
| `dist/<名字>/SKILL.md` | 自动加 frontmatter（`id`/`entry`/`tool`/`parameters`）+ 你写的正文 |
| `dist/<名字>/manifest.json` | 包 manifest，`files` 带 sha256，含 `package_sha256` |
| `dist/artifacts/<ns>-<名字>-<版本>.zip` | 制品：上面三个文件 |
| `dist/source.json` | 订阅源清单（`SOURCE_KEY` 给了才是签名版） |

`id`、版本、引擎、`author`/`license` 都从目录名、`meta` 和 `main.yaml` 推出来，
不需要手写；`files[]` 与 `package_sha256` 永远由构建填，手写会被覆盖。

验证：`npm run check`（构建 + 清单自检 + 在隔离上下文里跑一遍
`run(meta.example)`）。要在客户端里试，把 `dist/<名字>/` 指给本地开发模式即可
（见 §10），不用先发布。

> 沙箱里只有 ABI 1 核心面：没有网络、定时器、`console`、`require`、文件系统、
> DOM；能力调用走 `host.call(name, argsJson)`，宿主注册了什么才能调什么。完整的
> `skill` 面见 §5。

---

## 3. 选引擎

| 引擎 | 什么时候用 |
|---|---|
| **quickjs**（默认） | 绝大多数插件。启动快、内存小 |
| **node** | 需要 `worker` / `stream` / `longrun` 之一时 |
| **wasm** | 负载是编好的 `.wasm`（Rust / C / Zig 写的计算逻辑），不想外面套一层 JS |

三个引擎行为一致的只有 ABI 1 核心面（§5）。用了 node 的扩展 feature，就别指望能换到 quickjs 上跑。

**引擎是需求，不是绑定。** 声明 `quickjs` 意味着“我只要 ABI 1 核心面”，客户端可以换成任何满足 ABI 1 的引擎（目前会选成本最低的 quickjs）；声明 `wasm` 就必须真的给一个 `.wasm` 入口。

```yaml
engine:
  name: node
  version: ">=22"
  abi: 1
  features: [stream]     # 只写你确实用到的
```

`version` 写范围的真实含义是“需要某个版本及以上的客户端”。**客户端不热更新引擎，也不下载引擎。**

### 3.1 选 WASM 前先看代价

| 事实 | 后果 |
|---|---|
| 客户端只用解释器，不做 JIT | 吞吐约是原生的 1/10–1/50 |
| WASI 只放行声明的子集 | 不能指望任意 libc / 线程 / 文件系统 API |
| 线性内存有上限 | 大文件要分块处理，不要整个读进来 |
| 不能访问网络与磁盘 | 只能通过 `host.call`（宿主桥）回到主机的 `skill` API |

结论：WASM 适合“算得快、数据小”的任务（解析、校验、压缩、加密）；不适合解码大音视频。

### 3.2 一个 WASM 插件长什么样

```yaml
id: yourname/fast-hash
version: 0.1.0
name: 快速校验和
description: 用 Rust 写的流式 checksum
engine:
  name: wasm
  abi: 1
  version: ">=1.0"
entry: fast_hash.wasm
files:
  - path: fast_hash.wasm
    sha256: "…"
    size: 0
```

`files[]` 与 `package_sha256` 不用手写：打包工具会按实际字节算好再写进
`manifest.json`（手写的值会被覆盖）。WASM 插件的壳子目前还得自己写清单，JS 插件
用 `../plugin-template/` 的构建即可。

模块需要导出与导入这些东西（ABI 1 WASM 约定）：

| 方向 | 名称 | 签名 | 说明 |
|---|---|---|---|
| 导出 | `memory` | — | 线性内存，上限由平台设定 |
| 导出 | `alloc(size)` | `i32 → i32` | 由宿主调用来放输入 |
| 导出 | `run(ptr,len)` | `(i32,i32) → i64` | 高 32 位长度、低 32 位指针，返回值是一个 JSON |
| 导入 | `host.call(...)` | 见下 | 能力调用，参数与返回都是 UTF-8 JSON |
| 导入 | `host.log(level,ptr,len)` | `(i32,i32,i32) → ()` | 等同 `skill.log` |

`host.call` 的参数是 `(name_ptr, name_len, args_ptr, args_len) → i64`，返回值同样是“长度 + 指针”打包在一个 `i64` 里，内存由宿主分配，你不需要释放。

**没有其他导入。** 不提供 `path_open` / `fd_read` / 线程 / `sock_*`；`fd_write` 只对 stdout 与 stderr 开放。文件与网络都回 `host.call`。完整的导入白名单（权威定义）在 `architecture.md` §3.6。

---

## 4. manifest 字段全表

### 4.1 必填

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | string | `命名空间/名字`，命名空间必须属于你所发布的源，见发布手册 |
| `version` | string | 语义化版本，不接受 `latest` 之类浮动值 |
| `name` | string | 展示名 |
| `description` | string | 一句话说明做什么 |
| `engine` | object | 见 §4.2 |
| `entry` | string | 入口文件，包内相对路径 |
| `files` | array | 每个文件 `path` / `sha256` / `size`，缺一项拒绝安装 |

### 4.2 `engine`

| 字段 | 说明 |
|---|---|
| `name` | `quickjs` / `node` / `wasm` |
| `version` | 对引擎版本的要求，如 `>=0.3`、`>=22 <24` |
| `abi` | 你用的 ABI 版本，当前只能是 `1` |
| `features` | 扩展能力面数组，仅 `node` 可用，见 §5.2 |

`engine.name: wasm` 时，`entry` 必须指向包内的 `.wasm` 文件。

### 4.3 可选

| 字段 | 说明 |
|---|---|
| `author` / `license` / `changelog` | 元信息 |
| `packaging` | `bundle`（默认，单文件产物，加载快）或 `flat`（依赖原样平铺，可被内容去重） |
| `capabilities` | 能力声明，见 §7 |
| `kind` | 默认 `plugin`；写成 `library` 就是给别的插件共享的库包（见 §6.4） |
| `requires` | 依赖的 library 或其它插件，见 §6 |
| `exposes` | 对外提供的入口，见 §8 |
| `consumes` | 要调用的其它插件，见 §8 |
| `vendor_lock` | 包内带了哪些第三方库及版本，仅用于审计，不参与解析 |
| `timeout_ms` | 期望的执行预算，默认由平台给 |

### 4.4 常见错误

| 现象 | 原因 |
|---|---|
| `E_VERSION_IMMUTABLE` | 同版本号下内容变了。必须改版本号 |
| `E_VENDOR_LOCK_INVALID` | `vendor_lock` 记录与 `files` 实际哈希对不上 |
| `E_NAMESPACE_VIOLATION` | `id` 前缀不在源的命名空间声明里 |
| `E_FEATURE_MISSING` | 声明了引擎不支持的 feature（如在 quickjs 上写了 `stream`） |
| `E_ENGINE_UNAVAILABLE` | 客户端版本较旧、不认识该引擎，或 `engine.name` 拼错 |
| `E_WASM_INVALID` | `.wasm` 入口损坏，或 `entry` 不是 `.wasm` |

---

## 5. ABI 1 API

`skill` 是平台注入的全局对象。**它没有文件系统路径概念之外的任何特权**——所有参数都会经过平台校验。

### 5.1 核心面（QuickJS 与 Node 行为一致）

| API | 签名 | 说明 |
|---|---|---|
| `skill.log(level, msg)` | `→ void` | `level` ∈ `debug/info/warn/error`。进审计日志，会被截断 |
| `skill.readFile(path)` | `→ Uint8Array` | 只能读本 run 工作目录内的相对路径 |
| `skill.writeFile(path, bytes)` | `→ void` | 同上 |
| `skill.listDir(path)` | `→ [{name,type,size}]` | 同上 |
| `skill.http(req)` | `→ {status, headers, body}` | 受 `net.http` 能力与实际 scope 限制 |
| `skill.storage.get(key)` | `→ any` | 插件私有 KV，按插件 id 隔离，跨运行保留 |
| `skill.storage.set(key, val)` | `→ void` | 值需可 JSON 序列化 |
| `skill.storage.del(key)` | `→ void` | |
| `skill.sysApi(name, args)` | `→ any` | 走能力代理，需对应能力授权 |
| `skill.tool(id, req)` | `→ {code, stdout, stderr}` | 调客户端内置原生工具，需 `tool.exec` 且 id 在 scope 内，见 §5.4 |
| `skill.tool.list()` | `→ [{id, version}]` | 本客户端注册表里的工具，不在这里的就是调不了 |
| `skill.env` | `→ object` | 只读：`SKILL_ID` / `SKILL_VERSION` / `SKILL_ABI` / `SKILL_ENGINE` / `RUN_ID` / `GRANTS` |

**`skill.env.GRANTS` 只是告知。** 它是布尔值集合，方便你提前给用户友好提示，但不是安全依据——真正的拦截在 API 实现层。不要用它做降级逻辑之外的判断。

### 5.2 扩展面（声明 `features` 才有）

| feature | 可用引擎 | 内容 |
|---|---|---|
| `worker` | node | `worker_threads` |
| `stream` | node | 流式输出，适合大结果 |
| `longrun` | node | 超过默认超时的长任务，平台会挂前台服务保活 |

需要 WASM 时**不要再写 `features: [wasm]`**：要么用 node 引擎自带的 `WebAssembly`（不需要声明），要么把负载直接写成 `engine: wasm` 的包（§3.1）。

### 5.3 路径规则

- 只用相对路径，如 `"data/input.csv"`、`"./result.json"`
- **不能**用绝对路径、`../`、`~`
- 不能创建或依赖符号链接（平台不提供，且会拒绝）
- 用户选的文件由平台复制进工作目录后再给你，你拿到的永远是普通路径
- 工作目录默认在运行结束后清空。需要跨运行保留的中间数据放 `skill.storage`

### 5.4 调用原生工具

客户端会随包带几个原生工具（转码、归档之类）。它们由客户端构建、随版本走、不可下载——你只能调这个客户端有的那几个。

```js
const r = await skill.tool("media-transcode", {
  args: ["-i", "in.mp4", "-vf", "scale=640:-1", "out.mp4"],
  timeout_ms: 120000
});
if (r.code !== 0) throw new Error(r.stderr);
```

规则：

1. **先查再调。** `skill.tool.list()` 里的才是能用的；不在里面就是 `E_TOOL_UNAVAILABLE`
2. **必须在 `tool.exec` 的 scope 里列出工具 id**，否则安装页不会展示、运行时报 `E_TOOL_DENIED`
3. **参数是字符串数组，没有 shell。** 不要写 `"a.mp4 | b"`，也不会有 `*` 或 `>` 的展开
4. **工具只看得到本次 run 的工作目录**，输入输出都靠文件，不能传路径到外面
5. **版本会变。** 不要假设某个 flag 一定存在，用返回的工具版本做分支
6. **不透明：** 工具不实现宿主桥，审计只记“整次调用 + 退出码”，没有逐次能力事件

### 5.5 你的入口就是模型的工具

平台会把每个已授权的 `exposes` 入口转成一个模型可调用的工具，名字用 `<插件 id>:<入口名>`：

| 你的声明 | 模型看到的东西 |
|---|---|
| `exposes[].name` | 工具名（前缀插件 id） |
| `exposes[].input_schema` | 工具的 parameters JSON Schema |
| 工具描述 | 取入口的 `description`，没写就用插件 `description` |

所以两件事很具体：

1. **`input_schema` 要写死。** 模型靠它填参数，写模糊了就会反复填错、反复重试。
2. **只暴露你真能处理的入口。** 每个 `exposes` 都是一次授权范围（`invoke.plugin`），多了用户不敢装。

模型给的参数会先按你的 `input_schema` 校验，不通过就回填 `E_TOOL_CALL_INVALID`，不会进你的代码。

---

## 6. 依赖怎么处理

### 6.1 默认：全部打进包里

`packaging: bundle`（默认）时，用 esbuild / rolldown 之类的工具把依赖打成一两个文件。好处：加载快、无解析、不会跟别人的版本打架。

允许纯 JS 依赖。**不支持**需要编译的原生模块（`node-gyp` 产物）——可执行内容只能由客户端打进 APK 并注册为工具，你只能通过 `tool.exec` 调（§5.4）。

### 6.2 保留原始文件：`flat`

```yaml
packaging: flat
```

依赖文件原样平铺进 `lib/`。加载稍慢，但同样的文件在不同插件间会被**内容去重**（平台按 `sha256` 存一份、各处硬链接）。

只有当你包里带了大文件（数据集、WASM）时才值得选它。

### 6.3 `vendor_lock`：给审计看的

```yaml
vendor_lock:
  - name: csv-parse
    version: 5.3.1
    license: MIT
    sha256: "..."
```

它不参与解析，只用于两件事：安装时按已知漏洞库提示、以及平台统计"哪些库被多个包各自内置"。填错会被 `E_VENDOR_LOCK_INVALID` 拒绝。

### 6.4 需要共享时：`library` 包

如果同一个库被你的两个插件用到，或者库很大、或者你希望修一次补丁全体生效，把它单独发布成一个 library 包：

```yaml
id: yourname/csv-lib
kind: library
version: 1.3.0
packaging: flat        # library 必须 flat
```

插件里这样用：

```yaml
requires:
  - id: yourname/csv-lib
    version: "^1.3"
```

```js
import { createParser } from "lib:yourname/csv-lib@1.3";
const p = createParser(skill);   // 显式传入，平台不做隐式全局
```

library 的规则：

- **单一版本**：平台只装一个，范围取所有需求的最大下界
- **不做传递依赖**：library 自己需要的东西必须已经打进它自己的包
- **不跑生命周期脚本**：它就是静态文件
- 版本冲突**不在安装时拦**，运行时报 `E_LIBRARY_CONFLICT` 并告诉你哪个插件依赖了旧版本
- **`features` 会冒泡**：library 声明的 features 会出现在依赖它的插件的安装页，缺就当场提示，不拖到运行

### 6.5 什么时候该提升为 library

| 情况 | 做法 |
|---|---|
| 库 < 100 KB 且只自己用 | 直接 bundle |
| 库 > 1 MB（数据集、WASM） | 做成 library |
| 多个插件交换数据、行为必须一致 | 做成 library |
| 库可能有安全问题、需要快速补 | 做成 library |

---

## 7. 能力声明

```yaml
capabilities:
  - id: fs.read
    scope: ["$WORKDIR"]
    reason: "读取你导入的 CSV 文件"
  - id: net.http
    scope: ["api.example.com"]
    reason: "获取汇率数据"
```

规则：

1. **每项必须写 `reason`**，会原样展示给用户。写清楚"为什么"，不要写"需要网络"
2. **`scope` 越窄越好**：域名写到具体主机，路径写到具体子目录。用户看到具体范围才可能给
3. **声明不等于获得**：安装时只展示，运行前裁决，用户三态（授予 / 拒绝 / 未选）
4. **不要多声明**：多声明的能力会让用户不敢装，也让审计里出现你根本没用的记录
5. 调用未声明的能力 → `E_CAPABILITY_UNDECLARED`，这是越权，会被记进审计

`tool.exec` 的 `scope` 只能写客户端注册表里的工具 id。写了注册表以外的 id，安装页会直接标为不可用（`E_TOOL_UNAVAILABLE`），不要指望“名字写对了就能跑”。

### 7.1 缺能力时你该做什么

```
E_CAPABILITY_DENIED   → 提示用户去授权页开启，或降级到不需要该能力的路径
E_CAPABILITY_UNDECLARED → 这是你的 bug，不是用户的问题。改 manifest
E_CHANNEL_DOWN        → Shizuku 掉线或 root 失效。提示用户修复通道，不要重试死循环
```

---

## 8. 插件互调

### 8.1 提供方

```yaml
exposes:
  - name: parse
    input_schema:
      type: object
      properties: { text: { type: string } }
      required: [text]
    output_schema:
      type: object
      properties: { rows: { type: array } }
    uses: [fs.read]        # 跑这个入口会用到我自己的哪些能力
```

### 8.2 调用方

```yaml
consumes:
  - id: yourname/parser
    entry: parse

capabilities:
  - id: invoke.plugin
    scope: ["yourname/parser"]
    reason: "把表格解析交给解析插件"
```

```js
const result = await skill.sysApi("invoke.plugin", {
  id: "yourname/parser",
  entry: "parse",
  input: { text: csvText }
});
```

### 8.3 你必须知道的四件事

1. **对方用对方的授权，不是你的。** 你有 `net.http` 不代表被调用的插件能联网；它缺什么就失败并把错误回给你
2. **只能传 JSON。** 不能传函数、路径、句柄。双向各限 1 MiB（`E_PAYLOAD_TOO_LARGE`）
3. **一次调用是一次完整独立运行**：新进程、新工作目录、新 `run_id`。别指望共享内存或临时文件
4. **硬上限**：递归 3 层（`E_INVOKE_DEPTH`）、同一插件同链不可重入（`E_INVOKE_CYCLE`）、子调用占你的并发配额（`E_BUSY`）、耗你的时间预算（`E_TIMEOUT`）

### 8.4 别做的事

- 不要靠互调拼出一个巨型工作流。平台将来会提供 DAG 编排，届时那才是正确形态
- 不要把互调当 RPC 高频调用，每次都是起进程，成本在几十毫秒到数百毫秒
- 不要在 `input` 里塞超过几 MB 的数据

---

## 9. 错误处理

平台失败时抛异常，`err.code` 是稳定错误码（完整表在 `features.md` §3）。

```js
try {
  await skill.http({ url: "https://api.example.com/rate" });
} catch (e) {
  if (e.code === "E_CAPABILITY_DENIED") {
    skill.log("warn", "用户未授权网络，使用缓存值");
    return fallbackFromStorage();
  }
  if (e.code === "E_TIMEOUT") {
    return { ok: false, message: "请求超时，请稍后重试" };
  }
  throw e;
}
```

原则：

1. **按错误码分支，不要按错误文本**
2. **能降级就降级**，降级不了就返回结构化失败，不要静默吞掉
3. **不要把内部错误直接抛给用户**，翻译成人话再返回
4. `E_RLIMIT` / `E_TIMEOUT` 通常意味着你的实现需要优化，不是环境问题

---

## 10. 调试

| 手段 | 用法 |
|---|---|
| 本地 dev 模式 | 添加本地目录作为源（无签名，仅本机），改文件即重跑 |
| 日志 | `skill.log()` 进运行记录，客户端开发者视图可实时看 |
| 能力探针 | 一键查看本机 Landlock ABI、可用引擎、工具注册表、Shizuku 通道 uid |
| 错误码解释 | 每个码在客户端里有一句人话 + 常见原因 |

本地 dev 模式的插件每次运行都会强提示（红条确认），这是有意的：不要让用户在不知情的情况下跑未签名代码。发布前记得走正常源流程。

---

## 11. 禁忌清单

这些不是"不推荐"，是**做不到**或**会被拒绝**：

| 做不到 | 原因 |
|---|---|
| 起进程、调 shell、跑系统命令 | ABI 没有这个能力 |
| 执行你下载的二进制或原生模块 | 可执行内容只能随 APK，源不分发 ELF |
| 调用注册表以外、或没在 `tool.exec` scope 里的工具 | 工具集合由客户端固定并逐项授权 |
| 读写工作目录外的任何路径 | 路径校验 + Landlock |
| 读别的插件的中间文件 | 每次运行独立目录，Landlock 只放行本 run |
| 把数据藏起来不经过 API 发出去 | 只能经 `skill.http`，受 `net.http` 与 scope 限制 |
| 用 `skill.env` 骗过能力检查 | `env` 只是告知，拦截在实现层 |
| 靠 library 拿超出你声明范围的能力 | library 不能自己申请权限 |

---

## 12. 性能建议

| 建议 | 理由 |
|---|---|
| 默认用 `bundle` | 单文件加载，冷启动最快 |
| 只声明你用到的 `features` | Node 的扩展面都有代价 |
| 控制返回数据量 | 结果会进审计与界面，大结果用 `stream` |
| 别在高频路径里互调 | 每次互调都是新进程 |
| 大量小文件读写合并成一次 | 每次 API 调用都有校验开销 |
| 启动时不要做重活 | 冷启动预算按毫秒算，用户能感知 |
