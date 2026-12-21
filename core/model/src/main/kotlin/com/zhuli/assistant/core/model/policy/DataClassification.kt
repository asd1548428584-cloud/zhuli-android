package com.zhuli.assistant.core.model.policy

/**
 * 数据分级（V1.4 §6.3）。模型/UI 只能引用这里的分级，不得各自发明字符串等级。
 */
enum class DataClass {
    /** 公开信息或合成测试样本。 */
    D0_PUBLIC,

    /** 用户主动提供的非敏感业务内容。 */
    D1_NORMAL_PERSONAL,

    /** 能指向用户生活、工作和身份的信息。 */
    D2_SENSITIVE_PERSONAL,

    /** 密码、验证码、API Key、Token、Cookie、私钥、完整卡号/证件号：永不出网进模型上下文。 */
    D3_HARD_REDLINE,
}

/** 本地策略计算的风险等级（V1.4 §8.3）。 */
enum class RiskLevel {
    /** 只读、无副作用。 */
    R0,

    /** 低风险、可撤销的内部操作。 */
    R1,

    /** 影响他人/外部系统或用户日程，需逐次确认。 */
    R2,

    /** 财产、不可逆、身份/安全类；1.0 默认不提供执行能力。 */
    R3,
}
