package com.zhuli.assistant.platform.capture

/**
 * 采集层进程内去重（V1.4 §6.2：同一通知更新相同内容去重；主去重由 sink 负责）。
 *
 * 仅做本进程内存级 LRU：同一 sourceKey + 内容哈希在短时间内重复出现直接丢弃，
 * 防止回调风暴；跨进程/跨重启的权威去重由 sink 的 sourceKey + contentHash 完成。
 * 纯逻辑实现，可在 JVM 单测验证。
 */
object CaptureDeduplicator {

    /** 默认缓存条目数（通知更新风暴的短期去重规模）。 */
    const val DEFAULT_CAPACITY = 512

    private val lock = Any()

    @Volatile
    private var mapRef: LinkedHashMap<String, Long>? = null

    /**
     * 记录 key；首次出现返回 true，重复出现返回 false。
     * 超过容量时淘汰最久未使用的条目。
     */
    fun remember(key: String, capacity: Int = DEFAULT_CAPACITY): Boolean {
        if (key.isEmpty()) return true
        val capacity = capacity.coerceAtLeast(1)
        synchronized(lock) {
            val map = mapRef
            if (map == null) {
                val fresh = LinkedHashMap<String, Long>(capacity, 0.75f, true)
                fresh[key] = System.currentTimeMillis()
                mapRef = fresh
                return true
            }
            if (map.containsKey(key)) return false
            map[key] = System.currentTimeMillis()
            if (map.size > capacity) {
                val eldest = map.keys.iterator().next()
                map.remove(eldest)
            }
            return true
        }
    }

    /** 当前缓存条目数（诊断用）。 */
    fun size(): Int = synchronized(lock) { mapRef?.size ?: 0 }

    /** 仅供单元测试重置。 */
    fun reset() = synchronized(lock) { mapRef = null }
}
