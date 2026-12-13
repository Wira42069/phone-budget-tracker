package com.phonebudget.tracker.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Synthetic OCR output shaped like a bank app's transaction history (all data is fake).
 * Mirrors app/src/androidTest/assets/bank_list_fixture.png.
 */
class StatementParserTest {
    private val zone = ZoneId.of("Asia/Jakarta")
    private val today = LocalDate.of(2026, 12, 13)

    private fun seg(text: String, left: Float, top: Float, right: Float, h: Float = 28f) = OcrLine(text, left, top, right, top + h)

    /** A title on the left and an amount on the right, on the same visual row. */
    private fun anchor(title: String, amount: String, top: Float) = listOf(seg(title, 40f, top, 320f), seg(amount, 470f, top, 660f))
    private fun detail(text: String, top: Float) = listOf(seg(text, 40f, top, 400f, 24f))

    private val bankList = OcrPage(
        720, 1600,
        buildList {
            add(seg("Transaction History", 40f, 60f, 400f, 36f))
            add(seg("08 Dec 2026", 40f, 140f, 220f, 24f))
            addAll(anchor("IDR Transfer", "-Rp 25.000", 190f))
            add(seg("00", 664f, 186f, 690f, 16f)) // superscript cents read as a separate segment
            addAll(detail("Transfer BI Fast", 226f))
            addAll(detail("Ke BCA", 258f))
            addAll(detail("BUDI HARTONO", 290f))
            addAll(detail("1234567890", 322f))
            addAll(anchor("Fee", "-Rp 2.500", 370f))
            addAll(detail("Biaya transfer BI Fast", 406f))
            add(seg("06 Dec 2026", 40f, 480f, 220f, 24f))
            addAll(anchor("QR Payment", "-Rp 15.000", 530f))
            addAll(detail("Pembayaran QR", 566f))
            addAll(detail("ke INDOMARET CIPUTAT RAYA", 598f))
            addAll(detail("600000000001", 630f))
            addAll(anchor("e-money", "-Rp 50.000", 690f))
            addAll(detail("Top-up e-money", 726f))
            addAll(detail("6000000000000001", 758f))
            add(seg("04 Dec 2026", 40f, 830f, 220f, 24f))
            addAll(anchor("Pay Bill/Top-up", "Rp 19.4900", 880f)) // as ML Kit really reads it: sign lost, one cent digit glued
            addAll(detail("Pembayaran Tokopedia", 916f))
            addAll(detail("8800000000000002", 948f))
            addAll(anchor("Fee", "- Rp 1.0000", 1010f))
            addAll(detail("Biaya transaksi bank", 1046f))
            addAll(detail("Pembayaran Tokopedia", 1078f))
            addAll(detail("8800000000000002", 1110f))
        },
    )

    private fun day(millis: Long?) = Instant.ofEpochMilli(millis!!).atZone(zone).toLocalDate()

    @Test fun detectsListAndReadsEveryTransaction() {
        val out = StatementParser.parse(bankList, zone = zone, today = today)
        assertEquals(ParseMode.MULTI_LIST, out.mode)
        assertEquals(6, out.txs.size)
        assertEquals(listOf(2_500_000L, 250_000L, 1_500_000L, 5_000_000L, 1_949_000L, 100_000L), out.txs.map { it.amountCents })
        assertEquals(
            listOf(TxTypes.EXPENSE, TxTypes.FEE, TxTypes.EXPENSE, TxTypes.OWN_TRANSFER, TxTypes.EXPENSE, TxTypes.FEE),
            out.txs.map { it.type },
        )
    }

    @Test fun datesComeFromHeaders() {
        val txs = StatementParser.parse(bankList, zone = zone, today = today).txs
        assertEquals(
            listOf(8, 8, 6, 6, 4, 4).map { LocalDate.of(2026, 12, it) },
            txs.map { day(it.dateMillis) },
        )
    }

    @Test fun counterpartiesAndPersonTransfers() {
        val txs = StatementParser.parse(bankList, zone = zone, today = today).txs
        assertEquals("budi hartono", txs[0].merchant.lowercase())
        assertTrue(txs[0].isPersonTransfer)
        assertTrue(txs[2].merchant.lowercase().contains("indomaret"))
        assertFalse(txs[2].isPersonTransfer)
        assertTrue(txs[4].merchant.lowercase().contains("tokopedia"))
        assertFalse(txs[4].isPersonTransfer)
        assertTrue(txs[0].details.contains("1234567890"))
    }

    @Test fun feesLinkToTheirPayment() {
        val txs = StatementParser.parse(bankList, zone = zone, today = today).txs
        assertEquals(0, txs[1].parentIndex)
        assertEquals(4, txs[5].parentIndex)
        assertNull(txs[0].parentIndex)
        assertNull(txs[3].parentIndex)
    }

    @Test fun boxesCoverEachTransaction() {
        val txs = StatementParser.parse(bankList, zone = zone, today = today).txs
        val first = txs[0].box!!
        assertTrue(first.t < 190f / 1600 && first.b > 346f / 1600)
        // Boxes don't overlap the next transaction.
        txs.zipWithNext().forEach { (a, b) -> assertTrue(a.box!!.b <= b.box!!.t + 0.02f) }
    }

    @Test fun userCanForceSingleReceipt() {
        val out = StatementParser.parse(bankList, forceMode = ParseMode.SINGLE_RECEIPT, zone = zone, today = today)
        assertEquals(ParseMode.SINGLE_RECEIPT, out.mode)
        assertEquals(ParseMode.MULTI_LIST, out.autoMode)
        assertEquals(1, out.txs.size)
    }

    @Test fun singleTransferProofIsNotAList() {
        val page = OcrPage(
            720, 1600,
            listOf(
                seg("Transfer Berhasil", 200f, 100f, 520f, 36f),
                seg("Rp 150.000", 220f, 180f, 500f, 48f),
                seg("12 Dec 2026 14:05 WIB", 180f, 260f, 540f, 24f),
                seg("Penerima", 40f, 340f, 200f, 24f),
                seg("SITI RAHAYU", 400f, 340f, 680f, 24f),
                seg("Bank", 40f, 380f, 140f, 24f),
                seg("BCA", 600f, 380f, 680f, 24f),
            ),
        )
        val out = StatementParser.parse(page, zone = zone, today = today)
        assertEquals(ParseMode.SINGLE_RECEIPT, out.mode)
        assertEquals(1, out.txs.size)
        assertEquals(15_000_000L, out.txs[0].amountCents)
        assertEquals(TxTypes.EXPENSE, out.txs[0].type)
    }

    @Test fun incomeRowsArePositive() {
        val page = OcrPage(
            720, 800,
            buildList {
                add(seg("Hari ini", 40f, 40f, 200f, 24f))
                addAll(anchor("Transfer masuk", "+Rp 500.000", 90f))
                addAll(detail("Dari ANDI WIJAYA", 126f))
                addAll(anchor("Kopi Kenangan", "-Rp 28.000", 190f))
                addAll(detail("Pembayaran QRIS", 226f))
            },
        )
        val txs = StatementParser.parse(page, zone = zone, today = today).txs
        assertEquals(2, txs.size)
        assertEquals(TxTypes.INCOME, txs[0].type)
        assertEquals(TxTypes.EXPENSE, txs[1].type)
        assertEquals(today, day(txs[0].dateMillis))
    }

    @Test fun moneyTextNormalization() {
        assertEquals(2_500_000L, parseAmountToCents(normalizeMoneyText("25.000⁰⁰").trim()))
        assertEquals("Rp 25.000,00", normalizeMoneyText("Rp 25.00000"))
        // Real ML Kit output on the fixture: often only one superscript zero gets glued on.
        assertEquals("Rp 2.500,0", normalizeMoneyText("Rp 2.5000"))
        assertEquals(1_949_000L, parseAmountToCents(normalizeMoneyText("19.4900")))
        assertEquals(100_000L, parseAmountToCents(normalizeMoneyText("1.0000")))
        // Things that aren't glued cents stay untouched.
        assertEquals("1234567890", normalizeMoneyText("1234567890"))
        assertEquals("12.12.2026", normalizeMoneyText("12.12.2026"))
        assertEquals("-Rp 1.000", normalizeMoneyText("−Rp 1.000"))
    }

    @Test fun similarityForDuplicates() {
        assertTrue(Categorizer.similarity("INDOMARET CIPUTAT", "Indomaret Ciputat Raya") >= 0.7f)
        assertTrue(Categorizer.similarity("Budi Hartono", "Siti Rahayu") < 0.5f)
    }
}
