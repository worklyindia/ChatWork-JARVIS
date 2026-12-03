package com.worklyindia.aivoice

private const val QWEN_RUNTIME_HEADROOM_BYTES = 1024L * 1024L * 1024L

/**
 * Conservative RAM admission budget for a file-backed GGUF model.
 * This is a guardrail, not a guarantee that inference will fit on every device.
 */
internal fun requiredQwenAvailableRam(modelSizeBytes: Long, configuredMinimumBytes: Long): Long {
    require(modelSizeBytes >= 0L) { "Model size cannot be negative." }
    require(configuredMinimumBytes >= 0L) { "Configured RAM minimum cannot be negative." }
    val sizeWithHeadroom = if (modelSizeBytes > Long.MAX_VALUE - QWEN_RUNTIME_HEADROOM_BYTES) {
        Long.MAX_VALUE
    } else {
        modelSizeBytes + QWEN_RUNTIME_HEADROOM_BYTES
    }
    return maxOf(configuredMinimumBytes, sizeWithHeadroom)
}
