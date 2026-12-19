# FCPE (CNChTu/FCPE, MIT) pt→ONNX 导出工具 (goal②, round523)
# 端到端 wav(1,1,T)→f0(1,N,1): Wav2MelModule.mel_extractor + CFNaiveMelPE +
# local_argmax 解码 (gather±4 期望, clamp 重写) + cent_to_f0 + threshold mask(0.006)。
# 尾帧对齐/UV/f0_min/max/interp 留 Kotlin F0Provider (与 RmvpeF0Extractor 同位处理)。
# 用法: python fcpe_export.py --pt fcpe_c_v001.pt --out fcpe_c_v001.onnx
import sys
import argparse
import pathlib

sys.path.insert(0, str(pathlib.Path(__file__).parent / "fcpe_src"))

import numpy as np
import torch
from torchfcpe.models_infer import spawn_infer_model_from_pt


class ExportWrapper(torch.nn.Module):
    """wav (1,1,T) → f0 (1,N,1); local_argmax+threshold 烘焙进图, 其余后处理留 Kotlin"""

    def __init__(self, infer_model):
        super().__init__()
        self.wav2mel = infer_model.wav2mel
        self.model = infer_model.model
        self.register_buffer("cent_table", infer_model.model.cent_table)

    def forward(self, wav: torch.Tensor) -> torch.Tensor:
        # wav: (B, T, 1) — TorchFCPE README 约定 (B, n_sample, 1)
        # mel 前端 (16k/128/1024/hop160/0-8000, log(clip 1e-5)); sr=16000 与模块一致 → 无重采样
        mel = self.wav2mel.mel_extractor(wav, 0, no_cache_window=True)  # (1, M, 128)
        latent = self.model(mel)  # (1, M, 360)
        # local_argmax: argmax ±4 bin 期望 (models.py latent2cents_local_decoder 同式)
        conf, max_index = torch.max(latent, dim=-1, keepdim=True)
        idx = torch.arange(0, 9, device=latent.device).view(1, 1, 9) + (max_index - 4)
        idx = torch.clamp(idx, 0, latent.shape[-1] - 1)
        ci = self.cent_table.view(1, 1, -1).expand(latent.shape[0], latent.shape[1], -1)
        ci_l = torch.gather(ci, -1, idx)
        y_l = torch.gather(latent, -1, idx)
        cents = torch.sum(ci_l * y_l, dim=-1, keepdim=True) / torch.sum(y_l, dim=-1, keepdim=True)
        f0 = 10.0 * torch.pow(2.0, cents / 1200.0)  # models.py cent_to_f0
        # threshold mask (README 默认 0.006): 低置信帧 = 无声 (f0=0), 与 infer() uv 语义一致
        f0 = torch.where(conf <= 0.006, torch.zeros_like(f0), f0)
        return f0


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--pt", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()

    infer = spawn_infer_model_from_pt(a.pt, device="cpu", bundled_model=True)
    infer.eval()
    wrap = ExportWrapper(infer).eval()

    wav = torch.zeros(1, 16000, 1)  # (B, T, 1) — README 输入约定
    torch.onnx.export(
        wrap,
        (wav,),
        a.out,
        input_names=["wav"],
        output_names=["f0"],
        dynamic_axes={"wav": {1: "samples"}, "f0": {1: "frames"}},
        opset_version=17,
    )
    print(f"[exported] {a.out}")

    # 权重内联 (round523 修: torch 2.15 导出器默认把大初始器外置 .onnx.data —
    # App 单文件导入会缺权重; onnx.load 读回合并后重存为单文件)
    import onnx

    model = onnx.load(a.out)
    onnx.save(model, a.out)
    import os

    print(f"[inline] single file: {os.path.getsize(a.out) / 1048576:.2f} MB")
    data_sidecar = a.out + ".data"
    if os.path.exists(data_sidecar):
        os.remove(data_sidecar)
        print("[inline] removed external .data sidecar")

    # A/B 验证: torch vs onnxruntime (随机语音状噪声)
    import onnxruntime as ort

    rng = np.random.default_rng(0)
    x = (rng.standard_normal((1, 32000, 1)) * 0.1).astype(np.float32)
    with torch.no_grad():
        ref = wrap(torch.from_numpy(x)).numpy()
    sess = ort.InferenceSession(a.out, providers=["CPUExecutionProvider"])
    got = sess.run(None, {"wav": x})[0]
    diff = float(np.abs(ref - got).max())
    print(f"[verify] frames ref={ref.shape} got={got.shape} max_diff={diff:.6f}")
    assert ref.shape == got.shape, "输出形状不一致"
    assert diff < 1e-3, f"ONNX 与 torch 输出偏差过大: {diff}"
    print("[verify] OK")


if __name__ == "__main__":
    main()
