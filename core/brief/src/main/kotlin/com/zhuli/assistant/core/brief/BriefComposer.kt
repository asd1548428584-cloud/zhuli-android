package com.zhuli.assistant.core.brief

/**
 * 确定性简报排版器。不调用模型、不臆造数字：所有内容都来自 BriefDraft 的本地统计。
 * 输出为纯文本（可放通知/工作台/剪贴板），每个 item 的 sourceRefs 单独列在末尾。
 */
object BriefComposer {
    const val MAX_CHARS: Int = 6000

    fun compose(draft: BriefDraft): String {
        val header = when (draft.kind) {
            BriefKind.DAILY -> "zhuli 今日简报"
            BriefKind.WEEKLY -> "zhuli 每周回顾"
        }
        val out = StringBuilder()
        out.append(header).append(" · ").append(draft.periodLabel).append('\n')
        val nonEmptySections = draft.sections.filter { it.items.isNotEmpty() }
        if (nonEmptySections.isEmpty()) {
            out.append("这段时间没有可汇总的数据。\n")
            return clip(out.toString())
        }
        for (section in nonEmptySections) {
            out.append('\n').append("【").append(section.title).append("】\n")
            section.items.forEach { item ->
                out.append("· ").append(item.title)
                if (item.detail.isNotBlank()) out.append("：").append(item.detail)
                if (item.count > 1) out.append("（").append(item.count).append(" 条）")
                out.append('\n')
                if (item.sourceRefs.isNotEmpty()) {
                    out.append("  来源：").append(item.sourceRefs.take(3).joinToString("、")).append('\n')
                }
            }
        }
        out.append('\n').append("以上数字来自本地数据库统计；空数据不会生成推测。")
        return clip(out.toString())
    }

    private fun clip(text: String): String =
        if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS - 2) + "…"
}
