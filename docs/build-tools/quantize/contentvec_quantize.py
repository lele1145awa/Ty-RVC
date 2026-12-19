# 内容模型 (contentvec/hubert) int8 量化 + 严格 A/B (量化管线 goal②, round526)
# 判据 (goal + q8 块阶跃颤音风险史):
#   1) 特征余弦相似度: 帧 mean>0.99 且 p5>0.98
#   2) 块阶跃检测 (颤音风险): 相邻帧余弦 p1 量化-全精度 差 <0.02 (量化不得引入
#      帧间跳变), 且相邻帧 L2 增量幅度 p99 比 <1.5x
# 不达标如实报告, 全精度保留默认 (goal 契约)。
# 用法: python contentvec_quantize.py [--src contentvec_v2.onnx] [--calib jfk.wav]
import os
import wave
import argparse
import numpy as np
import onnxruntime as ort
from onnxruntime.quantization import quantize_dynamic, QuantType


def load_wav_16k_mono(path: str) -> np.ndarray:
    with wave.open(path, "rb") as w:
        sr = w.getframerate()
        ch = w.getnchannels()
        raw = w.readframes(w.getnframes())
    x = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
    if ch > 1:
        x = x.reshape(-1, ch).mean(axis=1)
    if sr != 16000:
        t_old = np.arange(len(x)) / sr
        t_new = np.arange(int(len(x) * 16000 / sr)) / 16000
        x = np.interp(t_new, t_old, x).astype(np.float32)
    return x


def run_feat(path: str, x: np.ndarray) -> np.ndarray:
    """内容模型: wav(1,T) 或 (1,T,1) → 特征 (T,256) — 先探输入签名"""
    sess = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
    inp = sess.get_inputs()[0]
    shape = inp.shape
    if len(shape) == 3:
        feed = x.reshape(1, -1, 1).astype(np.float32)
    else:
        feed = x.reshape(1, -1).astype(np.float32)
    out = sess.run(None, {inp.name: feed})[0]
    return np.asarray(out)[0]  # (T, 256)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default=r"D:\DSH_work\contentvec_v2.onnx")
    ap.add_argument("--calib", default=r"D:\DSH_work\jfk.wav")
    ap.add_argument("--out", default=r"D:\DSH_work\contentvec_v2_int8w.onnx")
    a = ap.parse_args()

    # weight-only int8 (FCPE 矩阵教训: 激活量化是精度主凶; 内容模型同理先走 weight-only)
    # round526: 排除非权重 MatMul/Conv (SDPA 展开的 QK^T/V 激活乘 + node_conv1d_7
    # 计算权重 mul_2) — 量化器只吃真 initializer 权重
    computed_weight_nodes = [
        "node_conv1d_7",
        "node_scaled_dot_product_attention", "node_scaled_dot_product_attention_1",
        "node_scaled_dot_product_attention_2", "node_scaled_dot_product_attention_3",
        "node_scaled_dot_product_attention_4", "node_scaled_dot_product_attention_5",
        "node_scaled_dot_product_attention_6", "node_scaled_dot_product_attention_7",
        "node_scaled_dot_product_attention_8", "node_scaled_dot_product_attention_9",
        "node_scaled_dot_product_attention_10", "node_scaled_dot_product_attention_11",
        "node_MatMul_216", "node_MatMul_289", "node_MatMul_362", "node_MatMul_435",
        "node_MatMul_508", "node_MatMul_581", "node_MatMul_654", "node_MatMul_727",
        "node_MatMul_800", "node_MatMul_873", "node_MatMul_946", "node_MatMul_1019",
    ]
    quantize_dynamic(
        model_input=a.src,
        model_output=a.out,
        weight_type=QuantType.QInt8,
        per_channel=True,
        nodes_to_exclude=computed_weight_nodes,
    )
    print(f"[quantized] {os.path.getsize(a.out) / 1048576:.1f} MB "
          f"(源 {os.path.getsize(a.src) / 1048576:.1f} MB)")

    x = load_wav_16k_mono(a.calib)
    x = x[: 16000 * 3]  # 3s 窗 (特征 T≈300)
    ref = run_feat(a.src, x)
    got = run_feat(a.out, x)
    n = min(ref.shape[0], got.shape[0])
    ref, got = ref[:n], got[:n]

    # 1) 帧余弦相似度
    num = (ref * got).sum(axis=1)
    den = np.linalg.norm(ref, axis=1) * np.linalg.norm(got, axis=1) + 1e-9
    cos = num / den
    # 2) 块阶跃 (帧间跳变) 检测
    dref = np.linalg.norm(np.diff(ref, axis=0), axis=1)
    dgot = np.linalg.norm(np.diff(got, axis=0), axis=1)
    cos_ref_n = (ref[1:] * ref[:-1]).sum(1) / (
        np.linalg.norm(ref[1:], axis=1) * np.linalg.norm(ref[:-1], axis=1) + 1e-9
    )
    cos_got_n = (got[1:] * got[:-1]).sum(1) / (
        np.linalg.norm(got[1:], axis=1) * np.linalg.norm(got[:-1], axis=1) + 1e-9
    )

    cos_mean, cos_p5 = float(cos.mean()), float(np.percentile(cos, 5))
    step_p1_diff = float(np.percentile(cos_got_n, 1) - np.percentile(cos_ref_n, 1))
    step_ratio = float(np.percentile(dgot, 99) / (np.percentile(dref, 99) + 1e-9))

    ok_cos = cos_mean > 0.99 and cos_p5 > 0.98
    ok_step = abs(step_p1_diff) < 0.02 and step_ratio < 1.5
    print(f"[A/B] 特征帧数={n} 余弦 mean={cos_mean:.5f} p5={cos_p5:.5f} -> {'PASS' if ok_cos else 'FAIL'}")
    print(f"[A/B] 阶跃: 相邻帧余弦 p1 差={step_p1_diff:+.5f} (|.|<0.02), "
          f"帧间增量 p99 比={step_ratio:.3f} (<1.5) -> {'PASS' if ok_step else 'FAIL'}")
    print("[verify] CONTENTVEC INT8W A/B", "PASS" if (ok_cos and ok_step) else "FAIL — 保留全精度默认")


if __name__ == "__main__":
    main()
