# 模型量化矩阵与工具（round525-526，goal 量化管线）

判据契约：**量化不得默认牺牲音质**——过 A/B 门槛才放行，不达标如实记录、全精度保留默认。

## ① FCPE f0 模型（f0 是音高真值，门槛：UV 一致率>0.99 / 浊音 mean_rel<1%）

| 方案 | 体积 | UV 一致率 | 浊音 mean_rel | 判定 |
|---|---|---|---|---|
| 全精度 | 41.78 MB | — | — | 默认 |
| int8 全图 QDQ | 11.04 MB | 71.2% | 20.2% | ✗ |
| int8 QDQ 仅 Conv/MatMul | 11.55 MB | 81.5% | 19.0% | ✗ |
| int8 weight-only | 11.40 MB | 93.7% | 1.95% | ✗ |
| **fp16** | **21.00 MB** | **99.55%** | **0.36%** | ✓ **达标（50%）** |

参考指标（非契约）：fp16 浊音帧 99.4%<5Hz（p50=0.08Hz），仅 5/848 个 UV 置信边界
毛刺帧（最大 115Hz，10ms 级不可听）。

## ② 内容模型 contentvec/hubert（门槛：特征余弦 mean>0.99/p5>0.98 + 阶跃指标）

| 方案 | 体积 | 余弦 mean / p5 | 阶跃 | 判定 |
|---|---|---|---|---|
| 全精度 | 361.5 MB | — | — | 默认 |
| int8 weight-only | 105.6 MB | 0.894 / 0.446 | p1 差 +0.032 超线 | ✗（q8 颤音风险数字实证） |
| **fp16** | **181.5 MB** | **1.00000 / 0.99999** | p1 差 +0.00004，增量比 1.000 | ✓ **达标（50%）** |

## 结论与放行

- **fp16 双件达标放行**（fcpe 21MB / contentvec 181.5MB，均为 IO fp32 的普通 ONNX，
  App 导入流水线天然兼容——无需任何 App 侧改动；无 QDQ 节点不触发 contentQuantized 警示，
  与"A/B 达标免警示"语义一致）；
- **int8 两模型均不达标**（激活/权重量化扰动超过 latent argmax 与特征空间容忍度），
  如实记录，**全精度保留默认**；
- 分发建议：体积敏感场景用 fp16 件（F0 槽直接导入 / 内容模型替换 contentvec_v2.onnx）。

## 工具

- `fcpe_quantize.py`（int8 矩阵：QDQ 全图 / 仅 Conv+MatMul / weight-only）+ `fcpe_fp16.py`
- `contentvec_quantize.py`（weight-only，自动排除 SDPA 激活乘等 25 个非权重 MatMul/Conv）
  + `contentvec_fp16.py`
- 全部含 A/B 断言（PASS/FAIL 二值输出）；依赖与用法见 tools/fcpe/README.md
