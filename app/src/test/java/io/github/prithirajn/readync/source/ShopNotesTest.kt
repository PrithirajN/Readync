package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.PricePoint
import io.github.prithirajn.readync.data.PriceWatch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShopNotesTest {
    @Test fun atlanticShippingLine() {
        val imported = """<div class=" product-block product-block--ESD " > <p style="font-size: 18px; font-weight: semi-bold"> Imported Edition - Ships in 18-21 Days </p> </div>"""
        val local = """<div class=" product-block product-block--ESD " > <p style="font-size: 18px"> Ships in 7-10 Days </p> </div>"""
        assertEquals("Imported · ships in 18–21 days", BookPrices.importNote(imported))
        assertNull(BookPrices.importNote(local))
        assertNull(BookPrices.importNote("<p>nothing</p>"))
    }

    private fun product(vararg tags: String) = JSONObject().put("tags", JSONArray(tags.toList()))

    @Test fun tagsSayWhatKindOfCopy() {
        assertEquals("Used, gently", BookPrices.shopTagNote("kitabay", product("Fiction", "Gently Used", "Paperback")))
        assertEquals("Used", BookPrices.shopTagNote("kitabay", product("Hardcover", "Used")))
        assertNull(BookPrices.shopTagNote("kitabay", product("Fiction")))
        assertEquals("Imported", BookPrices.shopTagNote("champaca", product("Andy Weir", "fiction", "international")))
        assertNull(BookPrices.shopTagNote("crossword", product("international")))
        assertEquals("Imported from abroad · shipping and customs at checkout", BookPrices.siteNote("site:ubuy.co.in"))
    }

    @Test fun bestIsNewWhileANewCopyIsInStock() {
        val w = PriceWatch(document = "d", history = listOf(
            PricePoint("kitabay", 1, 288.0, note = "Used, gently"),
            PricePoint("crossword", 1, 450.0),
            PricePoint("amazon", 1, 399.0, inStock = false),
        ))
        assertEquals("crossword", w.best?.store)
        val onlyUsed = PriceWatch(document = "d", history = listOf(PricePoint("kitabay", 1, 288.0, note = "Used")))
        assertEquals("kitabay", onlyUsed.best?.store)
        // Kept through saving.
        assertEquals("Used", PricePoint.from(PricePoint("kitabay", 1, 288.0, note = "Used").toJson()).note)
    }

    @Test fun shopifyWishlistLinks() {
        val json = """[{"href":"https://kitabay.com/products/dune-dune-1","text":"Dune"},{"href":"https://www.crossword.in/products/9781804962848","text":"x"}]"""
        val rows = ListImport.fromPage("kitabay", json)
        assertEquals(1, rows.size)
        assertEquals("https://kitabay.com/products/dune-dune-1", rows[0].link)
        assertEquals("kitabay", BookPrices.shopOf("https://kitabay.com/products/dune-dune-1"))
        assertEquals("crossword", BookPrices.trackable("https://www.crossword.in/products/9781804962848"))
    }
}
