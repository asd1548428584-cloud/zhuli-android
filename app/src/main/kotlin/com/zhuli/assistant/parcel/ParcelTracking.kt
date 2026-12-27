package com.zhuli.assistant.parcel

import com.zhuli.assistant.core.model.parcel.ParcelCarrier
import com.zhuli.assistant.core.model.parcel.ParcelTrackingEvent

/**
 * P3-1：快递轨迹的可插拔接口与明确的能力边界。
 *
 * 事实边界：
 * - 本地只做「运单号识别 + 跨渠道归并」，**不是**物流轨迹；
 * - 真实轨迹需要官方/第三方物流数据接口（服务商 API Key，外部条件，当前未接入）；
 * - 因此生产默认使用 [UnavailableParcelTrackingProvider]，明确返回 `TRACKING_NOT_CONNECTED`，
 *   不编造状态、不把“已采集”当物流进度；
 * - [MockParcelTrackingProvider] 仅供开发演示，固定 3 条示例轨迹且 `isDemoData=true`，
 *   调用方/UI 必须显示“演示数据”；只有在显式选择 `MOCK_DEMO` 模式时才会被路由到。
 */
sealed interface ParcelTrackingLookup {
    data class Available(
        val providerId: String,
        val isDemoData: Boolean,
        val events: List<ParcelTrackingEvent>,
    ) : ParcelTrackingLookup

    data class Unavailable(val code: String) : ParcelTrackingLookup
}

interface ParcelTrackingProvider {
    val id: String
    val isDemoData: Boolean

    suspend fun query(carrier: ParcelCarrier, trackingNumber: String): ParcelTrackingLookup
}

/** 生产默认：未接入真实物流服务，明确不可用（不返回任何事件）。 */
object UnavailableParcelTrackingProvider : ParcelTrackingProvider {
    override val id: String = "NONE"
    override val isDemoData: Boolean = false

    override suspend fun query(carrier: ParcelCarrier, trackingNumber: String): ParcelTrackingLookup =
        ParcelTrackingLookup.Unavailable(CODE_NOT_CONNECTED)

    const val CODE_NOT_CONNECTED: String = "TRACKING_NOT_CONNECTED"
}

/**
 * 仅供演示的 Mock 轨迹：固定文案、不访问网络、不依赖真实单号；`isDemoData=true` 强制标注。
 * 不承诺任何真实物流状态。
 */
object MockParcelTrackingProvider : ParcelTrackingProvider {
    override val id: String = MODE_DEMO
    override val isDemoData: Boolean = true

    override suspend fun query(carrier: ParcelCarrier, trackingNumber: String): ParcelTrackingLookup {
        val now = System.currentTimeMillis()
        return ParcelTrackingLookup.Available(
            providerId = id,
            isDemoData = true,
            events = listOf(
                ParcelTrackingEvent(status = "演示：已揽收", description = "Mock 轨迹，非真实物流", occurredAt = now - 2 * 86_400_000L),
                ParcelTrackingEvent(status = "演示：运输中", description = "Mock 轨迹，非真实物流", occurredAt = now - 86_400_000L),
                ParcelTrackingEvent(status = "演示：已签收", description = "Mock 轨迹，非真实物流", occurredAt = now),
            ),
        )
    }

    const val MODE_DEMO: String = "MOCK_DEMO"
}

/** 按模式选择 Provider：默认（null/未知值）永远是不可用的生产实现，只有显式 MOCK_DEMO 才给演示数据。 */
object ParcelTrackingRouter {
    fun providerFor(mode: String?): ParcelTrackingProvider = when (mode?.trim()?.uppercase()) {
        MockParcelTrackingProvider.MODE_DEMO -> MockParcelTrackingProvider
        else -> UnavailableParcelTrackingProvider
    }

    /** UI 文案：始终先说明只是运单识别，再说明轨迹能力状态，避免被误解为真实物流轨迹。 */
    fun boundaryText(provider: ParcelTrackingProvider = UnavailableParcelTrackingProvider): String =
        if (provider is MockParcelTrackingProvider) {
            "仅运单号识别与本地来源归并（非物流轨迹）；当前轨迹来源：演示 Mock 数据（非真实物流状态）。"
        } else {
            "仅运单号识别与本地来源归并（非物流轨迹）；轨迹查询：未接入（不显示虚构物流状态）。"
        }
}

/** 薄服务：对外只暴露“按当前路由查询 + 边界文案”，不持有安卓上下文。 */
class ParcelTrackingService(
    private val provider: ParcelTrackingProvider = UnavailableParcelTrackingProvider,
) {
    suspend fun lookup(carrier: ParcelCarrier, trackingNumber: String): ParcelTrackingLookup {
        if (trackingNumber.isBlank()) return ParcelTrackingLookup.Unavailable("INVALID_TRACKING_NUMBER")
        return runCatching { provider.query(carrier, trackingNumber) }
            .getOrElse { ParcelTrackingLookup.Unavailable("TRACKING_LOOKUP_FAILED") }
    }

    fun boundaryText(): String = ParcelTrackingRouter.boundaryText(provider)
}
