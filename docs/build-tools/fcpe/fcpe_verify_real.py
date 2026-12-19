# FCPE 导出图 vs 官方 torch 推理 — 真实语音逐帧 A/B (goal② 质量验证)
# A: torchfcpe InferCFNaiveMelPE.forward (wav2mel + model.infer local_argmax threshold=0.006)
# B: fcpe_c_v001.onnx (同链烘焙) — 逐帧对比 f0 (允许 N±1 帧边缘差)
import sys
import pathlib

sys.path.insert(0, str(pathlib.Path(__file__).parent / "fcpe_src"))

import wave
import numpy as np
import torch
import onnxruntime as ort
from torchfcpe.models_infer import spawn_infer_model_from_pt


def load_wav_16k_mono(path: str) -> np.ndarray:
    with wave.open(path, "rb") as w:
        sr = w.getframerate()
        ch = w.getnchannels()
        sw = w.getsampwidth()
        raw = w.readframes(w.getnframes())
    x = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
    if ch > 1:
        x = x.reshape(-1, ch).mean(axis=1)
    if sr != 16000:  # 线性重采样 (验证用, 精度足够)
        t_old = np.arange(len(x)) / sr
        t_new = np.arange(int(len(x) * 16000 / sr)) / 16000
        x = np.interp(t_new, t_old, x).astype(np.float32)
    return x


def main() -> None:
    wav_path = sys.argv[1] if len(sys.argv) > 1 else r"D:\DSH_work\jfk.wav"
    onnx_path = r"D:\DSH_work\fcpe_c_v001.onnx"

    x = load_wav_16k_mono(wav_path)
    print(f"[audio] {wav_path}: {len(x)} samples @16k ({len(x)/16000:.2f}s)")

    infer = spawn_infer_model_from_pt(r"D:\DSH_work\fcpe_c_v001.pt", device="cpu", bundled_model=True)
    infer.eval()
    wav_t = torch.from_numpy(x).view(1, -1, 1)
    with torch.no_grad():
        # A: 官方 forward = wav2mel + model.infer (local_argmax, threshold=0.006)
        ref = infer(wav_t, 16000, decoder_mode="local_argmax", threshold=0.006).numpy()[0, :, 0]

    sess = ort.InferenceSession(onnx_path, providers=["CPUExecutionProvider"])
    got = sess.run(None, {"wav": x.reshape(1, -1, 1).astype(np.float32)})[0][0, :, 0]

    n = min(len(ref), len(got))
    ref_n, got_n = ref[:n], got[:n]
    voiced = (ref_n > 0) & (got_n > 0)
    diff = np.abs(ref_n - got_n)
    rel = np.where(ref_n > 0, diff / np.maximum(ref_n, 1e-6), 0.0)
    uv_agree = ((ref_n > 0) == (got_n > 0)).mean()
    print(f"[compare] frames ref={len(ref)} got={len(got)} (compare {n})")
    print(f"[compare] UV 一致率: {uv_agree:.4f}")
    print(f"[compare] 浊音帧 max_diff: {diff[voiced].max() if voiced.any() else 0:.4f} Hz, "
          f"mean_rel: {rel[voiced].mean() if voiced.any() else 0:.6f}")
    print(f"[compare] 全帧 max_diff: {diff.max():.4f} Hz")
    assert uv_agree > 0.99, f"UV 判定不一致率过高: {1 - uv_agree}"
    # 浊音帧 1Hz 级 (基频 ~200Hz 的 5‰, 远低于听觉 JND ~1%) 即视为等价;
    # UV 边界帧 (单侧 voiced) 允许少数 (帧边界 ±1 帧语义差)
    assert (diff[voiced].max() if voiced.any() else 0) < 5.0, "浊音帧偏差 > 5Hz"
    assert rel[voiced].mean() < 0.01, "浊音帧平均相对偏差 > 1%"
    print("[verify] REAL-SPEECH A/B OK")


if __name__ == "__main__":
    main()
