package com.zhuli.assistant.core.model.inbox

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InboxCanonicalKeyTest {
    @Test
    fun calendarEventGroupsReschedulesByEventId() {
        val first = InboxCanonicalKey.of(
            sourceType = "CALENDAR",
            sourceRef = "calendar",
            sourceKey = "calendar:42:1000",
            title = "周会",
            contentText = "周会",
            originPackage = null,
            metadataJson = "allDay=false;calendarId=1",
        )
        val moved = InboxCanonicalKey.of(
            sourceType = "CALENDAR",
            sourceRef = "calendar",
            sourceKey = "calendar:42:2000",
            title = "周会",
            contentText = "周会",
            originPackage = null,
            metadataJson = "allDay=false;calendarId=1",
        )
        assertThat(first).isEqualTo("calendar:event:42")
        assertThat(moved).isEqualTo(first)
    }

    @Test
    fun sameTrackingNumberMergesSmsAndNotification() {
        val sms = InboxCanonicalKey.of(
            sourceType = "SMS",
            sourceRef = null,
            sourceKey = "sms:abc",
            title = null,
            contentText = "【顺丰】您的快件 SF1234567890123 已到驿站，请及时取件。",
            originPackage = "com.android.mms",
            metadataJson = null,
        )
        val notification = InboxCanonicalKey.of(
            sourceType = "NOTIFICATION",
            sourceRef = null,
            sourceKey = "notif:abc",
            title = "快递签收",
            contentText = "顺丰速运 SF 1234567890123 已签收",
            originPackage = "com.sf.express",
            metadataJson = "notificationKey=0|com.sf.express|1",
        )
        assertThat(sms).isEqualTo("parcel:SF:SF1234567890123")
        assertThat(notification).isEqualTo(sms)
    }

    @Test
    fun pickupCodeMergesAcrossChannels() {
        val sms = InboxCanonicalKey.of(
            sourceType = "SMS",
            sourceRef = null,
            sourceKey = "sms:pickup",
            title = null,
            contentText = "菜鸟驿站取件码 8-2-1234，请到东门自提。",
            originPackage = "com.android.mms",
            metadataJson = null,
        )
        val notification = InboxCanonicalKey.of(
            sourceType = "NOTIFICATION",
            sourceRef = null,
            sourceKey = "notif:pickup",
            title = "取件通知",
            contentText = "凭 8-2-1234 取件，丰巢柜已开。",
            originPackage = "com.ant.pickup",
            metadataJson = null,
        )
        assertThat(sms).isEqualTo("pickup:8-2-1234")
        assertThat(notification).isEqualTo(sms)
    }

    @Test
    fun reminderUsesReminderIdFromMetadataOrType() {
        assertThat(
            InboxCanonicalKey.of(
                sourceType = "NOTIFICATION",
                sourceRef = null,
                sourceKey = "notif:reminder",
                title = "提醒",
                contentText = "下午三点复盘",
                originPackage = null,
                metadataJson = "reminderId=rem-abc;source=local",
            ),
        ).isEqualTo("reminder:rem-abc")
        assertThat(
            InboxCanonicalKey.of(
                sourceType = "REMINDER",
                sourceRef = null,
                sourceKey = "reminder:rem-xyz:trigger",
                title = "提醒",
                contentText = "明天交报告",
                originPackage = null,
                metadataJson = null,
            ),
        ).isEqualTo("reminder:rem-xyz")
    }

    @Test
    fun genericFallbackIsContentBasedWithinTypeAndDoesNotMergeAcrossTypes() {
        val longText = "这是一条普通的长文本来源，用于测试摘要归并行为。"
        val smsA = InboxCanonicalKey.of("SMS", null, "sms:a", null, longText, null, null)
        val smsB = InboxCanonicalKey.of("SMS", null, "sms:b", null, "  这是一条普通的长文本来源，用于测试摘要归并行为。 ", null, null)
        val notif = InboxCanonicalKey.of("NOTIFICATION", null, "notif:a", null, longText, null, null)
        assertThat(smsA).isEqualTo(smsB)
        assertThat(smsA).startsWith("raw:SMS:")
        assertThat(notif).startsWith("raw:NOTIFICATION:")
        assertThat(notif).isNotEqualTo(smsA)
    }

    @Test
    fun shortGenericTextStillSeparatesBySourceKey() {
        val a = InboxCanonicalKey.of("SMS", null, "sms:a", null, "收到", null, null)
        val b = InboxCanonicalKey.of("SMS", null, "sms:b", null, "收到", null, null)
        assertThat(a).startsWith("raw:SMS:")
        assertThat(b).startsWith("raw:SMS:")
        assertThat(a).isNotEqualTo(b)
    }
}
