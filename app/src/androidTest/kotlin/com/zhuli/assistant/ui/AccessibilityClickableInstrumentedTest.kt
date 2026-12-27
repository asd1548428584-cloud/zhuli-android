package com.zhuli.assistant.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zhuli.assistant.ui.components.accessibleClickable
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P7：自定义可点击入口的无障碍契约。
 * 验证 Role.Button、点击动作与至少 48dp 的触控目标（视觉内容仍可很小）。
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityClickableInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun accessibleClickableExposesButtonRoleClickActionAndMinimumTarget() {
        var clicks = 0
        composeRule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .testTag("a11y_clickable_target")
                        .accessibleClickable(onClickLabel = "打开示例") { clicks++ },
                ) {
                    Text("示例")
                }
            }
        }

        composeRule.onNodeWithTag("a11y_clickable_target")
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, clicks)
    }
}
