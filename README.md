<div align="center">

<img src="docs/ty-app-icon.svg" alt="Ty RVC 应用图标" width="96">

# Ty RVC

**Android 本地 AI 变声，支持骁龙 NPU 加速**  
支持文件转换与实时监听，也可使用 CPU 推理。

</div>

<p align="center">
  <img src="docs/screenshots/rvc-parameters.jpg" alt="Miuix 转换参数" width="24%">
  <img src="docs/screenshots/rvc-conversion.jpg" alt="Miuix 文件变声结果" width="24%">
  <img src="docs/screenshots/material-settings.jpg" alt="Material 3 设置" width="24%">
</p>

## 关于项目

Ty RVC 在手机上运行 RVC 变声，不需要把录音或模型上传到推理服务器。你可以导入音频文件生成 WAV，也可以通过麦克风实时变声并监听结果。界面可在 Miuix 与 Material 3 之间切换。

- **模型导入**：支持兼容的 RVC ONNX 模型，也能在设备上把受支持的 `.pth` 转换为 ONNX。应用不附带音色模型。
- **音高提取**：内置 FCPE，可导入兼容的 RMVPE 或 FCPE 模型；内置 FCPE 不负责音色转换。
- **推理后端**：支持 CPU 和高通 QNN/HTP。NPU 是否实际加速取决于设备、模型与算子分配；不可用时可使用 CPU。文件转换会显示采样确认的执行后端。

> [!NOTE]
> 安装要求：Android 12（API 31）或更高版本，ARM64。文件转换已在骁龙 8+ Gen 1（SM8475）和骁龙 8 Gen 3（SM8650）验证主模型使用 NPU；这不代表所有模型与实时场景都有相同表现。

## 下载与使用

APK 计划通过 [GitHub Releases](https://github.com/lele1145awa/Ty-RVC/releases) 免费提供，以实际发布记录为准。

**CPU 默认可用，无需下载 QNN。** 若要启用骁龙 NPU，可在初次设置或 **RVC 设置 → 转换参数 → 推理后端** 选择 NPU。阅读并同意 Qualcomm 许可后，应用才会从 Maven Central 下载并校验运行库；跳过或不可用时仍可使用 CPU。

首次使用：

1. 打开 **RVC → RVC 设置 → 模型管理**，导入兼容的内容模型和获授权的变声模型，并选中要使用的音色。
2. F0 来源默认用内置 FCPE；需要 RMVPE 时，切换至自定义并导入相应模型。
3. 回到 **RVC** 页，选择音频并开始转换，或启动实时变声。实时监听建议戴耳机，避免麦克风把扬声器输出再次录入。

报告问题时，请附上设备型号、Android 版本、App 版本、模型类型和复现步骤。公开提交诊断日志前，请检查其中是否有个人信息；不必上传原录音或模型权重。

## 从源码构建

使用仓库自带的 Gradle Wrapper。源码和字节码目标为 Java 21；当前工程使用 Android SDK 37.2 和 Build Tools 37.0.0。安装 SDK 并配置本机路径后执行：

```sh
./gradlew :app:assembleDebug
```

Windows 使用 `gradlew.bat :app:assembleDebug`。Release 使用 `:app:assembleRelease`；签名参数和密钥仅在本机配置，不提交到仓库。普通构建无需 `-PwithExperimentalModels`。APK 不附带高通运行库；CPU 默认可用，用户可以在同意许可后从 Maven Central 获取可选的 QNN 组件。包外加载的设备兼容性需要实机验证。

## 项目引用与致谢

- **变声与模型转换**：[RVC WebUI](https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI) 提供算法参考；[MicMask](https://github.com/Taocrypt/MicMask) 提供 `.pth` 转换实现与模板的上游基础。
- **音高与推理**：[TorchFCPE](https://github.com/CNChTu/FCPE) 提供内置音高模型的上游基础；[ONNX Runtime](https://github.com/microsoft/onnxruntime) 提供推理运行时，[ONNX Runtime QNN EP](https://github.com/onnxruntime/onnxruntime-qnn) 与 [Qualcomm AI Engine Direct](https://www.qualcomm.com/developer/software/qualcomm-ai-engine-direct-sdk) 提供 NPU 路径。
- **界面**：[KernelSU Style UI Kit](https://github.com/chenaizhang/KernelSU-Style-UI-Kit) 是界面模板来源；[Miuix](https://github.com/compose-miuix-ui/miuix) 和 [AndroidX / Jetpack Compose](https://github.com/androidx/androidx) 提供界面组件。

完整的归属、版本和许可范围见[第三方声明](app/src/main/assets/licenses/OSS_LICENSES.txt)和[第三方资产来源说明](docs/third-party-provenance.md)。

## 许可证

Ty RVC 项目源码使用 [GNU GPL v3](LICENSE)。第三方代码、模型和二进制组件按各自条款许可；高通 QNN 运行库不是 Ty RVC 的 GPL 源码。请只使用有权处理的音频和模型，并遵守适用的合成内容标识要求。
