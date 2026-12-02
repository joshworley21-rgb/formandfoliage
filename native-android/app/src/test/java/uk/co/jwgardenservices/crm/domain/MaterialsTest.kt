package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jwgardenservices.crm.data.prices.SupplierPrice

class MaterialsTest {

    @Test
    fun readsAreaAndDepth() {
        val bark = Materials.parse("How much bark for 20 square metres at 7.5 cm?")!!
        assertEquals(Materials.Kind.Bark, bark.kind)
        assertEquals(20.0, bark.areaM2, 0.001)
        assertEquals(0.075, bark.depthM, 0.0001)
        val gravel = Materials.parse("how many bulk bags of gravel do I need for 5m x 4m at 50mm")!!
        assertEquals(Materials.Kind.Gravel, gravel.kind)
        assertEquals(20.0, gravel.areaM2, 0.001)
        assertEquals(0.05, gravel.depthM, 0.0001)
        val mot = Materials.parse("how much MOT type 1 for a 30 m2 patio")!!
        assertEquals(Materials.Kind.Mot, mot.kind)
        assertEquals(0.1, mot.depthM, 0.0001)
        assertTrue(!mot.depthGiven)
        assertEquals(Materials.Kind.SoftSand, Materials.parse("how much soft sand for 10 m2 at 2 inches")!!.kind)
        assertNull(Materials.parse("how much does Mrs Smith owe"))
        assertNull(Materials.parse("how much bark do I have"))
    }

    @Test
    fun volumeIncludesSettling() {
        val estimate = Materials.estimate(Materials.parse("how much bark for 20 m2 at 7.5cm")!!)
        assertEquals(1.65, estimate.volumeM3, 0.001) // 1.5 m³ + 10%
    }

    private fun item(name: String, size: String, price: Double, category: String) =
        SupplierPrice("", name, size, category, price, price / 1.2, name + size, 0L)

    @Test
    fun countsBagsFromThePriceList() {
        val items = listOf(
            item("Pea Gravel", "10mm 800kg Bulk Bag", 123.50, "Landscaping/Decorative Stone & Gravel"),
            item("Melcourt Ornamental Bark", "25 x 60lt bags (½ Pallet)", 10.00, "Landscaping/Bark, Soil & Turf"),
        )
        val gravel = Materials.estimate(Materials.parse("how much gravel for 20 m2 at 5cm")!!)
        val option = Materials.options(gravel, items).first()
        // 1.1 m³ of gravel at 1.5 t/m³ is 1.65 t; an 800 kg bag holds about 0.53 m³ → 3 bags.
        assertEquals(3, option.units)
        assertEquals(370.50, option.total!!, 0.001)

        val bark = Materials.estimate(Materials.parse("how much bark for 20 m2 at 7.5cm")!!)
        val barkOption = Materials.options(bark, items).first()
        assertEquals(28, barkOption.units) // 1.65 m³ / 60 litres
        val answer = Materials.answer(bark, Materials.options(bark, items), "Country Supplies", "1 December")
        assertTrue(answer, answer.contains("1.65 m³ of bark"))
        assertTrue(answer, answer.contains("28 × Melcourt Ornamental Bark"))
        assertTrue(answer, answer.contains("£280.00"))
    }

    @Test
    fun pricingWordsAskTheSameQuestion() {
        // From the Secretary chat: this went to the web instead of the price list.
        val bark = Materials.parse("cab you price up bark in bulk bags for an area 72m2")!!
        assertEquals(Materials.Kind.Bark, bark.kind)
        assertEquals(72.0, bark.areaM2, 0.0)
        assertEquals(Materials.Kind.Gravel, Materials.parse("what would gravel cost for 5m x 4m")!!.kind)
        assertEquals(Materials.Kind.Topsoil, Materials.parse("work out topsoil for 20 square metres at 10cm")!!.kind)
        assertNull(Materials.parse("price up the Smith quote"))
    }
}
