# FCPE fp16 转换 + A/B (量化管线备选路线, round525)
# int8 三方案 (全图 QDQ 71% / Conv+MatMul 81% / weight-only 93.7% UV) 均未过 f0
# 真值门槛 → fp16 为体积减半的近无损备选。用法: python fcpe_fp16.py
import os
import wave
import numpy as np
import onnx
import onnxruntime as ort
from onnxconverter_common import float16

SRC = r"D:\DSH_work\fcpe_c_v001.onnx"
OUT = r"D:\DSH_work\fcpe_c_v001_fp16.onnx"
JFK = r"D:\DSH_work\jfk.wav"


def load(path: str) -> np.ndarray:
    with wave.open(path, "rb") as w:
        sr = w.getframerate()
        ch = w.getnchannels()
        raw = w.readframes(w.getnframes())
    x = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
    if ch > 1:
        x = x.reshape(-1, ch).mean(axis=1)
    if sr != 16000:
        t0 = np.arange(len(x)) / sr
        t1 = np.arange(int(len(x) * 16000 / sr)) / 16000
        x = np.interp(t1, t0, x).astype(np.float32)
    return x


def run(path: str, x: np.ndarray) -> np.ndarray:
    s = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
    return s.run(None, {"wav": x.reshape(1, -1, 1).astype(np.float32)})[0][0, :, 0]


def main() -> None:
    m = onnx.load(SRC)
    m16 = float16.convert_float_to_float16(m, keep_io_types=True)
    onnx.save(m16, OUT)
    print(f"[fp16] {os.path.getsize(OUT) / 1048576:.2f} MB (源 {os.path.getsize(SRC) / 1048576:.2f} MB)")

    t = np.arange(48000, dtype=np.float32) / 16000
    cases = [("jfk-real", load(JFK)), ("sine-440", (0.3 * np.sin(2 * np.pi * 440 * t)).astype(np.float32))]
    ok = True
    for name, x in cases:
        ref = run(SRC, x)
        got = run(OUT, x)
        n = min(len(ref), len(got))
        rn, gn = ref[:n], got[:n]
        v = (rn > 0) & (gn > 0)
        uv = float(((rn > 0) == (gn > 0)).mean())
        mx = float(np.abs(rn[v] - gn[v]).max()) if v.any() else 0.0
        mr = float((np.abs(rn[v] - gn[v]) / np.maximum(rn[v], 1e-6)).mean()) if v.any() else 0.0
        passed = uv > 0.99 and mx < 5.0 and mr < 0.01
        ok = ok and passed
        print(f"[A/B {name}] uv={uv:.4f} voiced_max={mx:.3f}Hz mean_rel={mr:.5f} -> {'PASS' if passed else 'FAIL'}")
    print("[verify] FP16 A/B", "PASS" if ok else "FAIL")


if __name__ == "__main__":
    main()
