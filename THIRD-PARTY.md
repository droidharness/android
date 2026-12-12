# 第三方组件与许可

本仓库（`android/`）自身代码以 **Apache-2.0** 发布（见 `LICENSE`），
必须随分发附带的声明见 `NOTICE`。

## 运行时第三方

| 组件 | 版本 | 许可证 | 位置 |
|---|---|---|---|
| QuickJS-ng | 见 `scripts/fetch-quickjs.sh` 的 `QJS_VERSION` | **MIT** | `app/src/main/cpp/quickjs/`（源码随仓库，编译进 `libjsrt.so`） |

除此之外没有运行时第三方依赖：`core/` 只用 JDK 标准库；Android 壳只用系统 API。
NDK 与 bionic 属于 Android 系统组件，按 Android SDK 的条款使用，不随本仓库分发。

### QuickJS-ng 许可证全文

```
QuickJS-ng

Copyright (c) 2017-2025 Fabrice Bellard
Copyright (c) 2017-2025 Charlie Gordon
Copyright (c) 2023-2025 Ben Noordhuis
Copyright (c) 2023-2025 Saúl Ibarra Corretgé

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL
THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.
```

同一份文本也放在 `app/src/main/cpp/quickjs/LICENSE`，方便上游核对。

## 分发时要做到的事

1. 附上 `LICENSE`（Apache-2.0 全文）与 `NOTICE`（本产品的归属声明）；
2. 保留 `THIRD-PARTY.md` 里 QuickJS-ng 的版权行与许可全文（MIT 的唯一要求）；
3. 若修改了 `quickjs/` 下的源码，在 `THIRD-PARTY.md` 里注明“已修改”；
4. 不要移除源码文件头部的版权注释。

## 不依赖许可证约束、但我们会做的事

- 提供可编译出该 APK 的对应源码（见 `SOURCE.md`），带版本 tag；
- 应用内「关于」页给出源码地址与所用许可证；
- 不把 API Key、审计日志做成只有作者能解开的黑箱。
