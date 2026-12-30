package com.nikonlink.app.camera.liveview.video

/** Immutable, explicitly supplied sidecar. Never derive a mode from the incoming video. */
internal class LxPlan88(
    val binding: LxBinding,
    generations: List<Pair<Long, LxMode>>
) {
    private val entries = generations.toList()
    init {
        require(entries.size in 1..256) { "离线监看须预先提供 1–256 个档位" }
        require(entries.first().first == binding.initialGeneration) { "首代不匹配" }
        require(entries.all { it.first in 1L..0xffffffffL } &&
            entries.zipWithNext().all { (a, b) -> a.first < b.first }) { "代次重复或乱序" }
    }
    val first get() = entries.first().second
    val maxAu = entries.maxOf { it.second.maxAu }

    // Fail before claiming any input if an explicitly requested mode is unavailable.
    fun preflight(probe: (Long, LxMode) -> Unit) {
        val seen = mutableSetOf<LxMode>()
        for ((generation, mode) in entries) if (seen.add(mode)) probe(generation, mode)
    }

    fun cursor() = Cursor()
    inner class Cursor {
        private var next = 0
        fun advance(generation: Long): LxMode {
            val expected = entries.getOrNull(next)
            require(expected != null && generation == expected.first) { "未绑定或跳过监看代次 g=$generation" }
            next++
            return expected.second
        }
        fun end() = require(next == entries.size) { "离线输入未覆盖所有绑定代次" }
    }
}
