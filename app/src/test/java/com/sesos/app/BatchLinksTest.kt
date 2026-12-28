package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Test

class BatchLinksTest {
    private val pick: (String) -> String? = { it.trim().takeIf { s -> s.startsWith("https://") } }

    @Test fun parsesAndDropsRepeats() {
        assertEquals(listOf("https://a", "https://b"), BatchLinks.parse("https://a\nx\nhttps://b\nhttps://a", pick))
    }

    @Test fun onlyNewLinks() {
        assertEquals(listOf("b"), BatchLinks.fresh(listOf("a", "b"), setOf("a")))
    }
}
