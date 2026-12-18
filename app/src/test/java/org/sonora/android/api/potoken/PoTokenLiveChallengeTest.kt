package org.sonora.android.api.potoken

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PoTokenLiveChallengeTest {
    @Test
    fun `parses the live Create answer`() {
        val file = File("/tmp/create.json")
        if (!file.exists()) return
        val first = JsonParser.parseString(file.readText()).asJsonArray
        val parsed = parseChallengeData(first.toString())

        assertTrue(parsed.globalName.isNotBlank())
        assertTrue(parsed.program.length > 1000)
        assertTrue(parsed.interpreterJavaScript.length > 1000)
        assertEquals(2, first.size())
        println("VM=${parsed.globalName} program=${parsed.program.length} interpreter=${parsed.interpreterJavaScript.length}")
    }
}
