package com.zhuli.assistant.platform.capture

import java.security.MessageDigest

/**
 * 稳定内容哈希键工厂（P3 幂等修复）。
 *
 * sink 对 sourceKey 建唯一索引（重复提交直接忽略），因此键必须满足：
 * - 同内容恒等：同内容重复提交只入库一次（幂等）；
 * - 不同内容必然不同：同一毫秒/同一通知 key 下内容变化不能被唯一索引吞掉；
 * - 不依赖挂钟时间：同一毫秒的不同内容互不冲突，重复分享不因时间戳漂移而重复入库。
 *
 * 全部为纯函数（无 Android 依赖），可在 JVM 单测中直接验证。
 */
object CaptureKeyFactory {

    /** sourceKey 中内容哈希尾段长度（十六进制字符）。 */
    const val CONTENT_HASH_TAIL = 16

    private val WHITESPACE = Regex("\\s+")

    /**
     * 规范化文本：去首尾空白、把连续空白折叠为单个空格。
     * “hello  world” 与 “hello world” 视为同一内容。
     */
    fun normalize(text: String): String = text.trim().replace(WHITESPACE, " ")

    /** SHA-256 十六进制（完整 64 位），与 sink 的 contentHash 同算法。 */
    fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }

    /** 规范化内容哈希短尾（默认 [CONTENT_HASH_TAIL] 位十六进制）。 */
    fun contentHashTail(text: String, tail: Int = CONTENT_HASH_TAIL): String =
        sha256Hex(normalize(text)).take(tail.coerceIn(1, 64))

    /**
     * 分享键：`share:<hash16>`。
     * 同一规范化内容恒等；不同内容各自入库；不包含任何时间成分，
     * 因此“同一毫秒分享两次相同内容”只入库一次，“同一毫秒不同内容”互不冲突。
     */
    fun shareSourceKey(text: String): String = "share:${contentHashTail(text)}"

    /**
     * 分享 ref：与键同源的稳定引用（无时间成分），便于审计回溯到内容指纹。
     */
    fun shareSourceRef(text: String): String = shareSourceKey(text)

    /**
     * 纯流分享（无正文、仅 EXTRA_STREAM URI）的键：以 URI 字符串哈希区分不同文件。
     * 避免所有 stream-only 分享塌缩成同一个空内容键。
     */
    fun shareStreamSourceKey(streamUri: String): String =
        "share:stream:${contentHashTail(streamUri)}"

    /**
     * 短信键：`sms:<sender>:<timestampMillis>:<hash16>`。
     * 在 sender+timestamp 基础上追加内容哈希短尾：
     * 同发送人同毫秒的不同短信各自入库（不再被唯一索引吞掉），
     * 同发送人同毫秒同正文仍然幂等去重。
     */
    fun smsSourceKey(sender: String, timestampMillis: Long, text: String): String =
        "sms:${sender.trim()}:$timestampMillis:${contentHashTail(text)}"
}