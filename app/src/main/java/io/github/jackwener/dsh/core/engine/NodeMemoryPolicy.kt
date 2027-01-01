package io.github.jackwener.dsh.core.engine

/**
 * Old-space heap budget for the embedded Node engine (`--max-old-space-size`).
 *
 * The fixed 768 MB cap was fine on flagships and fatal on 3–4 GB / low-RAM phones: libnode itself is
 * ~80 MB, and sharp / Office extraction / a long session all allocate native memory *outside* the V8
 * heap, so Android's low-memory killer ended the `:engine` process mid-conversation. Three tiers keep
 * small phones alive; a manual override (or an explicit `--max-old-space-size` in 引擎启动参数) wins.
 */
object NodeMemoryPolicy {
    val ALLOWED_MB = listOf(384, 512, 768)
    const val DEFAULT_AUTO_MB = 512

    fun autoMb(totalMemBytes: Long, lowRamDevice: Boolean): Int = when {
        lowRamDevice -> 384
        totalMemBytes <= 0L -> DEFAULT_AUTO_MB // unknown hardware: middle tier, never guess small blindly or large
        totalMemBytes <= 4L * 1024L * 1024L * 1024L -> 384
        totalMemBytes < 8L * 1024L * 1024L * 1024L -> 512
        else -> 768
    }

    fun resolveMb(totalMemBytes: Long, lowRamDevice: Boolean, overrideMb: Int?): Int =
        overrideMb?.takeIf { it in ALLOWED_MB } ?: autoMb(totalMemBytes, lowRamDevice)

    /**
     * Heap size that actually lands in Node argv: 引擎启动参数 is merged *after* our base option
     * (EngineRuntimeEnv.mergeNodeOptions), so a user's explicit `--max-old-space-size` overrides it.
     */
    fun effectiveMb(extraOptions: String, baseMb: Int): Int {
        var found: Int? = null
        for (token in extraOptions.split(' ', '\t', '\n')) {
            val m = Regex("^--max-old-space-size=(\\d+)$").find(token.trim()) ?: continue
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 128..4096) found = v
        }
        return found ?: baseMb
    }
}
