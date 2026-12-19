package com.example.kernelsustyleuikit.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.runBlocking
import java.util.Locale

/**
 * 最近 N 跳推理耗时统计 (待办7⑤延迟埋点): 滑动窗均值 + 峰值, 真机 <500ms 判定的直接读数。
 * 单写者(转换线程 add) + 双读者(UI轮询) — avg/max 用 @Volatile 快照, 最坏滞后一跳。
 */
class HopStats(private val window: Int = 20) {
    private val ring = LongArray(window.coerceAtLeast(1))
    private var count = 0
    private var idx = 0
    private var sum = 0L

    @Volatile
    var avgMs: Long = 0
        private set

    @Volatile
    var maxMs: Long = 0
        private set

    fun add(ms: Long) {
        if (count < ring.size) {
            count++
        } else {
            sum -= ring[idx] // 窗口满 → 淘汰最旧
        }
        ring[idx] = ms
        sum += ms
        idx = (idx + 1) % ring.size
        avgMs = sum / count
        var m = 0L // 重算窗口峰值 (≤20项, 逐跳O(n)可忽略 — 简单正确优先)
        for (i in 0 until count) if (ring[i] > m) m = ring[i]
        maxMs = m
    }
}

/**
 * 实时变声转换器 (待办7 第③步): 滑窗调度 + 输出拼接 + 回放.
 *
 * 架构 (设计见TXT待办7):
 *  - [MicCapture] 采滚动窗口 → [RvcEngine.convertWindow] 常驻会话推理 (openLive一次)
 *  - 每跳只取窗口输出的【尾部 hop 段】(窗口尾部有完整左上下文, 边缘效应在被丢弃的头部)
 *  - 与上一跳【扣留的 fadeLen 尾段】线性 crossfade 后送 AudioTrack — 消跳变爆音
 *  - 时间轴: 窗口恒以"now"结尾 → 输出尾段 == 本跳新增音频 ✓ (纯函数已单测)
 *
 * round364-366 窗口/跳与 L35 契约对齐 (300ms 核心前提, 见 planChunks 单测):
 *  - hopSec=0.32 ≤ L35 hop 0.35s → 每跳恰 1 块 (keepTail=32帧 ≤ 35帧步长);
 *    0.32s=5120采样=16×320 → 特征帧网格跨跳对齐 (特征缓存就绪, round366);
 *  - windowSec=1.0 = L35 契约最小窗: 块输入窗恒为 body 尾 100 帧 (1.0s 内容),
 *    更长的窗前段特征算了就丢 → 1.0s 窗使 Hubert/f0/高通实喂 2.6s→2.0s (−23%),
 *    与 1.6s 窗质量等价 (同一流区 + 同 0.5s 反射边距);
 *  - 块网格从 bodyEnd 反向锚定 (round365) → 保留段恒为恰 1 块, 与特征帧数契约
 *    差异解耦 (contentvec T=(N−400)/320+1 vs 假特征 N/320 → pLen 可差2帧)。
 *
 * 纯函数放 companion (与MicCapture同法): 无真机即可验证拼接数学。
 */
class LiveConverter(
    private val engine: RvcEngine,
    private val cfg: RvcEngine.Config,
    private val windowSec: Float = 1.0f,
    private val hopSec: Float = baseHopSec(false),
    /** round411: 拼接淡化 5ms (原 40ms) — 用户实测"声音扭曲"同源机制: 上一跳尾段与本跳
     *  头段是【相邻不同内容】, 长混合=时间压缩型涂抹 (每跳一次拖影/微回声); round401 相位
     *  穿线后跳间点击已消, 5ms 微拼足够。round417 实测 5ms 版仍有每跳咔哒 (PC 模拟: 跳网格
     *  样本级不连续 8.6×背景, max 0.646 全刻度) → 已改【重叠请求拼接】(stitchHop, 结构正解):
     *  本跳请求尾 hop+fade 段, 与上一跳尾 fade 段为同一时间片的两次渲染 → 真 crossfade,
     *  消除旧实现的边界时间倒退 fadeLen。 */
    private val fadeMs: Int = 5,
    /** 实时录音落盘目录 (null=不录制); 固定文件名 live_in/live_out.wav, 新会话覆盖旧内容 */
    private val recordDir: java.io.File? = null,
    /** 录制收尾回调: 文件已封口后在转换线程回调路径 (null=不回调) — 无此回调时上层拿不到暂存文件 */
    private val onRecorded: ((String?) -> Unit)? = null,
) {
    companion object {
        internal fun baseHopSec(preferStability: Boolean): Float = if (preferStability) 0.7f else 0.32f

        /** 纯函数: 从完整窗口输出取本跳新增段 (尾部 hopSamples) — 时间轴对齐核心 */
        fun newTail(windowOut: FloatArray, hopSamples: Int): FloatArray =
            if (windowOut.size <= hopSamples) windowOut
            else windowOut.copyOfRange(windowOut.size - hopSamples, windowOut.size)

        /**
         * round395 CPU 防饿死: 计算跟不上播放节奏时沿 L35 整块阶梯拉大跳长
         * (0.32→0.7→1.0s, 对应 keepTail 32/70/100 帧 = 1/2/3 块) —
         * 断续→连续 (延迟变大); 上一跳耗时显著低于当前跳长则回落一档。
         * 纯函数锁测。curSec 单位秒, lastMs=上一跳计算耗时。
         */
        fun nextHopSec(curSec: Float, lastMs: Float, baseSec: Float, maxSec: Float): Float {
            val ladder = floatArrayOf(0.32f, 0.7f, 1.0f).filter { it in baseSec..maxSec }.toFloatArray()
            if (ladder.isEmpty()) return baseSec
            var idx = 0
            for (i in ladder.indices) if (ladder[i] <= curSec + 1e-3f) idx = i
            val overrun = lastMs > ladder[idx] * 1000f * 0.85f
            val underuse = lastMs < ladder[idx] * 1000f * 0.45f && idx > 0
            return when {
                overrun && idx < ladder.size - 1 -> ladder[idx + 1]
                underuse -> ladder[idx - 1]
                else -> ladder[idx]
            }
        }

        /**
         * 纯函数: crossfade — 上一跳扣留的尾段与本跳头部 fadeLen 线性混合
         * (等功率简化为线性; fadeLen=0 即直接拼接)。返回整段应播放数据。
         */
        fun crossfade(heldTail: FloatArray, next: FloatArray, fadeLen: Int): FloatArray {
            val f = fadeLen.coerceIn(0, minOf(heldTail.size, next.size))
            val out = next.copyOf()
            for (i in 0 until f) {
                val a = if (f <= 1) 1f else i.toFloat() / (f - 1) // 首=held末=next, 消边界台阶
                out[i] = heldTail[i] * (1f - a) + next[i] * a
            }
            return out
        }

        /**
         * round420 跨渲染增益匹配: 跳界两侧是不同窗口的渲染 (深度差=跳长), 同内容两渲染
         * 增益差中位 1.29×/p10-p90 0.05-43× → 直接拼接有跳界响度台阶 (浊音界 3.4×背景)。
         * 以重叠区 (头 fadeLen) RMS 比把 [seg] 整体对齐 [held] 电平后再拼 —
         * 逐跳相对校正 (不累积漂移), [gainClamp] 防极端比 (弱音/静音邻接) 过度放大。
         * fadeLen<8 样本时估计不稳 → 原样返回。返回增益后的 seg (调用方的 heldTail
         * 必须取【本返回值】的尾段, 保证下一跳的电平参照链一致)。
         */
        fun matchGain(held: FloatArray, seg: FloatArray, fadeLen: Int, gainClamp: Float = 2f): FloatArray {
            val f = fadeLen.coerceIn(0, minOf(held.size, seg.size))
            if (f < 8) return seg
            var sh = 0.0
            var ss = 0.0
            for (i in 0 until f) {
                sh += held[i].toDouble() * held[i]
                ss += seg[i].toDouble() * seg[i]
            }
            val rh = kotlin.math.sqrt(sh / f)
            val rs = kotlin.math.sqrt(ss / f)
            if (rh <= 1e-6 || rs <= 1e-6) return seg
            val g = (rh / rs).toFloat().coerceIn(1f / gainClamp, gainClamp)
            if (g == 1f) return seg
            return FloatArray(seg.size) { seg[it] * g }
        }

        /**
         * round417 结构正解 (重叠请求拼接): [seg] = 本跳渲染的【尾 hop+fade 段】, 其头 fade
         * 与 [held] (上一跳尾 fade 段) 是【同一时间片的两次渲染】(窗口推进 hop, 请求段长
         * hop+fade → 相邻请求恰重叠 fade)。返回本跳净播段 (恰 [hopSamples]):
         *  头 fade = 两渲染线性混 (消渲染差), 其后 seg[fade..hop]。
         *  首跳 [held] 空 → seg[0..hop] 直出 (尾 fade 递延给下一跳混)。
         * 旧实现 (fade 在相隔 fadeLen 的不同内容间混合 + 边界播放指针倒退 fadeLen) 的
         * 每跳咔哒/时间压缩涂抹由此根治; 每个内容样本恰播一次 (fade 区为混合值)。
         */
        fun stitchHop(held: FloatArray, seg: FloatArray, fadeLen: Int, hopSamples: Int): FloatArray {
            val f = fadeLen.coerceIn(0, minOf(held.size, seg.size))
            val n = hopSamples.coerceAtMost(seg.size)
            val out = FloatArray(n)
            for (i in 0 until n) {
                out[i] = if (i < f) {
                    val a = if (f <= 1) 1f else i.toFloat() / (f - 1)
                    held[i] * (1f - a) + seg[i] * a
                } else {
                    seg[i]
                }
            }
            return out
        }
    }

    /** UI线程stop()写、转换线程循环读 — 必须volatile, 否则热循环可能迟迟看不到停止位 */
    @Volatile
    var isRunning = false
        private set

    /** 最近一跳的推理耗时ms (步骤⑤延迟埋点的数据源) */
    @Volatile
    var lastConvertMs = 0L
        private set

    /** 滑动窗均值/峰值 (⑤: UI轮询读, 真机<500ms判读) */
    val hopStats = HopStats()

    private var live: RvcEngine.LiveSession? = null
    private var mic: MicCapture? = null
    private var track: AudioTrack? = null
    private var heldTail = FloatArray(0)
    private var inWriter: WavIo.StreamWriter? = null
    private var outWriter: WavIo.StreamWriter? = null
    private var recordedOutPath: String? = null

    /**
     * 启动实时链: openLive(首次HTP约60s编译,进度经onStage) → 采集 → 循环窗口转换 → 回放。
     * 前置: RECORD_AUDIO 已授予 (UI层负责请求)。
     */
    fun start(onStage: (String) -> Unit = {}, onDone: (String) -> Unit = {}) {
        if (isRunning) return
        isRunning = true
        Thread({
            try {
                onStage("打开引擎会话…")
                val os = engine.openLive(cfg, onStage)
                live = os

                val m = MicCapture()
                mic = m
                if (!m.start()) {
                    onDone("麦克风启动失败 (检查录音权限)")
                    return@Thread
                }

                // 输出采样率 = 引擎输出 (rvc_whole=48k); float PCM
                val outRate = cfg.outputSampleRate.takeIf { it in 16000..192000 } ?: 48000
                val tr = AudioTrack(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                    AudioFormat.Builder()
                        .setSampleRate(outRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .build(),
                    outRate,                      // bufferSizeInFrames: mono下=1秒采样数
                    AudioTrack.MODE_STREAM,
                    android.media.AudioManager.AUDIO_SESSION_ID_GENERATE,
                )
                track = tr
                tr.play()

                // 实时录音 (round305): 输入=16k窗口的新增hop段 (与输出同时间轴, newTail对齐),
                // 输出= crossfade后真正播放的段 — 双轨都落 app 私有目录, 停止后经SAF导出
                val rd = recordDir
                if (rd != null) {
                    rd.mkdirs()
                    inWriter = WavIo.StreamWriter(java.io.File(rd, "live_in.wav").absolutePath, 16000)
                    outWriter = WavIo.StreamWriter(java.io.File(rd, "live_out.wav").absolutePath, outRate)
                    recordedOutPath = java.io.File(rd, "live_out.wav").absolutePath
                }

                // round395 CPU 防饿死: 跳长自适应 (nextHopSec 纯函数) — 计算跟不上
                // 播放节奏时沿 L35 整块阶梯 0.32→0.7→1.0s 拉大, 断续→连续 (延迟变大)
                var hopCur = hopSec
                val fadeLen = outRate * fadeMs / 1000 // Int运算, 无需toInt (round299告警)
                // round401 激励相位穿线: 跨跳相位接力 (phaseEnd→phaseStart) — 块/跳间正弦相位连续
                var phaseCarry = 0.0
                onStage("实时转换中…")

                while (isRunning) {
                    val hopSamples = (16000 * hopCur).toInt()
                    val hopOut = (outRate * hopCur).toInt()
                    // round417 重叠请求拼接: 请求尾 hopOut+fadeLen (与上一跳尾 fadeLen 为
                    // 同一时间片的两次渲染 → stitchHop 真混合)。帧数向上取整 (48k 基础跳=33帧)
                    val perFrame = outRate / 100
                    val needFrames = ((hopOut + fadeLen + perFrame - 1) / perFrame).coerceAtLeast(1)
                    val t0 = System.currentTimeMillis()
                    val window = m.latest(windowSec)
                    if (window.size < hopSamples) { // 数据不足一跳, 等待
                        Thread.sleep(50)
                        continue
                    }
                    // round362: 本跳只消费尾段 hop → 告知引擎 keepTailFrames,
                    // L35 契约 8块→2块 (输出尾段逐位不变, 逐跳延迟直接受益)
                    // round417: 相位接力按【前移帧数】(hopSec×100) 推进, 与保留帧数解耦
                    val out = runBlocking {
                        engine.convertWindow(
                            window, cfg, os,
                            keepTailFrames = needFrames,
                            phaseStart = phaseCarry,
                            phaseShiftFrames = (hopCur * 100).toInt().coerceAtLeast(1),
                        )
                    }
                    phaseCarry = out.phaseEnd // round401 相位接力
                    val elapsed = System.currentTimeMillis() - t0
                    lastConvertMs = elapsed
                    hopStats.add(elapsed)
                    val hopNext = nextHopSec(hopCur, elapsed.toFloat(), hopSec, windowSec)
                    if (hopNext != hopCur) {
                        hopCur = hopNext
                        onStage("实时转换中… (跳长 %.2fs 自适应)".format(Locale.US, hopCur))
                    }

                    // round417 结构正解: 本跳净播恰 hopOut (尾 fade 递延下一跳混),
                    // 消除旧拼接的边界时间倒退 fadeLen (每跳咔哒/时间压缩涂抹)
                    // round420: 跨渲染增益匹配后再拼 (heldTail 取增益后尾段, 电平参照链一致)
                    val seg = matchGain(heldTail, newTail(out.audio, hopOut + fadeLen), fadeLen)
                    val play = stitchHop(heldTail, seg, fadeLen, hopOut)
                    heldTail = if (seg.size > fadeLen) seg.copyOfRange(seg.size - fadeLen, seg.size) else seg
                    // 双轨录制: 输入取本跳新增hop (窗口尾部), 输出取播放段 — 两轨起点同帧对齐
                    inWriter?.let { w -> w.write(newTail(window, hopSamples)) }
                    outWriter?.write(play)
                    tr.write(play, 0, play.size, AudioTrack.WRITE_BLOCKING)
                }
            } catch (t: Throwable) {
                Log.e("TyRVC/Live", "实时链异常", t)
                onDone("实时转换中断: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                isRunning = false
                runCatching { mic?.stop() }
                runCatching { track?.pause(); track?.flush(); track?.release() }
                runCatching { live?.let { engine.closeLive(it) } }
                runCatching { inWriter?.close() }
                runCatching { outWriter?.close() }
                val rec = recordedOutPath
                inWriter = null; outWriter = null; recordedOutPath = null
                mic = null; track = null; live = null; heldTail = FloatArray(0)
                // 录音文件已封口 → 再回调 (上层据此露出"保存录音"; 未录制时不回调)
                if (rec != null) runCatching { onRecorded?.invoke(rec) }
            }
        }, "live-convert").also { it.start() }
    }

    fun stop() {
        isRunning = false
    }
}
