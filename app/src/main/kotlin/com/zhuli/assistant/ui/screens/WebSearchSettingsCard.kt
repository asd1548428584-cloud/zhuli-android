package com.zhuli.assistant.ui.screens

import com.zhuli.assistant.ui.components.accessibleClickable

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.ui.components.InfoCardText
import com.zhuli.assistant.ui.components.InfoCard
import com.zhuli.assistant.websearch.PageReadCodes
import com.zhuli.assistant.websearch.PageReadResult
import com.zhuli.assistant.websearch.SearchCodes
import com.zhuli.assistant.websearch.SearchEngineId
import com.zhuli.assistant.websearch.SearchHit
import com.zhuli.assistant.websearch.SearchOutcome
import com.zhuli.assistant.websearch.UrlExtractor
import com.zhuli.assistant.websearch.WebPageReader
import com.zhuli.assistant.websearch.WebSearchService
import kotlinx.coroutines.launch

/** 浏览器搜索说明、引擎清单与本地试搜/读网页入口（不消耗 API 额度）。 */
@Composable
fun WebSearchSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val searchService = remember { WebSearchService() }
    val pageReader = remember { WebPageReader() }
    var query by remember { mutableStateOf("DeepSeek") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var pageTitle by remember { mutableStateOf<String?>(null) }
    var pageExcerpt by remember { mutableStateOf<String?>(null) }

    InfoCard(
        title = "网页与搜索",
        modifier = Modifier.testTag("web_search_settings"),
    ) {
        Text(
            "聊天页输入栏可打开「联网搜索」。内置免费网页搜索源：Bing、DuckDuckGo（HTML/Lite）、Yahoo、Mojeek、Brave、百度、360、SearXNG。" +
                "无需额外 API Key；某个来源超时、被拦截或改版时自动尝试其他来源。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "只读取网页文字，不解析图片、音频、视频。网页内容按不可信外部数据处理，经过隐私门后才会发给模型。分享网址到本应用会打开聊天页并显示网页预览。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("搜索词，或完整网址") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("web_settings_query"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            Button(
                onClick = {
                    if (busy) return@Button
                    busy = true
                    notice = null
                    pageTitle = null
                    pageExcerpt = null
                    scope.launch {
                        val outcome = runCatching { searchService.search(query.trim(), maxResults = 6) }.getOrNull()
                        if (outcome == null) {
                            hits = emptyList()
                            notice = "搜索失败：NETWORK"
                        } else {
                            hits = outcome.hits
                            notice = searchNotice(outcome)
                        }
                        busy = false
                    }
                },
                enabled = query.isNotBlank() && !busy,
                modifier = Modifier.testTag("web_settings_search"),
            ) { Text("试搜") }
            OutlinedButton(
                onClick = {
                    if (busy) return@OutlinedButton
                    val url = UrlExtractor.firstUrl(query) ?: query.trim()
                    if (url.isBlank()) return@OutlinedButton
                    busy = true
                    notice = null
                    hits = emptyList()
                    pageTitle = null
                    pageExcerpt = null
                    scope.launch {
                        val result = runCatching { pageReader.read(url) }.getOrNull()
                        when (result) {
                            is PageReadResult.Success -> {
                                pageTitle = result.page.title
                                pageExcerpt = buildString {
                                    append(result.page.finalUrl).append('\n')
                                    append(result.page.text.take(800))
                                }
                                notice = "网页阅读成功：${result.page.charCount} 字（只含文字）"
                            }
                            is PageReadResult.Failed -> notice = "读取网页失败：${pageCodeText(result.code)}"
                            null -> notice = "读取网页失败：NETWORK"
                        }
                        busy = false
                    }
                },
                enabled = query.isNotBlank() && !busy,
                modifier = Modifier.testTag("web_settings_read"),
            ) { Text("读取网页") }
        }
        if (busy) {
            Text("正在联网…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
        }
        notice?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp).testTag("web_settings_notice"),
            )
        }
        pageTitle?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("web_settings_page_title"))
            pageExcerpt?.let { text ->
                Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("web_settings_page_text"))
            }
        }
        hits.forEachIndexed { index, hit ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .accessibleClickable(onClickLabel = "打开搜索结果链接") {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(hit.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
            ) {
                Text(
                    "${index + 1}. ${hit.title} · ${hit.engine.displayName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(hit.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (hit.snippet.isNotBlank()) {
                    Text(hit.snippet.take(200), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    InfoCardText(
        title = "隐私说明",
        text = "搜索词只会发给所选免费搜索源；包含 API Key、密码、验证码等硬红线内容时整次阻断、不发起搜索；手机号/邮箱/地址形态会被替换为占位符。应用不缓存搜索词到磁盘。",
    )
}

private fun searchNotice(outcome: SearchOutcome): String {
    val failed = outcome.enginesFailed.joinToString("、") { it.displayName }
    val suffix = if (failed.isNotBlank()) "；失败/未返回：$failed" else ""
    return when (outcome.errorCode) {
        null -> "搜索完成：${outcome.hits.size} 条结果，尝试 ${outcome.enginesAttempted.joinToString("、") { it.displayName }}$suffix" +
            if (outcome.queryRedacted) "；查询已脱敏" else ""
        SearchCodes.QUERY_BLOCKED -> "查询包含密码、API Key 等硬红线内容，已阻断（未发起请求）"
        SearchCodes.EMPTY_QUERY -> "搜索词为空"
        SearchCodes.NO_RESULTS -> "没有搜到结果$suffix"
        SearchCodes.ALL_ENGINES_FAILED -> "所有内置搜索源均暂不可用$suffix"
        else -> "搜索失败：${outcome.errorCode}$suffix"
    }
}

private fun pageCodeText(code: String): String = when (code) {
    PageReadCodes.INVALID_URL -> "网址格式无效（只支持 http/https）"
    PageReadCodes.PRIVATE_ADDRESS_BLOCKED -> "不读取本机或局域网/私有地址"
    PageReadCodes.FETCH_FAILED -> "网络失败或超时"
    PageReadCodes.HTTP_ERROR -> "网页返回错误状态"
    PageReadCodes.TOO_LARGE -> "网页超过大小上限"
    PageReadCodes.UNSUPPORTED_CONTENT -> "该链接不是可读取的文字网页"
    PageReadCodes.EMPTY_CONTENT -> "网页没有可提取的正文"
    PageReadCodes.PARSE_FAILED -> "网页解析失败"
    else -> code
}
