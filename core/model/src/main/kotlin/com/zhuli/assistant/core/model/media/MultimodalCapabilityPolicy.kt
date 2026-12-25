package com.zhuli.assistant.core.model.media

/** 多模态输入类型。 */
enum class MediaKind { IMAGE, VIDEO, AUDIO, DOCUMENT }

/**
 * 多模态输入能力策略（A39 基础）。
 *
 * 目标：辨别输入媒体类型，并按“当前能力集合”判断是否支持；不支持时给出**如实中文提示**，
 * 绝不假装处理。真实文件读取（Photo Picker/SAF/MediaStore）由平台层完成并把结果交给本策略判定。
 */
object MultimodalCapabilityPolicy {

    /** 依据 MIME 归类媒体类型；未知返回 null。 */
    fun classify(mimeType: String?): MediaKind? {
        val m = mimeType?.trim()?.lowercase().orEmpty()
        if (m.isEmpty()) return null
        return when {
            m.startsWith("image/") -> MediaKind.IMAGE
            m.startsWith("video/") -> MediaKind.VIDEO
            m.startsWith("audio/") -> MediaKind.AUDIO
            m.startsWith("text/") ||
                m == "application/pdf" ||
                m.contains("word") ||
                m.contains("excel") ||
                m.contains("sheet") ||
                m.contains("document") -> MediaKind.DOCUMENT
            else -> null
        }
    }

    fun isSupported(kind: MediaKind, supportedKinds: Set<MediaKind>): Boolean = kind in supportedKinds

    /** 不支持时的如实提示（中文，明确不夸大）。 */
    fun unsupportedMessage(kind: MediaKind): String = when (kind) {
        MediaKind.IMAGE -> "当前版本暂不支持图片输入"
        MediaKind.VIDEO -> "当前版本暂不支持视频输入"
        MediaKind.AUDIO -> "当前版本暂不支持音频输入"
        MediaKind.DOCUMENT -> "当前版本暂不支持该文档类型"
    }
}