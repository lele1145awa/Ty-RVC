# FCPE int8 静态量化 (goal① of 量化管线, round525)
# fcpe_c_v001.onnx (41.78MB) → fcpe_c_v001_int8.onnx (QDQ int8) + 严格精度 A/B。
# 契约 (goal): f0 是音高真值, 门槛从严 — UV 一致率>0.99 / 浊音 mean_rel<1% /
# 浊音 max<5Hz 才判达标; 不达标如实报告, 全精度保留默认。
# 校准集: 真实语音窗口 + 正弦音 + 静音 (覆盖浊音/UV/幅度谱)。
# 用法: python fcpe_quantize.py [--src fcpe_c_v001.onnx] [--calib jfk.wav]
import sys
import argparse
import pathlib

sys.path.insert(0, str(pathlib.Path(__file__).parent / "fcpe_src"))

import wave
import numpy as np
import onnxruntime as ort
from onnxruntime.quantization import quantize_static, quantize_dynamic, QuantType, QuantFormat
from onnxruntime.quantization.calibrate import CalibrationDataReader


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


class FcpeCalibReader(CalibrationDataReader):
    """校准样本: 真实语音 2s 窗口 (50% overlap) + 220/440Hz 正弦 + 静音 + 低幅噪声"""

    def __init__(self, wav_path: str, input_name: str):
        self.input_name = input_name
        samples = []
        if wav_path:
            x = load_wav_16k_mono(wav_path)
            win, hop = 32000, 16000
            for s in range(0, max(1, len(x) - win + 1), hop):
                samples.append(x[s:s + win])
        t = np.arange(32000, dtype=np.float32) / 16000
        samples.append(0.3 * np.sin(2 * np.pi * 220 * t))
        samples.append(0.3 * np.sin(2 * np.pi * 440 * t))
        samples.append(np.zeros(32000, dtype=np.float32))
        samples.append(0.01 * np.random.default_rng(0).standard_normal(32000).astype(np.float32))
        self.batches = [s.reshape(1, -1, 1) for s in samples]
        self.idx = 0

    def get_next(self):
        if self.idx >= len(self.batches):
            return None
        b = {self.input_name: self.batches[self.idx]}
        self.idx += 1
        return b

    def rewind(self):
        self.idx = 0


def run_model(path: str, x: np.ndarray) -> np.ndarray:
    sess = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
    name = sess.get_inputs()[0].name
    return sess.run(None, {name: x.reshape(1, -1, 1).astype(np.float32)})[0][0, :, 0]


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default=r"D:\DSH_work\fcpe_c_v001.onnx")
    ap.add_argument("--calib", default=r"D:\DSH_work\jfk.wav")
    ap.add_argument("--out", default=r"D:\DSH_work\fcpe_c_v001_int8.onnx")
    a = ap.parse_args()

    import onnx

    model = onnx.load(a.src)
    input_name = model.graph.input[0].name
    print(f"[src] {a.src}: input={input_name}")

    reader = FcpeCalibReader(a.calib, input_name)
    print(f"[calib] {len(reader.batches)} batches (real speech windows + sine + silence + noise)")

    # round525 v4: weight-only + 首尾敏感层保 fp32 (node_matmul=input_stack 首层,
    # node_MatMul_70=output_proj logits — decode 对末层最敏感) —
    # v1 全图 QDQ UV 71% / v2 Conv+MatMul QDQ 81% / v3 weight-only 93.7% 均未过线
    quantize_dynamic(
        model_input=a.src,
        model_output=a.out,
        weight_type=QuantType.QInt8,
        per_channel=True,
        nodes_to_exclude=["node_matmul", "node_MatMul_70"],
    )
    import os

    src_mb = os.path.getsize(a.src) / 1048576
    out_mb = os.path.getsize(a.out) / 1048576
    print(f"[quantized] {a.out}: {out_mb:.2f} MB (源 {src_mb:.2f} MB, {out_mb / src_mb:.1%})")

    # ===== 严格 A/B: 全精度 vs int8 (jfk 真实语音 + 440Hz 正弦 + 静音) =====
    cases = []
    if a.calib:
        cases.append(("jfk-real", load_wav_16k_mono(a.calib)))
    t = np.arange(48000, dtype=np.float32) / 16000
    cases.append(("sine-440", 0.3 * np.sin(2 * np.pi * 440 * t)))
    cases.append(("silence", np.zeros(16000, dtype=np.float32)))

    ok = True
    for name, x in cases:
        ref = run_model(a.src, x)
        got = run_model(a.out, x)
        n = min(len(ref), len(got))
        rn, gn = ref[:n], got[:n]
        voiced = (rn > 0) & (gn > 0)
        uv_agree = ((rn > 0) == (gn > 0)).mean()
        max_diff = float(np.abs(rn[voiced] - gn[voiced]).max()) if voiced.any() else 0.0
        mean_rel = float((np.abs(rn[voiced] - gn[voiced]) / np.maximum(rn[voiced], 1e-6)).mean()) if voiced.any() else 0.0
        passed = uv_agree > 0.99 and max_diff < 5.0 and mean_rel < 0.01
        ok = ok and passed
        print(f"[A/B {name}] frames={n} uv_agree={uv_agree:.4f} voiced_max={max_diff:.3f}Hz "
              f"mean_rel={mean_rel:.5f} -> {'PASS' if passed else 'FAIL'}")

    if ok:
        print("[verify] INT8 A/B PASS — 量化产物达音高真值门槛")
    else:
        print("[verify] INT8 A/B FAIL — 量化产物不达标, 保留全精度为默认 (goal 契约)")


if __name__ == "__main__":
    main()
