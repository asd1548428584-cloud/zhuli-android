package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** CourierParser 取件码解析单测（纯函数）。 */
class CourierParserTest {

    @Test
    fun `parses pickup code after keyword`() {
        val codes = CourierParser.parsePickupCodes("凭取件码 1234 到丰巢取件")
        assertThat(codes.map { it.code }).containsExactly("1234")
    }

    @Test
    fun `parses pickup code with colon`() {
        val codes = CourierParser.parsePickupCodes("取件码：A1-2-3")
        assertThat(codes.map { it.code }).containsExactly("A1-2-3")
    }

    @Test
    fun `parses code without space`() {
        val codes = CourierParser.parsePickupCodes("请使用取件码8899")
        assertThat(codes.map { it.code }).containsExactly("8899")
    }

    @Test
    fun `parses alternative pickup keywords`() {
        val codes = CourierParser.parsePickupCodes("取货码 5566")
        assertThat(codes.map { it.code }).containsExactly("5566")
    }

    @Test
    fun `parses courier station code`() {
        val codes = CourierParser.parsePickupCodes("菜鸟驿站凭 8899 号取件")
        assertThat(codes.map { it.code }).containsExactly("8899")
    }

    @Test
    fun `deduplicates repeated codes`() {
        val codes = CourierParser.parsePickupCodes("取件码 1234 短信。取件码 1234 再次发送")
        assertThat(codes).hasSize(1)
    }

    @Test
    fun `keeps multiple distinct codes in order`() {
        val codes = CourierParser.parsePickupCodes("取件码 1111；取件码 2222；取件码 3333")
        assertThat(codes.map { it.code }).containsExactly("1111", "2222", "3333")
    }

    @Test
    fun `respects limit`() {
        val text = (1..30).joinToString(" ") { "取件码 ${1000 + it}" }
        val codes = CourierParser.parsePickupCodes(text, limit = 3)
        assertThat(codes).hasSize(3)
    }

    @Test
    fun `returns empty when no code present`() {
        assertThat(CourierParser.parsePickupCodes("今天天气不错")).isEmpty()
        assertThat(CourierParser.parsePickupCodes("")).isEmpty()
    }

    @Test
    fun `station code carries source description`() {
        val codes = CourierParser.parsePickupCodes("菜鸟驿站 8899")
        assertThat(codes).hasSize(1)
        assertThat(codes.single().source).isEqualTo("快递柜/驿站")
    }
}
