package com.zhuli.assistant.core.model.media

/** 媒体/SAF 访问判定结果。 */
enum class MediaAccessResult { READABLE, NEEDS_PERMISSION, UNSUPPORTED }

/**
 * 媒体/SAF 访问策略（A27，安全默认）。
 *
 * 目标：在真正读取媒体/文档前，按“读权限是否已授予”与“SAF 是否可用”给出保守判定，
 * 绝不假装可读、绝不宣称“已读取”或“无授权也能读”。真实读取由平台层完成。
 */
object MediaAccessPolicy {

    /**
     * 保守判定访问结果。
     *
     * - DOCUMENT：仅当 safAvailable==true 时 READABLE；否则 NEEDS_PERMISSION（需用户经系统文件选择授权）。
     *   是否 UNSUPPORTED 由上层能力集合决定，此处绝不直接声称可读。
     * - IMAGE/VIDEO/AUDIO：readPermissionGranted==true 或 safAvailable==true 时 READABLE；否则 NEEDS_PERMISSION。
     */
    fun decide(kind: MediaKind, readPermissionGranted: Boolean, safAvailable: Boolean): MediaAccessResult =
        when (kind) {
            MediaKind.DOCUMENT ->
                if (safAvailable) MediaAccessResult.READABLE else MediaAccessResult.NEEDS_PERMISSION
            MediaKind.IMAGE, MediaKind.VIDEO, MediaKind.AUDIO ->
                if (readPermissionGranted || safAvailable) MediaAccessResult.READABLE
                else MediaAccessResult.NEEDS_PERMISSION
        }

    /** 对各结果给出如实中文说明（不夸大、不宣称已读取或无授权可读）。 */
    fun rationale(result: MediaAccessResult): String = when (result) {
        MediaAccessResult.READABLE -> "可读：已获得访问授权，可通过系统授予的访问读取该媒体/文档"
        MediaAccessResult.NEEDS_PERMISSION -> "需要授权：请通过系统文件/媒体选择授予访问后再读取"
        MediaAccessResult.UNSUPPORTED -> "当前不支持：该媒体/文档类型在本版本无法访问"
    }
}