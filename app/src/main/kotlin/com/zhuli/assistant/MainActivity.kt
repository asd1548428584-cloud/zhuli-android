package com.zhuli.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zhuli.assistant.ui.AppViewModel
import com.zhuli.assistant.ui.ChatViewModel
import com.zhuli.assistant.ui.ZhuliApp
import com.zhuli.assistant.ui.theme.ZhuliTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as ZhuliApplication).container
        setContent {
            val viewModel: AppViewModel = viewModel { AppViewModel(container) }
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val chatViewModel: ChatViewModel = viewModel { ChatViewModel(container) }
            val chatState by chatViewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (state.themeValue) {
                "LIGHT" -> false
                "DARK" -> true
                else -> systemDark
            }
            ZhuliTheme(darkTheme = darkTheme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ZhuliApp(
                        state = state,
                        chatState = chatState,
                        onWriteProbe = viewModel::writeProbe,
                        onSettingChanged = viewModel::setSetting,
                        onSettingReset = viewModel::resetSetting,
                        onSaveProvider = viewModel::saveProvider,
                        onTestProvider = viewModel::testProvider,
                        onChatDraftChange = chatViewModel::updateDraft,
                        onChatSend = chatViewModel::sendDraft,
                        onChatCancel = chatViewModel::cancel,
                    )
                }
            }
        }
    }
}
