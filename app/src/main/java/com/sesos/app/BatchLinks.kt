package com.sesos.app

object BatchLinks {
    fun parse(text: String, extract: (String) -> String? = UrlUtils::extract): List<String> =
        text.lineSequence().mapNotNull { extract(it) }.distinct().take(500).toList()

    fun fresh(current: List<String>, seen: Set<String>): List<String> = current.filter { it !in seen }
}
