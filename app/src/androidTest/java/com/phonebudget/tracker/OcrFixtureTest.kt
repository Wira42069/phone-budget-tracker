package com.phonebudget.tracker

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.phonebudget.tracker.domain.ParseMode
import com.phonebudget.tracker.domain.StatementParser
import com.phonebudget.tracker.domain.TxTypes
import com.phonebudget.tracker.ingest.OcrEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/** Runs the real on-device OCR on a synthetic bank-history screenshot (fake data) and parses it. */
@RunWith(AndroidJUnit4::class)
class OcrFixtureTest {
    @Test
    fun readsAllSixTransactionsFromBankList() = runBlocking {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("bank_list_fixture.png").use { it.readBytes() }
        val page = OcrEngine().recognize(bytes)
        Log.w("OcrFixtureTest", "OCR rows:\n" + page.fullText)
        val out = StatementParser.parse(page, zone = ZoneId.of("Asia/Jakarta"), today = LocalDate.of(2026, 12, 13))
        out.txs.forEach { Log.w("OcrFixtureTest", "${it.type} ${it.amountCents} '${it.merchant}' parent=${it.parentIndex}") }

        assertEquals(ParseMode.MULTI_LIST, out.mode)
        assertEquals(6, out.txs.size)
        assertEquals(listOf(2_500_000L, 250_000L, 1_500_000L, 5_000_000L, 1_949_000L, 100_000L), out.txs.map { it.amountCents })
        assertEquals(
            listOf(TxTypes.EXPENSE, TxTypes.FEE, TxTypes.EXPENSE, TxTypes.OWN_TRANSFER, TxTypes.EXPENSE, TxTypes.FEE),
            out.txs.map { it.type },
        )
        assertTrue(out.txs[0].merchant.lowercase().contains("budi"))
        assertEquals(0, out.txs[1].parentIndex)
        assertEquals(4, out.txs[5].parentIndex)
    }
}
