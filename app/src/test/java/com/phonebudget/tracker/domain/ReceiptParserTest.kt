package com.phonebudget.tracker.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ReceiptParserTest {
    private val zone = ZoneId.of("Asia/Jakarta")

    private fun date(millis: Long?) = Instant.ofEpochMilli(millis!!).atZone(zone).toLocalDateTime()

    @Test fun amountNormalization() {
        assertEquals(4_500_000L, parseAmountToCents("45.000"))
        assertEquals(4_500_000L, parseAmountToCents("45.000,00"))
        assertEquals(125_000_000L, parseAmountToCents("1,250,000.00"))
        assertEquals(1_250L, parseAmountToCents("12.50"))
        assertEquals(1_250L, parseAmountToCents("12,5"))
        assertEquals(10_000L, parseAmountToCents("100"))
        assertNull(parseAmountToCents("1.2.3"))
        assertNull(parseAmountToCents("1234.567"))
        assertEquals(4_500_000L, Money.parseToCents("Rp 45.000"))
    }

    @Test fun formatting() {
        assertEquals("Rp 45.000", Money.format(4_500_000L, "IDR"))
        assertEquals("$12.50", Money.format(1_250L, "USD"))
    }

    @Test fun bcaTransfer() {
        val text = """
            m-Transfer
            BERHASIL
            12/12 2026 14:35:20
            Transfer ke BCA
            1234567890
            BUDI SANTOSO
            Rp 150.000,00
            Berita  Bayar kos
            Ref. 1234567890123
        """.trimIndent()
        val r = ReceiptParser.parse(text, zone)
        assertEquals(ReceiptKind.TRANSFER, r.kind)
        assertEquals(15_000_000L, r.amountCents)
        assertEquals("IDR", r.currency)
        assertEquals("Budi Santoso", r.counterparty)
        assertEquals("Bayar kos", r.note)
        assertTrue(r.looksFinancial)
    }

    @Test fun livinMandiriTransfer() {
        val text = """
            Transfer Berhasil!
            Rp 250.000
            11 Des 2026 • 09:12:44 WIB
            Penerima
            SITI AMINAH
            Bank Central Asia - 0987654321
            Sumber Dana
            ANDI WIJAYA
            Nominal  Rp 250.000
            Biaya Admin  Rp 0
            Total  Rp 250.000
            Keterangan  -
            No. Referensi  2026121100012345
        """.trimIndent()
        val r = ReceiptParser.parse(text, zone)
        assertEquals(ReceiptKind.TRANSFER, r.kind)
        assertEquals(25_000_000L, r.amountCents)
        assertEquals("Siti Aminah", r.counterparty)
        assertNull(r.note)
        val d = date(r.dateMillis)
        assertEquals(2026, d.year); assertEquals(12, d.monthValue); assertEquals(11, d.dayOfMonth)
        assertEquals(9, d.hour); assertEquals(12, d.minute)
    }

    @Test fun briTransferWithFee() {
        val text = """
            BRImo
            Transaksi Berhasil
            08 Desember 2026, 19:05:11 WIB
            Nomor Referensi  000123456789
            Nama Tujuan  RINA KARTIKA
            Bank Tujuan  BNI
            Nominal  Rp50.000
            Biaya Admin  Rp6.500
            Total  Rp56.500
        """.trimIndent()
        val r = ReceiptParser.parse(text, zone)
        assertEquals(5_650_000L, r.amountCents)
        assertEquals("Rina Kartika", r.counterparty)
        assertEquals(8, date(r.dateMillis).dayOfMonth)
    }

    @Test fun indomaretReceipt() {
        val text = """
            INDOMARET
            JL. SUDIRMAN NO 12
            NPWP 01.234.567.8-901.000
            10.12.26-18:22 2.1.06 1234/KASIR/01
            AQUA 600ML      2    3.500     7.000
            CHITATO 68G     1   11.900    11.900
            HARGA JUAL :              18.900
            TOTAL :                   18.900
            TUNAI :                   50.000
            KEMBALI :                 31.100
            TERIMA KASIH
        """.trimIndent()
        val r = ReceiptParser.parse(text, zone)
        assertEquals(ReceiptKind.RECEIPT, r.kind)
        assertEquals(1_890_000L, r.amountCents)
        assertEquals("Indomaret", r.counterparty)
        assertEquals(10, date(r.dateMillis).dayOfMonth)
    }

    @Test fun cafeReceiptPicksGrandTotal() {
        val text = """
            Kopi Kenangan
            Es Kopi Kenangan Mantan   25.000
            Subtotal                  25.000
            PPN 11%                    2.750
            Grand Total            Rp 27.750
        """.trimIndent()
        val r = ReceiptParser.parse(text, zone)
        assertEquals(2_775_000L, r.amountCents)
        assertEquals("Kopi Kenangan", r.counterparty)
    }

    @Test fun randomPhotoIsNotFinancial() {
        val r = ReceiptParser.parse("Happy birthday!\nSee you at 7\n2024", zone)
        assertFalse(r.looksFinancial)
        assertNull(r.amountCents)
    }

    @Test fun categorizerUsesMerchantKeywords() {
        val cats = listOf(1L to listOf("indomaret", "alfamart"), 2L to listOf("grab", "gojek"))
        assertEquals(1L, Categorizer.suggest("Indomaret", "", cats))
        assertEquals(2L, Categorizer.suggest(null, "Perjalanan GoJek selesai\nGojek", cats))
        assertNull(Categorizer.suggest("Budi Santoso", "transfer", cats))
    }

    @Test fun budgetPeriodStartsOnPayday() {
        val p = BudgetPeriod.forOffset(25, 0, java.time.LocalDate.of(2026, 12, 12))
        assertEquals(java.time.LocalDate.of(2026, 11, 25), p.start)
        assertEquals(java.time.LocalDate.of(2026, 12, 25), p.endExclusive)
        assertNotNull(p.label)
    }
}
