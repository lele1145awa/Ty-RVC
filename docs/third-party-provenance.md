# 第三方资产来源与分发说明

## FCPE 基频模型

- 上游：[CNChTu/FCPE 的 `fcpe_c_v001.pt`](https://github.com/CNChTu/FCPE/blob/819765c8db719c457f53aaee3238879ab98ed0cd/torchfcpe/assets/fcpe_c_v001.pt)，对应提交 `819765c8db719c457f53aaee3238879ab98ed0cd`，上游对象 ID `1741230325796805def4b15aebc12c56c70da974`。
- 本地原始文件 43,363,260 字节，核对与上述对象一致。SHA-256：`b9aeaeb673436eeda50ceafd632aa681aa63417e52eae4207503d180c9b10015`。
- [固定提交的许可证](https://github.com/CNChTu/FCPE/blob/819765c8db719c457f53aaee3238879ab98ed0cd/LICENSE)为 MIT（Copyright (c) 2023 CN_ChiTu）。检查时该资产目录只有权重；未见同目录独立条款。上游 [`setup.py`](https://github.com/CNChTu/FCPE/blob/main/setup.py)把 `assets/*` 纳入声明为 MIT 的 Python 包。上述是该权重随 MIT 项目发布的依据，不是对训练数据权利的独立核验。
- 本项目将其导出为 ONNX，转换为 FP16 并保留浮点输入输出；原始 `.pt` 不随仓库或 APK 分发。内置 `app/src/main/assets/f0/fcpe_c_v001_fp16.onnx` 的 SHA-256：`52d6772332d6a52b47e4f168402339d8c9443b7ec4451ffa12541e3b9afe7d8a`。APK 附 MIT 文本和版权行。

## WebView 展示资源

直接来源基线：[KernelSU Style UI Kit 的资产目录](https://github.com/chenaizhang/KernelSU-Style-UI-Kit/tree/7467e9781bb365a8dbbe3c5cfabde7271496d350/app/src/main/assets/webview)。下表的三处差异经回溯，均与[模板初始提交](https://github.com/chenaizhang/KernelSU-Style-UI-Kit/tree/e6a467ac252ea5fab13b6769aed039e1ab95f1bd/app/src/main/assets/webview)匹配；差异来自模板后续提交的本地化，不计作 Ty RVC 自行改写。比较忽略 CRLF/LF 和文件末尾空白。

| 文件 | 比对结果 |
| --- | --- |
| `colors_light.css`、`colors_dark.css` | 与模板基线一致 |
| `font.css` | 与模板一致；使用系统字体族，无随附字体文件 |
| `markdown.css`、`suggested_changes.css` | 与模板基线一致 |
| `syntax_light.css`、`syntax_dark.css` | 与模板一致；保留文件头的 [Primer Light](https://github.com/primer/github-syntax-light) / [Primer Dark](https://github.com/primer/github-syntax-dark) 来源 |
| `markdown.js` | Ty RVC 版本使用固定 `Commit` 按钮文字；基线改用 HTML 的 `data-commit-label` |
| `template.html`、`template_dark.html` | Ty RVC 版本没有 `data-commit-label` 属性；两者引用包内 CSS/JS |

`markdown.js` 和 `markdown.css` 内有 GitHub 项目问题链接；未找到足以独立确认其更早来源或许可的证据。直接来源已核对，不把模板的许可声明视为其所有素材权属都已证明。

## Release 运行时依赖

见 [运行时许可索引](../app/src/main/assets/licenses/runtime-notices/INDEX.txt)。索引基于本版实际解析的 `releaseRuntimeClasspath`；附录保留构件内检出的运行时许可与通知原文。未内嵌声明的依赖仍需核对实际版本的上游声明。高通随包原始 Notice 按原样保留；GPL 与专有 QNN 的组合分发确认独立于本次归集。
