package com.nuvio.app.features.search

import kotlin.test.Test
import kotlin.test.assertEquals

class SearchHistoryRepositoryTest {
    @Test
    fun `applySearchHistoryEntry moves existing query to front`() {
        val updated = applySearchHistoryEntry(
            current = listOf("batman", "dune", "silo"),
            query = "dune",
            limit = 10,
        )

        assertEquals(listOf("dune", "batman", "silo"), updated)
    }

    @Test
    fun `applySearchHistoryEntry respects max size`() {
        val updated = applySearchHistoryEntry(
            current = listOf("alpha", "beta", "gamma"),
            query = "delta",
            limit = 3,
        )

        assertEquals(listOf("delta", "alpha", "beta"), updated)
    }
    @Test
    fun `single character queries are intentionally not stored`() {
        assertEquals(listOf("dune"), applySearchHistoryEntry(listOf("dune"), "d", 3))
    }
}
