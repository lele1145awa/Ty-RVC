# 内容模型 fp16 转换 + A/B (量化管线 goal② 矩阵补全, round526)
# int8 weight-only 已 FAIL (余弦 mean 0.894/p5 0.446) — fp16 为近无损减半备选。
# 判据同 contentvec_quantize: 余弦 mean>0.99/p5>0.98 + 阶跃 (相邻帧余弦 p1 差
# <0.02, 帧间增量 p99 比 <1.5)。
# 用法: python contentvec_fp16.py [--src contentvec_v2.onnx] [--calib jfk.wav]
import os
import wave
import argparse
import numpy as np
import onnx
import onnxruntime as ort
from onnxconverter_common import float16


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
    sess = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
    inp = sess.get_inputs()[0]
    feed = x.reshape(1, -1, 1).astype(np.float32) if len(inp.shape) == 3 else x.reshape(1, -1).astype(np.float32)
    return np.asarray(sess.run(None, {inp.name: feed})[0])[0]


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default=r"D:\DSH_work\contentvec_v2.onnx")
    ap.add_argument("--calib", default=r"D:\DSH_work\jfk.wav")
    ap.add_argument("--out", default=r"D:\DSH_work\contentvec_v2_fp16.onnx")
    a = ap.parse_args()

    m = onnx.load(a.src)
    m16 = float16.convert_float_to_float16(m, keep_io_types=True)
    onnx.save(m16, a.out)
    print(f"[fp16] {os.path.getsize(a.out) / 1048576:.1f} MB (源 {os.path.getsize(a.src) / 1048576:.1f} MB)")

    x = load_wav_16k_mono(a.calib)[: 16000 * 3]
    ref = run_feat(a.src, x)
    got = run_feat(a.out, x)
    n = min(ref.shape[0], got.shape[0])
    ref, got = ref[:n], got[:n]

    num = (ref * got).sum(axis=1)
    den = np.linalg.norm(ref, axis=1) * np.linalg.norm(got, axis=1) + 1e-9
    cos = num / den
    dref = np.linalg.norm(np.diff(ref, axis=0), axis=1)
    dgot = np.linalg.norm(np.diff(got, axis=0), axis=1)
    cos_ref_n = (ref[1:] * ref[:-1]).sum(1) / (
        np.linalg.norm(ref[1:], axis=1) * np.linalg.norm(ref[:-1], axis=1) + 1e-9)
    cos_got_n = (got[1:] * got[:-1]).sum(1) / (
        np.linalg.norm(got[1:], axis=1) * np.linalg.norm(got[:-1], axis=1) + 1e-9)

    cos_mean, cos_p5 = float(cos.mean()), float(np.percentile(cos, 5))
    step_p1_diff = float(np.percentile(cos_got_n, 1) - np.percentile(cos_ref_n, 1))
    step_ratio = float(np.percentile(dgot, 99) / (np.percentile(dref, 99) + 1e-9))
    ok_cos = cos_mean > 0.99 and cos_p5 > 0.98
    ok_step = abs(step_p1_diff) < 0.02 and step_ratio < 1.5
    print(f"[A/B] 帧数={n} 余弦 mean={cos_mean:.5f} p5={cos_p5:.5f} -> {'PASS' if ok_cos else 'FAIL'}")
    print(f"[A/B] 阶跃: 相邻帧余弦 p1 差={step_p1_diff:+.5f}, 帧间增量 p99 比={step_ratio:.3f} -> {'PASS' if ok_step else 'FAIL'}")
    print("[verify] CONTENTVEC FP16 A/B", "PASS" if (ok_cos and ok_step) else "FAIL — 保留全精度默认")


if __name__ == "__main__":
    main()
