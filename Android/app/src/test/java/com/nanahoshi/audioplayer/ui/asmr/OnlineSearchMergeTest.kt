package com.nanahoshi.audioplayer.ui.asmr

import com.nanahoshi.audioplayer.asmr.AsmrCatalogItem
import com.nanahoshi.audioplayer.asmr.AsmrPage
import com.nanahoshi.audioplayer.asmr.CatalogLookup
import com.nanahoshi.audioplayer.dlsite.DlsiteHit
import com.nanahoshi.audioplayer.dlsite.DlsitePage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class OnlineSearchMergeTest {
    private fun asmrItem(sourceId: String, title: String = "ASMR:$sourceId") = AsmrCatalogItem(
        id = sourceId.filter { it.isDigit() }.toLongOrNull() ?: 1L,
        sourceId = sourceId,
        title = title,
        circle = "circle",
        vas = listOf("va"),
        tags = listOf("tag"),
        release = "2025-01-01",
        coverUrl = "https://asmr.example/$sourceId.jpg",
    )

    private fun dlsiteItem(workno: String, title: String = "DL:$workno") = DlsiteHit(
        workno = workno,
        title = title,
        circle = "circle",
        coverUrl = "https://dl.example/$workno.jpg",
    )

    @Test
    fun mergeSearchHitsPreservesBaselineAndAsmrPrecedence() {
        val baseline = listOf(
            OnlineHit("RJ000100", "Base100", "c", emptyList(), emptyList(), "", null, fromAsmr = true),
            OnlineHit("RJ000200", "BaseDL200", "c", emptyList(), emptyList(), "", null, fromAsmr = false),
        )
        val merged = mergeSearchHits(
            baseline = baseline,
            asmrHits = listOf(
                asmrItem("RJ200", "ASMR200"),
                asmrItem("RJ300", "ASMR300"),
            ),
            dlsiteHits = listOf(
                dlsiteItem("RJ000100", "DL100"),
                dlsiteItem("RJ000300", "DL300"),
                dlsiteItem("RJ000400", "DL400"),
            ),
        )
        assertEquals(listOf("Base100", "ASMR200", "ASMR300", "DL400"), merged.map { it.title })
        assertEquals(listOf(true, true, true, false), merged.map { it.fromAsmr })
    }

    @Test
    fun provisionalDlsiteThenFinalAsmrMergeDeduplicatesWithoutAdvancingPagingEarly() = runBlocking {
        val asmrGate = CompletableDeferred<AsmrPage>()
        val asmrPaging = SourcePaging()
        val dlsitePaging = SourcePaging()
        val baseline = listOf(
            OnlineHit("RJ000100", "Prev100", "c", emptyList(), emptyList(), "", null, fromAsmr = true),
        )
        val provisionalSnapshots = mutableListOf<List<OnlineHit>>()
        val pagingDuringProvisional = mutableListOf<Pair<Int, Int>>()

        val task = async {
            runSearchPage(
                baseline = baseline,
                asmrPaging = asmrPaging,
                dlsitePaging = dlsitePaging,
                reset = false,
                skipDlsite = false,
                fetchAsmr = { asmrGate.await() },
                fetchDlsite = {
                    DlsitePage(
                        works = listOf(dlsiteItem("RJ000200", "DL200"), dlsiteItem("RJ000300", "DL300")),
                        total = 40,
                        fetched = 20,
                    )
                },
                lookupCatalog = { CatalogLookup.Missing },
                onProvisional = { provisional ->
                    provisionalSnapshots += provisional
                    pagingDuringProvisional += (asmrPaging.lastPage to dlsitePaging.lastPage)
                },
            )
        }
        repeat(4) { yield() }

        assertEquals(1, provisionalSnapshots.size)
        assertEquals(listOf("Prev100", "DL200", "DL300"), provisionalSnapshots.single().map { it.title })
        assertEquals(listOf(0 to 0), pagingDuringProvisional)

        asmrGate.complete(
            AsmrPage(
                works = listOf(asmrItem("RJ200", "ASMR200"), asmrItem("RJ400", "ASMR400")),
                page = 1,
                total = 40,
            ),
        )
        val outcome = task.await()
        assertEquals(listOf("Prev100", "ASMR200", "ASMR400", "DL300"), outcome.works.map { it.title })
        assertEquals(listOf("RJ000100", "RJ200", "RJ400", "RJ000300").map(::dedupeKey), outcome.works.map { dedupeKey(it.sourceId) })
        assertTrue(outcome.works.first { dedupeKey(it.sourceId) == "RJ200" }.fromAsmr)
        assertTrue(outcome.works.first { dedupeKey(it.sourceId) == "RJ300" }.asmrMissing)
        assertEquals(1, asmrPaging.lastPage)
        assertEquals(1, dlsitePaging.lastPage)
    }

    @Test
    fun pagingOnlyAdvancesForSucceededSourceAndMarkListedSkipsOnAsmrFailure() = runBlocking {
        val asmrPaging = SourcePaging()
        val dlsitePaging = SourcePaging()
        val lookups = mutableListOf<String>()

        val outcome = runSearchPage(
            baseline = emptyList(),
            asmrPaging = asmrPaging,
            dlsitePaging = dlsitePaging,
            reset = true,
            skipDlsite = false,
            fetchAsmr = { throw IOException("asmr down") },
            fetchDlsite = {
                DlsitePage(
                    works = listOf(dlsiteItem("RJ000500", "DL500")),
                    total = 40,
                    fetched = 20,
                )
            },
            lookupCatalog = { id ->
                lookups += id
                CatalogLookup.Missing
            },
            onProvisional = {},
        )

        assertTrue(outcome.asmrResult?.isFailure == true)
        assertTrue(outcome.dlsiteResult?.isSuccess == true)
        assertTrue(lookups.isEmpty())
        assertEquals(0, asmrPaging.lastPage)
        assertTrue(asmrPaging.hasMore)
        assertEquals(1, dlsitePaging.lastPage)
        assertFalse(outcome.works.single().asmrMissing)
    }

    @Test
    fun markListedOnlyChecksNewlyAddedUnresolvedDlsiteRows() = runBlocking {
        val baseline = listOf(
            OnlineHit("RJ000100", "OldUnresolvedDL", "c", emptyList(), emptyList(), "", null, fromAsmr = false, asmrMissing = false),
            OnlineHit("RJ000101", "OldMissingDL", "c", emptyList(), emptyList(), "", null, fromAsmr = false, asmrMissing = true),
            OnlineHit("RJ000102", "OldAsmr", "c", emptyList(), emptyList(), "", null, fromAsmr = true),
        )
        val lookups = mutableListOf<String>()
        val asmrPaging = SourcePaging().apply { succeed(1, true) }
        val dlsitePaging = SourcePaging().apply { succeed(1, true) }

        val outcome = runSearchPage(
            baseline = baseline,
            asmrPaging = asmrPaging,
            dlsitePaging = dlsitePaging,
            reset = false,
            skipDlsite = false,
            fetchAsmr = { AsmrPage(works = listOf(asmrItem("RJ200", "ASMR200")), page = 2, total = 40) },
            fetchDlsite = {
                DlsitePage(
                    works = listOf(
                        dlsiteItem("RJ000100", "OldUnresolvedDL"),
                        dlsiteItem("RJ000200", "DL200"),
                        dlsiteItem("RJ000201", "DL201"),
                    ),
                    total = 40,
                    fetched = 20,
                )
            },
            lookupCatalog = { id ->
                lookups += id
                CatalogLookup.Missing
            },
            onProvisional = {},
        )

        assertEquals(listOf("RJ000201"), lookups)
        assertTrue(outcome.works.first { it.sourceId == "RJ000201" }.asmrMissing)
        assertFalse(outcome.works.first { it.sourceId == "RJ000100" }.asmrMissing)
    }

    @Test
    fun skipAsmrSkipsBothFetchAsmrAndCatalogLookupWithoutMarkingMissing() = runBlocking {
        val asmrPaging = SourcePaging()
        val dlsitePaging = SourcePaging()
        var asmrCalls = 0
        val lookups = mutableListOf<String>()

        val outcome = runSearchPage(
            baseline = emptyList(),
            asmrPaging = asmrPaging,
            dlsitePaging = dlsitePaging,
            reset = true,
            skipDlsite = false,
            skipAsmr = true,
            fetchAsmr = {
                asmrCalls++
                AsmrPage(works = emptyList(), page = 1, total = 0)
            },
            fetchDlsite = {
                DlsitePage(
                    works = listOf(dlsiteItem("RJ000600", "GirlsOnly600")),
                    total = 40,
                    fetched = 20,
                )
            },
            lookupCatalog = { id ->
                lookups += id
                CatalogLookup.Missing
            },
            onProvisional = {},
        )

        assertEquals(0, asmrCalls)
        assertTrue(lookups.isEmpty())
        assertEquals(0, asmrPaging.lastPage)
        assertEquals(1, dlsitePaging.lastPage)
        assertTrue(dlsitePaging.hasMore)
        assertEquals(1, outcome.works.size)
        assertFalse(outcome.works.single().fromAsmr)
        assertFalse(outcome.works.single().asmrMissing)
    }

    @Test
    fun repeatedDlsitePageStopsWithoutDroppingEarlierItems() = runBlocking {
        val dl = SourcePaging()
        val asmr = SourcePaging()
        val page = DlsitePage((1..20).map { dlsiteItem("RJ1000$it") }, total = 80)
        var shown = emptyList<OnlineHit>()
        val calls = mutableListOf<Int>()
        repeat(3) {
            shown = runSearchPage(
                baseline = shown, asmrPaging = asmr, dlsitePaging = dl,
                reset = it == 0, skipDlsite = false, skipAsmr = true,
                fetchAsmr = { error("unexpected source") },
                fetchDlsite = { n -> calls += n; page },
                lookupCatalog = { error("unexpected lookup") }, onProvisional = {},
            ).works
        }
        assertEquals(page.works.map { it.workno }, shown.map { it.sourceId })
        assertEquals(listOf(1, 2), calls)
        assertFalse(dl.hasMore)
    }

    @Test
    fun dlsiteUsesReturnedRangesRatherThanTheRequestedPageSize() {
        val paging = SourcePaging()
        for (page in 1..10) {
            val first = 30 * (page - 1) + 1
            val last = minOf(30 * page, 295)
            val items = (first..last).flatMap { n -> List(3) { dlsiteItem("RJ1000$n") } }
            paging.succeedDlsite(page, DlsitePage(items, 295, firstIndice = first, lastIndice = last))
            assertEquals(page < 10, paging.hasMore)
        }
        paging.reset()
        paging.succeedDlsite(1, DlsitePage(listOf(dlsiteItem("RJ000001")), 2, firstIndice = 1, lastIndice = 1))
        assertTrue(paging.hasMore)
        paging.succeedDlsite(2, DlsitePage(listOf(dlsiteItem("RJ000002")), 2, firstIndice = 2, lastIndice = 2))
        assertFalse(paging.hasMore)
    }

    @Test
    fun dlsiteRejectsInconsistentRangesAndDoesNotTreatFilteringAsARepeatedPage() {
        val paging = SourcePaging()
        val items = (1..20).map { dlsiteItem("RJ0000$it") }
        for ((first, last) in listOf(null to null, 1 to null, null to 40, 0 to 40, 1 to 41, 40 to 1, 21 to 40, 1 to 40)) {
            paging.reset()
            paging.succeedDlsite(1, DlsitePage(items, 40, firstIndice = first, lastIndice = last))
            assertTrue(paging.hasMore)
        }
        paging.reset()
        paging.succeedDlsite(1, DlsitePage(items, 100, firstIndice = 1, lastIndice = 20))
        paging.succeedDlsite(2, DlsitePage(emptyList(), 100, fetched = 20, firstIndice = 81, lastIndice = 100))
        assertTrue(paging.hasMore)
        paging.succeedDlsite(3, DlsitePage(emptyList(), 100, fetched = 0))
        assertFalse(paging.hasMore)
    }

    @Test
    fun dlsiteOverlapWithAsmrAndRetryDoNotSkipOrExhaustTheNextPage() = runBlocking {
        val dl = SourcePaging()
        val asmr = SourcePaging()
        val calls = mutableListOf<Int>()
        var shown = emptyList<OnlineHit>()
        repeat(3) { step ->
            val result = runSearchPage(
                baseline = shown, asmrPaging = asmr, dlsitePaging = dl, reset = step == 0, skipDlsite = false,
                fetchAsmr = { AsmrPage(listOf(asmrItem("RJ000100")), 1, 1) },
                fetchDlsite = { page ->
                    calls += page
                    if (step == 1) throw IOException("fixture")
                    val rows = if (page == 1) listOf(dlsiteItem("RJ100"))
                    else listOf(dlsiteItem("RJ100"), dlsiteItem("RJ101"))
                    DlsitePage(rows, 3, firstIndice = page, lastIndice = if (page == 1) 1 else 3)
                },
                lookupCatalog = { CatalogLookup.Missing }, onProvisional = {},
            )
            shown = result.works
            assertEquals(step < 2, dl.hasMore)
            assertEquals(step == 1, result.dlsiteResult?.isFailure)
        }
        assertEquals(listOf(1, 2, 2), calls)
        assertEquals(listOf("RJ000100", "RJ101"), shown.map { it.sourceId })
    }

    @Test
    fun dlsiteTrustsAdvancingRangesEvenWhenVisibleIdsRepeat() {
        val paging = SourcePaging()
        val rows = listOf(dlsiteItem("RJ000123"))
        paging.succeedDlsite(1, DlsitePage(rows, 3, firstIndice = 1, lastIndice = 1))
        paging.succeedDlsite(2, DlsitePage(rows, 3, firstIndice = 2, lastIndice = 2))
        assertTrue(paging.hasMore)
        paging.succeedDlsite(3, DlsitePage(rows, 3, firstIndice = 2, lastIndice = 2))
        assertFalse(paging.hasMore)
    }
}
