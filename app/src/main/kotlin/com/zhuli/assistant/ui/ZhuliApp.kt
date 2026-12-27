package com.zhuli.assistant.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.zhuli.assistant.ui.screens.ChatScreen
import com.zhuli.assistant.ui.screens.MemoryScreen
import com.zhuli.assistant.ui.screens.SettingsScreen
import com.zhuli.assistant.ui.screens.TodayScreen
import com.zhuli.assistant.ui.screens.WorkbenchScreen
import com.zhuli.assistant.ui.AgentUiState
import com.zhuli.assistant.source.InstalledAppInfo
import com.zhuli.assistant.BuildConfig

enum class MainTab(val label: String, val glyph: String) {
    CHAT("对话", "聊"),
    TODAY("今日", "今"),
    WORKBENCH("计划", "台"),
    MEMORY("记忆", "忆"),
    SETTINGS("设置", "设"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZhuliApp(
    state: AppUiState,
    chatState: ChatUiState,
    memoryState: MemoryUiState,
    onWriteProbe: () -> Unit,
    agentState: AgentUiState = AgentUiState(),
    onAgentGoalChange: (String) -> Unit = {},
    onAgentPlan: () -> Unit = {},
    onAgentExecute: (String) -> Unit = {},
    onAgentApprove: (String) -> Unit = {},
    onAgentDeny: (String) -> Unit = {},
    onAgentCancel: (String) -> Unit = {},
    onAgentRefresh: () -> Unit = {},
    onAgentClearMessage: () -> Unit = {},
    onSettingChanged: (String, String) -> Unit,
    onSettingReset: (String) -> Unit,
    onSaveProvider: (ProviderForm) -> Unit,
    onTestProvider: () -> Unit,
    onUpdateSource: (String, Boolean?, Boolean?, Int?) -> Unit,
    onSetNotificationAllowed: (String, String?, Boolean) -> Unit,
    onSyncSource: (Context, String) -> Unit = { _, _ -> },
    onSyncAll: (Context) -> Unit = {},
    onSeedNotificationRules: (List<InstalledAppInfo>) -> Unit = {},
    onRefreshSourceAccess: (Context) -> Unit = {},
    onChatDraftChange: (String) -> Unit,
    onChatSend: () -> Unit,
    onChatCancel: () -> Unit,
    onChatWebSearchToggle: (Boolean) -> Unit = {},
    onChatDismissWebPage: () -> Unit = {},
    onChatNewConversation: () -> Unit = {},
    onChatSelectConversation: (String) -> Unit = {},
    onChatApprovePendingWrite: () -> Unit = {},
    onChatDenyPendingWrite: () -> Unit = {},
    onMemoryQueryChange: (String) -> Unit,
    onMemorySearch: () -> Unit,
    onMemoryExtractLatest: () -> Unit,
    onMemoryRebuildEmbeddings: () -> Unit,
    onMemoryAcceptCandidate: (String) -> Unit,
    onMemoryRejectCandidate: (String) -> Unit,
    onMemoryCorrectFact: (String, String) -> Unit,
    onMemoryDeleteFact: (String) -> Unit,
    onMemoryDeleteFacts: (Set<String>) -> Unit = {},
    onMemoryRequestBatchPurge: (Set<String>) -> Unit = {},
    onMemoryConfirmBatchPurge: () -> Unit = {},
    onMemoryCancelBatchPurge: () -> Unit = {},
    onMemoryPurgeFact: (String) -> Unit = {},
    onMemoryConfirmPurge: () -> Unit = {},
    onMemoryCancelPurge: () -> Unit = {},
    onMemoryClearMessage: () -> Unit,
    onInboxIgnore: (List<String>) -> Unit = {},
    onInboxRestore: (List<String>) -> Unit = {},
    onInboxReprocess: (List<String>, Context) -> Unit = { _, _ -> },
    onInboxDelete: (String) -> Unit = {},
    onInboxDeleteCanonical: (String) -> Unit = {},
    onInboxClearMessage: () -> Unit = {},
) {
    var selectedTabName by rememberSaveable { mutableStateOf(MainTab.CHAT.name) }
    val selectedTab = MainTab.valueOf(selectedTabName)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column {
                        Text(
                            "zhuli",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            "${BuildConfig.VERSION_NAME} · 本地优先的个人助手",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTabName = tab.name },
                        icon = {
                            Text(
                                tab.glyph,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { contentDescription = "切换到" + tab.label },
                            )
                        },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag("tab_${tab.name.lowercase()}"),
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (selectedTab) {
                MainTab.TODAY -> TodayScreen(state = state)
                MainTab.CHAT -> ChatScreen(
                    appState = state,
                    chatState = chatState,
                    onDraftChange = onChatDraftChange,
                    onSend = onChatSend,
                    onCancel = onChatCancel,
                    onWebSearchToggle = onChatWebSearchToggle,
                    onDismissWebPage = onChatDismissWebPage,
                    onNewConversation = onChatNewConversation,
                    onSelectConversation = onChatSelectConversation,
                    onApprovePendingWrite = onChatApprovePendingWrite,
                    onDenyPendingWrite = onChatDenyPendingWrite,
                )
                MainTab.WORKBENCH -> WorkbenchScreen(
                    state = state,
                    onWriteProbe = onWriteProbe,
                    agentState = agentState,
                    onGoalChange = onAgentGoalChange,
                    onPlan = onAgentPlan,
                    onExecute = onAgentExecute,
                    onApprove = onAgentApprove,
                    onDeny = onAgentDeny,
                    onCancel = onAgentCancel,
                    onRefresh = onAgentRefresh,
                    onClearMessage = onAgentClearMessage,
                    onInboxIgnore = onInboxIgnore,
                    onInboxRestore = onInboxRestore,
                    onInboxReprocess = onInboxReprocess,
                    onInboxDelete = onInboxDelete,
                    onInboxDeleteCanonical = onInboxDeleteCanonical,
                    onInboxClearMessage = onInboxClearMessage,
                )
                MainTab.MEMORY -> MemoryScreen(
                    state = memoryState,
                    onQueryChange = onMemoryQueryChange,
                    onSearch = onMemorySearch,
                    onExtractLatest = onMemoryExtractLatest,
                    onRebuildEmbeddings = onMemoryRebuildEmbeddings,
                    onAcceptCandidate = onMemoryAcceptCandidate,
                    onRejectCandidate = onMemoryRejectCandidate,
                    onCorrectFact = onMemoryCorrectFact,
                    onDeleteFact = onMemoryDeleteFact,
                    onDeleteFacts = onMemoryDeleteFacts,
                    onRequestBatchPurge = onMemoryRequestBatchPurge,
                    onConfirmBatchPurge = onMemoryConfirmBatchPurge,
                    onCancelBatchPurge = onMemoryCancelBatchPurge,
                    onPurgeFact = onMemoryPurgeFact,
                    onConfirmPurge = onMemoryConfirmPurge,
                    onCancelPurge = onMemoryCancelPurge,
                    onClearMessage = onMemoryClearMessage,
                )
                MainTab.SETTINGS -> SettingsScreen(
                    state = state,
                    onSettingChanged = onSettingChanged,
                    onSettingReset = onSettingReset,
                    onSaveProvider = onSaveProvider,
                    onTestProvider = onTestProvider,
                    onUpdateSource = onUpdateSource,
                    onSetNotificationAllowed = onSetNotificationAllowed,
                    onSyncSource = onSyncSource,
                    onSyncAll = onSyncAll,
                    onSeedNotificationRules = onSeedNotificationRules,
                    onRefreshSourceAccess = onRefreshSourceAccess,
                )
            }
        }
    }
}
