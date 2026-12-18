package ai.vexora.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankAccountReaderTest {
    @Test
    fun parsesTurkishCurrencyFormats() {
        assertEquals(1250.50, BankAccountReader.parseAmount("1.250,50 TL")!!, 0.001)
        assertEquals(1250.0, BankAccountReader.parseAmount("1.250")!!, 0.001)
        assertEquals(1250.50, BankAccountReader.parseAmount("1250,50")!!, 0.001)
        assertEquals(1250.50, BankAccountReader.parseAmount("1250.50")!!, 0.001)
    }

    @Test
    fun rejectsEmptyOrMalformedAmounts() {
        assertEquals(null, BankAccountReader.parseAmount(""))
        assertEquals(null, BankAccountReader.parseAmount("abc"))
    }

    @Test
    fun readsOnlyExplicitlyAvailableLiraBalances() {
        val accounts = BankAccountReader.readCandidates(
            listOf(
                "Vadesiz TL hesabı",
                "Kullanılabilir bakiye",
                "1.250,50 TL",
                "Euro hesabı",
                "Kullanılabilir bakiye",
                "400,00 EUR",
                "Kredi kartı",
                "Kullanılabilir limit",
                "20.000 TL"
            )
        )
        assertEquals(1, accounts.size)
        assertEquals("Vadesiz TL hesabı", accounts.single().accountName)
        assertEquals(1250.50, accounts.single().availableBalance, 0.001)
        assertEquals("TRY", accounts.single().currency)
    }

    @Test
    fun doesNotTreatAvailableCreditLimitAsCashBalance() {
        val accounts = BankAccountReader.readCandidates(
            listOf("Kredi kartı", "Kullanılabilir limit", "20.000 TL")
        )
        assertTrue(accounts.isEmpty())
    }

    @Test
    fun doesNotInventAccountWhenNoAvailableBalanceLabelExists() {
        assertTrue(
            BankAccountReader.readCandidates(
                listOf("Vadesiz hesap", "Bakiye", "5.000 TL", "Kredi limiti 20.000 TL")
            ).isEmpty()
        )
    }

    @Test
    fun parsesTwoVisibleAccountsIndependently() {
        val accounts = BankAccountReader.readCandidates(
            listOf(
                "Maaş hesabı",
                "Kullanılabilir bakiye",
                "7.500,00 TL",
                "Birikim hesabı",
                "Kullanılabilir bakiye",
                "2.000,00 TL"
            )
        )
        assertEquals(2, accounts.size)
        assertTrue(accounts.any { it.accountName == "Maaş hesabı" && it.availableBalance == 7500.0 })
        assertTrue(accounts.any { it.accountName == "Birikim hesabı" && it.availableBalance == 2000.0 })
    }
}
