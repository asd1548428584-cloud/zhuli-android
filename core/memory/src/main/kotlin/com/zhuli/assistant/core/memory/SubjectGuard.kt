package com.zhuli.assistant.core.memory

/**
 * 主体归属守卫（§7.4 防错规则 1：“我哥哥是律师”不得记为“用户是律师”）。
 *
 * 纯文本规则：检测「我 + 关系称谓 + 是/叫/在…」句式，当候选把事实主体记为用户本人时
 * 拒绝并提示把主体改到关系称谓所指的人。模型输出错误的主体时由本守卫兜底。
 */
object SubjectGuard {

    enum class SubjectStatus {
        /** 主体归属没问题。 */
        OK,

        /** 原文中的事实主体是“我+关系称谓”所指的他人，不能记为用户本人。 */
        SUBJECT_IS_OTHER_PERSON,

        /** 主体存在歧义，建议用户确认。 */
        NEEDS_USER_CONFIRM,
    }

    data class Verdict(
        val status: SubjectStatus,
        val detectedSubjectName: String?,
        val message: String,
    )

    /** “我+关系称谓”句式。 */
    private val OTHER_RELATION = Regex(
        "我(?:哥哥|姐姐|弟弟|妹妹|爸爸|妈妈|父亲|母亲|爷爷|奶奶|外公|外婆|叔叔|阿姨|舅舅|姑姑|堂哥|堂姐|表哥|表姐|朋友|同事|同学|室友|邻居|领导|老板|上司|老师|导师|客户|搭档|合作伙伴)",
    )

    /** 关系称谓后接的职业/属性断言动词。 */
    private val CLAIM_VERB = Regex("(?:是|叫|在|就职于|工作于|任职于|担任|家住)")

    /** 用户本人属性类谓词：命中时若原文主体是他人，必须改主体。 */
    val USER_ATTRIBUTE_PREDICATES = setOf(
        "职业", "工作", "职位", "公司", "单位", "住址", "地址", "家乡", "生日",
        "年龄", "姓名", "名字", "性别", "电话", "手机", "邮箱", "学历", "毕业院校",
        "婚姻状况", "国籍", "民族",
    )

    /**
     * 校验候选主体与原始文本是否一致。
     *
     * @param subjectName 候选声明的主体名；null/空 视为“用户本人”。
     * @param predicate 谓词（职业/属性类才触发他人主体检查）。
     * @param value 事实值。
     * @param originalText 原始来源文本；null 时不做文本检查。
     */
    fun validate(
        subjectName: String?,
        predicate: String,
        value: String,
        originalText: String?,
    ): Verdict {
        val effective = subjectName?.takeIf { it.isNotBlank() } ?: MEMORY_USER_SUBJECT
        if (effective != MEMORY_USER_SUBJECT) {
            // 主体明确是他人：属于该人物的记忆是合法的，不属于错归。
            return Verdict(SubjectStatus.OK, null, "")
        }
        val text = originalText ?: return Verdict(SubjectStatus.OK, null, "")
        val match = OTHER_RELATION.find(text) ?: return Verdict(SubjectStatus.OK, null, "")
        val afterRelation = text.substring(match.range.last + 1)
        val claimsAboutOther =
            CLAIM_VERB.containsMatchIn(afterRelation) || predicate in USER_ATTRIBUTE_PREDICATES
        if (!claimsAboutOther) {
            return Verdict(SubjectStatus.OK, null, "")
        }
        return Verdict(
            status = SubjectStatus.SUBJECT_IS_OTHER_PERSON,
            detectedSubjectName = match.value,
            message = "原文中的「${match.value}」才是事实主体，不能记为${MEMORY_USER_SUBJECT}本人",
        )
    }

    /** 从原文中检测“我+关系称谓”所指的他人主体名（供 UI 提示改主体）。 */
    fun detectOtherSubject(originalText: String?): String? =
        originalText?.let { OTHER_RELATION.find(it)?.value }
}
