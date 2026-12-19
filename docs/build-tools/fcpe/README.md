# FCPE 音高模型导出与验证工具 (goal②, round523)

TorchFCPE (CNChTu/FCPE, MIT) 的 bundled 模型 fcpe_c_v001.pt → ONNX 导出工具链。
导出图 = wav(1,T,1) → f0(1,N,1) 端到端（mel 前端 + CFNaiveMelPE + local_argmax 解码
+ threshold 0.006 烘焙）；尾帧对齐/UV/f0_min(80)/f0_max(880)/interp 留 Kotlin
`FcpeF0Extractor` 后处理（README infer() 同口径）。

## 材料获取（国内镜像优先）

1. 源码（jsdelivr CDN 单文件，GitHub 大包直连易截断）：
   - `https://cdn.jsdelivr.net/gh/CNChTu/FCPE@main/torchfcpe/<file>.py`（9 个顶层文件）
   - `https://cdn.jsdelivr.net/gh/CNChTu/FCPE@main/torchfcpe/f02midi/<file>.py`（5 个）
   - 放置为 `torchfcpe/` 包（f02midi 为其子包）
2. 权重（43,363,260 字节，与 GitHub contents API size 校验一致）：
   - `https://gh-proxy.com/https://raw.githubusercontent.com/CNChTu/FCPE/main/torchfcpe/assets/fcpe_c_v001.pt`
   - （ghproxy.net 慢、jsdelivr 超 20MB 限）

## Python 依赖（PYTHONPATH 指向工具库目录）

- 真装（模型/导出真实依赖，阿里/清华 PyPI 镜像）：
  torch 2.15(+cpu) / onnx / onnxruntime / numpy / einops / local-attention /
  hyper-connections / onnxscript / onnx-ir
- stub（仅 f02midi MIDI 导出用，导出路径不触达，空包/raise 桩即可）：
  torchaudio / librosa / pydub / matplotlib / pretty_midi
- 上游 trace 适配（fcpe_src 副本 mel_extractor.py，注释标明）：
  移除 min/max 打印校验（数据依赖分支）、pad/mode 简化为长音频路径
  （T > n_fft 下与原语义恒等）

## 用法

    python fcpe_export.py --pt fcpe_c_v001.pt --out fcpe_c_v001.onnx
    python fcpe_verify_real.py [wav16k路径]   # 默认 D:\DSH_work\jfk.wav

导出自带随机信号 A/B（torch vs onnxruntime, max_diff<1e-3）；
verify_real 自带真实语音逐帧 A/B（UV 一致率>0.99、浊音 mean_rel<1%、max<5Hz）。

## 量化实验矩阵（round525，f0 真值门槛：UV>0.99 / 浊音 mean_rel<1% / max<5Hz）

| 方案 | 体积 | UV 一致率 | 浊音 mean_rel | 结论 |
|---|---|---|---|---|
| 全精度（基线） | 41.78 MB | — | — | 默认 |
| int8 全图 QDQ | 11.04 MB | 71.2% | 20.2% | 不达标 |
| int8 QDQ（仅 Conv/MatMul） | 11.55 MB | 81.5% | 19.0% | 不达标 |
| int8 weight-only | 11.40 MB | 93.7% | 1.95% | 不达标 |
| **fp16** | **21.00 MB** | **99.55%** | **0.36%** | 5/848 毛刺帧超 5Hz（p50=0.08Hz，p99=3.17Hz） |

结论（goal 契约：不达标明说、全精度保留默认）：**int8 三方案均未过 f0 真值门槛**；
fp16 实质无损（99.4% 浊音帧 <5Hz，毛刺集中在 UV 置信边界）但严格 max 指标未过。
决策待定：fp16 21MB vs 全精度 42MB vs 继续磨 int8。工具：fcpe_quantize.py（int8 矩阵）
/ fcpe_fp16.py（fp16+分布 A/B）。

## 实测基线（2026-12-17）


- **单文件大小 41.78 MB**（权重内联；注意 torch 2.15 导出器默认外置 .onnx.data，
  导出脚本已自动内联合并并删除 sidecar —— App 单文件导入的前提）
- 随机信号 A/B: max_diff=0.000214（32000 采样 → 200 帧）
- 真实语音 A/B (jfk.wav 11s, 1100 帧): UV 一致率 99.82%（仅帧边界 ±1 帧差）、
  浊音帧 max_diff 1.32Hz（基频 ~200Hz 的 5‰）、mean_rel 0.0022%
