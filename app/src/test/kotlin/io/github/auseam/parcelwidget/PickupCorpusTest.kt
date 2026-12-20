package io.github.auseam.parcelwidget

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class PickupCorpusTest(private val id: String,private val expected: String,private val message: String) {
    @Test fun pickupCodes() {
        assertEquals(id,expected,PickupRules.parse(message).joinToString(",") {it.code}.ifEmpty { "-" })
    }
    companion object {
        @JvmStatic @Parameterized.Parameters(name="{0}")
        fun cases(): List<Array<String>> = listOf("development","holdout","regressions").flatMap { name ->
            PickupCorpusTest::class.java.getResourceAsStream("/"+name+".txt")!!.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter {it.isNotEmpty()}.mapIndexed { i,line ->
                    arrayOf(name+"-"+(i+1),line.substringBefore('\t'),line.substringAfter('\t'))
                }.toList()
            }
        }
    }
}
