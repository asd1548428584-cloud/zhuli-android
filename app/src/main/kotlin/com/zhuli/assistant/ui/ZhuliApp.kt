package com.zhuli.assistant.ui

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
import com.zhuli.assistant.ui.screens.ChatScreen
import com.zhuli.assistant.ui.screens.MemoryScreen
import com.zhuli.assistant.ui.screens.SettingsScreen
import com.zhuli.assistant.ui.screens.WorkbenchScreen

enum class MainTab(val label: String, val glyph: String) {
    CHAT("聊天", "聊"),
    WORKBENCH("工作台", "台"),
    MEMORY("记忆", "忆"),
    SETTINGS("设置", "设"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZhuliApp(
    state: AppUiState,
    chatState: ChatUiState,
    onWriteProbe: () -> Unit,
    onSettingChanged: (String, String) -> Unit,
    onSettingReset: (String) -> Unit,
    onSaveProvider: (ProviderForm) -> Unit,
    onTestProvider: () -> Unit,
    onChatDraftChange: (String) -> Unit,
    onChatSend: () -> Unit,
    onChatCancel: () -> Unit,
) {
    var selectedTabName by rememberSaveable { mutableStateOf(MainTab.CHAT.name) }
    val selectedTab = MainTab.valueOf(selectedTabName)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column {
                        Text("zhuli", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "A0 · 本地运行基座",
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
                        icon = { Text(tab.glyph, style = MaterialTheme.typography.titleMedium) },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag("tab_${tab.name.lowercase()}"),
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (selectedTab) {
                MainTab.CHAT -> ChatScreen(
                    appState = state,
                    chatState = chatState,
                    onDraftChange = onChatDraftChange,
                    onSend = onChatSend,
                    onCancel = onChatCancel,
                )
                MainTab.WORKBENCH -> WorkbenchScreen(state = state, onWriteProbe = onWriteProbe)
                MainTab.MEMORY -> MemoryScreen()
                MainTab.SETTINGS -> SettingsScreen(
                    state = state,
                    onSettingChanged = onSettingChanged,
                    onSettingReset = onSettingReset,
                    onSaveProvider = onSaveProvider,
                    onTestProvider = onTestProvider,
                )
            }
        }
    }
}
