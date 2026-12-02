package uk.co.jwgardenservices.crm.data

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.co.jwgardenservices.crm.data.prices.PriceList

class ShoppingWordsTest {
    @Test
    fun theOwnersWordsFindAShoppingSearch() {
        // 30 Nov, typed as is (with the typo).
        assertEquals("hexaply", PriceList.shoppingFor("can you tell me how much thr cheapest price is for hexaply?"))
        assertEquals("bark", PriceList.shoppingFor("what's the best deal going on bark"))
        assertEquals("laurel hedging", PriceList.shoppingFor("find me the best price for laurel hedging"))
        assertEquals("sleepers", PriceList.shoppingFor("where's the cheapest place to buy sleepers"))
    }
}
