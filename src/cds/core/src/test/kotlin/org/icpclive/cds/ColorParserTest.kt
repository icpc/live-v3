package org.icpclive.cds

import kotlinx.serialization.json.Json
import org.icpclive.cds.api.Color
import org.icpclive.cds.api.ProblemInfo
import org.icpclive.cds.tunning.TuningRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ColorParserTest {
    private fun doTest(data: Map<String, String?>) {
        for ((k, expected) in data) {
            assertEquals(expected, Color.normalize(k)?.value, "Parsing \"$k\" should result in $expected")
        }
    }

    @Test
    fun testStandardCssShorthand() {
        doTest(
            mapOf(
                "#f00" to "#ff0000",
                "#F00" to "#ff0000",
                "#0f0" to "#00ff00",
                "#0F0" to "#00ff00",
                "#00f" to "#0000ff",
                "#00F" to "#0000ff",
                "#09c" to "#0099cc",
                "#09C" to "#0099cc",
            )
        )
    }

    @Test
    fun testStandardCssSixDigit() {
        doTest(
            mapOf(
                "#ff0000" to "#ff0000",
                "#FF0000" to "#ff0000",
                "#00ff00" to "#00ff00",
                "#00FF00" to "#00ff00",
                "#0000ff" to "#0000ff",
                "#0000FF" to "#0000ff",
                "#123456" to "#123456",
            )
        )
    }

    @Test
    fun testStandardCssRgbaShorthand() {
        doTest(
            mapOf(
                "#f008" to "#ff0000",
                "#F008" to "#ff0000",
                "#0f0c" to "#00ff00",
                "#0F0C" to "#00ff00",
                "#1234" to "#112233",
            )
        )
    }

    @Test
    fun testStandardCssEightDigitRgba() {
        doTest(
            mapOf(
                "#ff000080" to "#ff0000",
                "#FF000080" to "#ff0000",
                "#00000000" to "#000000",
                "#FFFFFFFF" to "#ffffff",
            )
        )
    }

    @Test
    fun testNonstandardPermissive() {
        doTest(
            mapOf(
                "0x11223344" to "#223344",
                "0xff0000" to "#ff0000",
                "0xFF0000" to "#ff0000",
            )
        )
    }

    @Test
    fun testInvalidInputs() {
        doTest(
            mapOf(
                "#f" to null,
                "#F" to null,
                "#fffff" to null,
                "#FFFFF" to null,
                "xyz" to null,
                "XYZ" to null,
                "" to null,
                "#ggg" to null,
                "#GGG" to null,
            )
        )
    }

    @Test
    fun testInvalidColorsInJsonAreNoValue() {
        fun parse(color: String) = Json.decodeFromString<ProblemInfo>(
            """{"id": "A", "letter": "A", "name": "A", "ordinal": 1, "minScore": null, "maxScore": null, "color": $color,
                "scoreMergeMode": null, "isHidden": false, "weight": 1, "ftsMode": {"type": "auto"}, "colorPolicy": {"type": "always"}, "customFields": {}}"""
        )
        for (invalid in listOf("null", "\"\"", "\"xyz\"", "\"#fffff\"")) {
            val problem = parse(invalid)
            assertNull(problem.color, "Parsing $invalid should result in no color")
            assertEquals(problem, Json.decodeFromString(Json.encodeToString(problem)))
        }
        val problem = parse("\"#F00\"")
        assertEquals("#ff0000", problem.color?.value)
        assertEquals(problem, Json.decodeFromString(Json.encodeToString(problem)))
    }

    @Test
    fun testInvalidColorInAdvancedJsonIsNotOverridden() {
        fun process(color: String) = TuningRule.listFromString(
            """[{"type": "overrideProblems", "rules": {"A": {"color": "$color", "displayName": "X"}}}]"""
        ).single()
        val red = process("#ff0000").process(TestData.info)
        val problem = process("xyz").process(red).problems.getValue(TestData.problemIdA)
        assertEquals("#ff0000", problem.color?.value)
        assertEquals("X", problem.displayName)
    }
}
