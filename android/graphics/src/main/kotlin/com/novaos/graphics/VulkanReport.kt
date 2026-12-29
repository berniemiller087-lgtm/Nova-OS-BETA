package com.novaos.graphics

data class VulkanInfo(val values: Map<String, String>, val extensions: List<String>, val text: String) {
    val device: String get() = values["device"] ?: "niedostępny"
    val api: String get() = values["api"] ?: "brak"
}

object VulkanReport {
    val info: VulkanInfo by lazy {
        parse(
            try {
                System.loadLibrary("nova_graphics")
                nativeReport()
            } catch (error: UnsatisfiedLinkError) {
                "error=${error.message}"
            },
        )
    }

    internal fun parse(text: String): VulkanInfo {
        val pairs = text.lineSequence().filter { '=' in it }.map { it.substringBefore('=') to it.substringAfter('=') }.toList()
        return VulkanInfo(
            values = pairs.filter { it.first != "ext" }.toMap(),
            extensions = pairs.filter { it.first == "ext" }.map { it.second }.sorted(),
            text = text,
        )
    }

    private external fun nativeReport(): String
}
