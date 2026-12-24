package com.zhuli.assistant.platform.capture

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle

/**
 * 分享入口：透传主题，无界面（V1.4 §6.1：用户主动分享文本）。
 *
 * - 只处理 ACTION_SEND + text/plain；解析 EXTRA_TEXT / EXTRA_SUBJECT / EXTRA_STREAM；
 * - EXTRA_STREAM 仅记录 URI 字符串与 MIME，不读取任意文件内容（后续文件需用户明确选择）；
 * - 提交走 [CaptureRuntime.submitAsync]（进程级 IO 作用域），随后立即 finish；
 * - 透明主题、不留在最近任务（见清单 android:theme / excludeFromRecents / noHistory）；
 * - 不吞掉其他正常启动：MainActivity 的 launcher 声明在 app 清单中，不受影响。
 */
class ShareCaptureActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val intent = intent ?: run { finish(); return }
            if (intent.action != Intent.ACTION_SEND) {
                finish()
                return
            }
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()
            val mimeType = intent.type
            val streamUri = streamUri(intent)
            if (text.isBlank() && streamUri == null) {
                // 没有可采集内容：静默退出，不落库。
                finish()
                return
            }

            if (CaptureRuntime.isSourceEnabled(CaptureSourceType.SHARE)) {
                val capture = CapturedSourceSanitizer.sanitize(
                    CapturedSource(
                    sourceType = CaptureSourceType.SHARE,
                    sourceRef = "share:${System.currentTimeMillis()}",
                    sourceKey = "share:${System.currentTimeMillis()}",
                    capturedAt = System.currentTimeMillis(),
                    contentType = mimeType ?: "text/plain",
                    contentText = text,
                    originPackage = callingPackage,
                    title = subject,
                    metadata = buildMap {
                        streamUri?.let { put("streamUri", it) }
                        put("action", intent.action.toString())
                    },
                    )
                )
                CaptureRuntime.submitAsync(capture)
            }
            // 用户分享网址/文字时打开本应用的聊天页；即使没有开启“分享采集”也要能阅读/提问。
            // 只打开文字；纯图片等 stream-only 分享仍只做本地采集，不做媒体理解。
            if (text.isNotBlank()) {
                val launch = packageManager.getLaunchIntentForPackage(packageName)
                if (launch != null) {
                    launch.action = Intent.ACTION_SEND
                    launch.type = "text/plain"
                    launch.putExtra(Intent.EXTRA_TEXT, text)
                    subject?.let { launch.putExtra(Intent.EXTRA_SUBJECT, it) }
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    startActivity(launch)
                }
            }
        } catch (_: Throwable) {
            // 分享入口任何异常都不得崩溃或阻塞系统分享面板。
        }
        finish()
    }

    private fun streamUri(intent: Intent): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.toString()
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.toString()
            }
        } catch (_: Throwable) {
            null
        }
    }
}
