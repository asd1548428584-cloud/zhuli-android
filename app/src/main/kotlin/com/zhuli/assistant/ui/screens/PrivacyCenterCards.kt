package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.components.InfoCardText

/**
 * 隐私与 DLP 说明 + 当前统计。只展示规则/计数，不展示正文。
 * 轻量分级：硬红线阻断、D2 文本脱敏；普通个人数据在用途授权下允许出网。
 */
@Composable
fun PrivacyCenterCard(state: AppUiState) {
    InfoCardText(
        title = "隐私与 DLP（数据防泄漏）",
        text = "DLP 是出网前的数据防泄漏检查。本应用不追求把一切信息都挡住，而是按风险分级：" +
            "密码、API Key、私钥、JWT、银行卡、身份证号、验证码等硬红线整次阻断；" +
            "手机号、邮箱、地址形态文本替换为 [手机号]/[邮箱]/[地址]；" +
            "普通个人数据在用途授权下允许发送到当前配置的 API。",
        modifier = Modifier.testTag("privacy_dlp_info"),
    )
    InfoCardText(
        title = "当前出网规则",
        text = "· 聊天只发送当前输入、会话历史、本地检索到的有效记忆（且记忆来源需允许云端处理）。\n" +
            "· 记忆抽取、Embedding、Agent 计划、日报/周报、网页搜索结果都显式声明用途，经同一个 EgressGateway。\n" +
            "· 数据来源的「允许云端 API 处理」关闭时，不进入云端分析；后台任务抽取前会再次校验。\n" +
            "· 审计只记录用途、字段数量、脱敏数量和固定原因码，不记录正文或密钥。\n" +
            "· 图片/录音/视频本轮不支持；网页只读取文字并标明来源，网页内容按不可信数据处理。",
        modifier = Modifier.testTag("privacy_dlp_rules"),
    )
    InfoCardText(
        title = "当前统计",
        text = "本地有效来源 ${state.sourceSummary.totalActive} 条；累计阻断出网 ${state.blockedAuditCount} 次；" +
            "最近 ${state.recentAudits.size} 条出网记录中允许 ${state.recentAudits.count { it.allowed }} 次。",
        modifier = Modifier.testTag("privacy_dlp_stats"),
    )
    AuditAndSourcesCard(state)
}

@Composable
fun DlpNoticeCard() {
    InfoCardText(
        title = "提示",
        text = "DLP 是规则与出网授权结合的最佳努力，不是绝对的数据防泄漏系统；未配置的 API Key 不会被发送。",
    )
}
