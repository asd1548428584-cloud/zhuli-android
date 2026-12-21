package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** LedgerParser 金额解析单测（纯函数）。 */
class LedgerParserTest {

    @Test
    fun `parses expense with yuan suffix`() {
        val entries = LedgerParser.parseAmounts("消费 23.50 元")
        assertThat(entries).hasSize(1)
        assertThat(entries.single().amount).isEqualTo(23.50)
        assertThat(entries.single().type).isEqualTo(AmountType.EXPENSE)
    }

    @Test
    fun `parses expense with yen sign`() {
        val entries = LedgerParser.parseAmounts("支出 ¥12")
        assertThat(entries.single().amount).isEqualTo(12.0)
        assertThat(entries.single().type).isEqualTo(AmountType.EXPENSE)
    }

    @Test
    fun `parses income`() {
        val entries = LedgerParser.parseAmounts("收入 ¥100")
        assertThat(entries.single().amount).isEqualTo(100.0)
        assertThat(entries.single().type).isEqualTo(AmountType.INCOME)
    }

    @Test
    fun `parses bare yen amount`() {
        val entries = LedgerParser.parseAmounts("一共 ¥9.9")
        assertThat(entries.single().amount).isEqualTo(9.9)
        assertThat(entries.single().type).isEqualTo(AmountType.UNKNOWN)
    }

    @Test
    fun `parses decimal with comma`() {
        val entries = LedgerParser.parseAmounts("共消费1,234.56元")
        assertThat(entries.single().amount).isEqualTo(1234.56)
        assertThat(entries.single().type).isEqualTo(AmountType.EXPENSE)
    }

    @Test
    fun `does not double count overlapping patterns`() {
        // 「支出 ¥10」同时命中 EXPENSE 与 BARE，只保留一条。
        val entries = LedgerParser.parseAmounts("支出 ¥10")
        assertThat(entries).hasSize(1)
        assertThat(entries.single().type).isEqualTo(AmountType.EXPENSE)
    }

    @Test
    fun `returns empty for text without amounts`() {
        assertThat(LedgerParser.parseAmounts("今天天气不错")).isEmpty()
        assertThat(LedgerParser.parseAmounts("")).isEmpty()
    }

    @Test
    fun `skips invalid amounts`() {
        // 0 与负数不解析；字母数字串不是金额。
        val entries = LedgerParser.parseAmounts("收入 0 元，退款 abc")
        assertThat(entries).isEmpty()
    }

    @Test
    fun `respects limit`() {
        val text = (1..60).joinToString(" ") { "支出 $it 元" }
        assertThat(LedgerParser.parseAmounts(text, limit = 5)).hasSize(5)
    }

    @Test
    fun `multiple entries keep document order`() {
        val entries = LedgerParser.parseAmounts("早餐支出 12 元，收入 ¥300，晚餐 ¥45.5")
        assertThat(entries.map { it.type })
            .containsExactly(AmountType.EXPENSE, AmountType.INCOME, AmountType.UNKNOWN)
        assertThat(entries.map { it.amount }).containsExactly(12.0, 300.0, 45.5)
    }
}
