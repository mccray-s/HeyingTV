package com.mccray.heyingtv

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyPaginationTest {
    @Test fun duplicateRequestAndFailureKeepVisibleItemsAndRetryOriginalOffset() = runBlocking {
        val ledger = PageLedger()
        val scope = PageScope(11, "film")
        ledger.reset(scope)
        val initial = checkNotNull(ledger.begin(scope))
        val first = nextVisiblePage(emptyList(), initial.cursor) { EmbyPage(listOf(item("first")), true, consumed = 36) }
        assertTrue(ledger.commit(initial, first))
        val append = checkNotNull(ledger.begin(scope))
        assertNull(ledger.begin(scope))
        val requested = mutableListOf<Int>()
        val failure = runCatching {
            nextVisiblePage(first.items, append.cursor) { start ->
                requested.add(start)
                if (start == 36) EmbyPage(emptyList(), true, consumed = 36, rawIds = listOf("not-video"))
                else throw IOException("test failure")
            }
        }
        assertTrue(failure.isFailure)
        assertTrue(ledger.fail(append))
        assertEquals(listOf("first"), first.items.map { it.id })
        val retry = checkNotNull(ledger.begin(scope))
        val result = nextVisiblePage(first.items, retry.cursor) { start ->
            requested.add(start)
            if (start == 36) EmbyPage(emptyList(), true, consumed = 36, rawIds = listOf("not-video"))
            else EmbyPage(listOf(item("second")), false)
        }
        assertTrue(ledger.commit(retry, result))
        assertEquals(listOf(36, 72, 36, 72), requested)
        assertEquals(listOf("first", "second"), result.items.map { it.id })
    }

    @Test fun repeatedRawMediaStillEndsEvenIfEveryRowIsFiltered() = runBlocking {
        val requests = mutableListOf<Int>()
        val result = nextVisiblePage(emptyList(), PageCursor()) { start ->
            requests.add(start)
            EmbyPage(emptyList(), hasMore = true, consumed = 3, rawIds = listOf("audio-a", "audio-b", "audio-c"))
        }
        assertEquals(listOf(0, 3), requests)
        assertTrue(result.items.isEmpty())
        assertFalse(result.hasMore)
    }

    @Test fun slowSearchAndSeasonResponsesCannotCommitAfterReplacement() = runBlocking {
        for ((oldFilter, newFilter) in listOf("early search" to "new search", "season-1" to "season-2")) {
            val ledger = PageLedger()
            val oldScope = PageScope(5, oldFilter)
            val newScope = PageScope(5, newFilter)
            ledger.reset(oldScope)
            val old = checkNotNull(ledger.begin(oldScope))
            ledger.reset(newScope)
            val newer = checkNotNull(ledger.begin(newScope))
            val oldResult = nextVisiblePage(emptyList(), old.cursor) { EmbyPage(listOf(item("stale")), false) }
            assertFalse(ledger.commit(old, oldResult))
            assertFalse(ledger.fail(old))
            val requested = mutableListOf<Int>()
            val newResult = nextVisiblePage(emptyList(), newer.cursor) { index ->
                requested.add(index)
                EmbyPage(listOf(item("current")), false)
            }
            assertTrue(ledger.commit(newer, newResult))
            assertEquals(listOf(0), requested)
            assertEquals(listOf("current"), newResult.items.map { it.id })
        }
    }

    @Test fun rangeSwitchStartsAtTheTargetOffsetAndCannotAppendIntoTheNextRange() = runBlocking {
        val scope = PageScope(7, "season")
        val ledger = PageLedger()
        ledger.reset(scope)
        val initial = checkNotNull(ledger.begin(scope))
        ledger.reset(scope, start = 150)
        val jump = checkNotNull(ledger.begin(scope))
        val starts = mutableListOf<Int>()
        val result = nextVisiblePage(emptyList(), jump.cursor, endExclusive = 180) { start ->
            starts.add(start)
            if (start == 150) EmbyPage(emptyList(), hasMore = true, consumed = 10)
            else EmbyPage(listOf(item("161")), hasMore = true, consumed = 20)
        }
        assertEquals(listOf(150, 160), starts)
        assertEquals(listOf("161"), result.items.map { it.id })
        assertFalse(result.hasMore)
        assertFalse(ledger.commit(initial, result))
        assertTrue(ledger.commit(jump, result))
    }

    private fun item(id: String) = EmbyItem(id, id, 0)
}
