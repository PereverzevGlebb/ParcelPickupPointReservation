package org.example.parcelredirection.infrastructure

import org.example.parcelredirection.TestData
import org.example.parcelredirection.application.InitialData
import org.example.parcelredirection.domain.ParcelStatus
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ParcelDataLoaderTest {

    private class Rejection(val name: String, val text: String, vararg val messageParts: String)

    /** Field values are raw JSON, so that a test can replace any of them with something invalid. */
    private val parcelFields = mapOf(
        "id" to "\"P1\"",
        "owner" to "\"U1\"",
        "country" to "\"PL\"",
        "grams" to "5000",
        "status" to "\"IN_TRANSIT\"",
    )
    private val pointFields = mapOf(
        "id" to "\"A\"",
        "country" to "\"PL\"",
        "maxGrams" to "5000",
        "slots" to "1",
        "meters" to "800",
    )
    private val numberFields = setOf("grams", "maxGrams", "slots", "meters")

    private fun obj(fields: Map<String, String>) =
        fields.entries.joinToString(",", "{", "}") { (name, value) -> "\"$name\":$value" }

    private fun file(parcels: String = "[${obj(parcelFields)}]", points: String = "[${obj(pointFields)}]") =
        """{"parcels":$parcels,"points":$points}"""

    private fun fileWithParcel(vararg changes: Pair<String, String>) =
        file(parcels = "[${obj(parcelFields + changes)}]")

    private fun fileWithPoint(vararg changes: Pair<String, String>) =
        file(points = "[${obj(pointFields + changes)}]")

    /** Adds raw text as the value of a field that the loader does not know. */
    private fun fileWithUnknown(value: String) = fileWithParcel("unknown" to value)

    private fun rejections(cases: List<Rejection>): List<DynamicTest> = cases.map { case ->
        dynamicTest(case.name) {
            val error = assertFailsWith<InvalidDataException> { ParcelDataLoader.parse(case.text) }

            case.messageParts.forEach { assertContains(error.message.orEmpty(), it) }
        }
    }

    private fun rejections(vararg cases: Rejection) = rejections(cases.toList())

    @Test
    fun `bundled file matches the task data`() {
        assertEquals(InitialData(TestData.parcels, TestData.points), ParcelDataLoader.load())
    }

    @Test
    fun `missing resource is reported by name`() {
        val error = assertFailsWith<InvalidDataException> { ParcelDataLoader.load("missing.json") }

        assertEquals("Resource 'missing.json' was not found on the classpath.", error.message)
    }

    @TestFactory
    fun `text without a root value is rejected`() = rejections(
        Rejection("empty text", "", "Invalid data structure"),
        Rejection("only whitespace", " \n ", "Invalid data structure"),
    )

    @TestFactory
    fun `invalid syntax is rejected even in unknown fields`() = rejections(
        Rejection("unquoted text", fileWithUnknown("abc"), "Invalid JSON at line 1", "abc"),
        Rejection("leading zero", fileWithUnknown("05"), "Invalid JSON at line 1", "zero"),
        Rejection("missing comma", fileWithUnknown("[1 2]"), "Invalid JSON at line 1"),
        Rejection("missing colon", fileWithUnknown("{\"a\" 1}"), "Invalid JSON at line 1"),
        Rejection("trailing comma in array", fileWithUnknown("[1,]"), "Invalid JSON at line 1"),
        Rejection("trailing comma in object", fileWithUnknown("{\"a\":1,}"), "Invalid JSON at line 1"),
        Rejection("raw line feed in string", fileWithUnknown("\"a\nb\""), "Invalid JSON at line 1"),
        Rejection("raw tab in string", fileWithUnknown("\"a\tb\""), "Invalid JSON at line 1"),
        Rejection("invalid escape", fileWithUnknown("\"\\q\""), "Invalid JSON at line 1"),
        Rejection("leading zero in a known field", fileWithParcel("grams" to "05"), "Invalid JSON at line 1", "zero"),
        Rejection("unclosed root object", file().dropLast(1), "Invalid JSON at line 1", "end-of-input"),
    )

    @TestFactory
    fun `content after the root object is rejected`() = rejections(
        Rejection("text", file() + " x", "Invalid JSON at line 1"),
        Rejection("extra closing brace", file() + "}", "Invalid JSON at line 1"),
        Rejection("second object", file() + " {}", "Invalid data structure"),
        Rejection("second number", file() + " 1", "Invalid data structure"),
    )

    @TestFactory
    fun `duplicate keys in one object are rejected`() = rejections(
        Rejection(
            "known field",
            file(parcels = "[${obj(parcelFields).dropLast(1)},\"owner\":\"U2\"}]"),
            "Invalid JSON",
            "Duplicate",
            "'owner'",
        ),
        Rejection("root", file().dropLast(1) + ",\"parcels\":[]}", "Invalid JSON", "Duplicate", "'parcels'"),
        Rejection("inside an unknown field", fileWithUnknown("{\"a\":1,\"a\":2}"), "Invalid JSON", "Duplicate", "'a'"),
    )

    @TestFactory
    fun `input beyond the parser limits is rejected`() = rejections(
        Rejection("very deep nesting", fileWithUnknown("[".repeat(DEPTH) + "]".repeat(DEPTH)), "Invalid JSON", "depth"),
        Rejection("very long key", fileWithUnknown("{\"${"a".repeat(100_000)}\":1}"), "Invalid JSON", "length"),
    )

    @TestFactory
    fun `wrong structure is rejected`(): List<DynamicTest> {
        val roots = listOf("[]", "1", "null", "\"text\"").map { Rejection("root is $it", it, "Invalid data structure") }
        val arrays = listOf("null", "{}", "\"text\"", "1").flatMap { value ->
            listOf(
                Rejection("parcels is $value", file(parcels = value), "Invalid data structure", "$.parcels"),
                Rejection("points is $value", file(points = value), "Invalid data structure", "$.points"),
            )
        }
        val elements = listOf("null", "1", "[]").flatMap { value ->
            listOf(
                Rejection("parcel is $value", file(parcels = "[$value]"), "Invalid data structure", "$.parcels[0]"),
                Rejection("point is $value", file(points = "[$value]"), "Invalid data structure", "$.points[0]"),
            )
        }
        val missing = listOf(
            Rejection("parcels is missing", """{"points":[]}""", "Invalid data structure", "'parcels'", "missing"),
            Rejection("points is missing", """{"parcels":[]}""", "Invalid data structure", "'points'", "missing"),
        )
        return rejections(roots + arrays + elements + missing)
    }

    @TestFactory
    fun `every field is required and must not be null`(): List<DynamicTest> {
        fun cases(type: String, fields: Map<String, String>, toFile: (Map<String, String>) -> String) =
            fields.keys.flatMap { field ->
                // The strict integer check knows the wrong value but not the path.
                val nullMessage = if (field in numberFields) "Expected an integer" else "$.${type}s[0].$field"
                listOf(
                    Rejection("$type without $field", toFile(fields - field), "'$field'", "missing", "$.${type}s[0]"),
                    Rejection("$type with null $field", toFile(fields + (field to "null")), nullMessage, "null"),
                )
            }

        return rejections(
            cases("parcel", parcelFields) { file(parcels = "[${obj(it)}]") } +
                cases("point", pointFields) { file(points = "[${obj(it)}]") },
        )
    }

    @TestFactory
    fun `string fields must be non-blank JSON strings`(): List<DynamicTest> {
        fun cases(type: String, fields: List<String>, toFile: (Pair<String, String>) -> String) =
            fields.flatMap { field ->
                val path = "${type}s[0].$field"
                listOf(
                    Rejection("$type $field is a number", toFile(field to "1"), "Invalid data structure", "$.$path"),
                    Rejection("$type $field is empty", toFile(field to "\"\""), "Field $path must not be blank"),
                    Rejection("$type $field is spaces", toFile(field to "\"  \""), "Field $path must not be blank"),
                )
            }

        return rejections(
            cases("parcel", listOf("id", "owner", "country")) { fileWithParcel(it) } +
                cases("point", listOf("id", "country")) { fileWithPoint(it) },
        )
    }

    @TestFactory
    fun `number fields accept only integer literals in range`(): List<DynamicTest> {
        val invalid = listOf("\"5000\"", "1.5", "5.0", "1e3", "true", "{}", "[]", "2147483648", "-2147483649")
        return rejections(
            numberFields.flatMap { field ->
                invalid.map { value ->
                    val text = if (field == "grams") fileWithParcel(field to value) else fileWithPoint(field to value)
                    Rejection("$field is $value", text, "Expected an integer", value)
                }
            },
        )
    }

    @TestFactory
    fun `invalid values are rejected`() = rejections(
        Rejection("grams", fileWithParcel("grams" to "-1"), "Field parcels[0].grams must not be negative"),
        Rejection("maxGrams", fileWithPoint("maxGrams" to "-1"), "Field points[0].maxGrams must not be negative"),
        Rejection("slots", fileWithPoint("slots" to "-1"), "Field points[0].slots must not be negative"),
        Rejection("meters", fileWithPoint("meters" to "-1"), "Field points[0].meters must not be negative"),
        Rejection("unknown status", fileWithParcel("status" to "\"LOST\""), "LOST", "$.parcels[0].status"),
        Rejection("status in lower case", fileWithParcel("status" to "\"in_transit\""), "in_transit"),
        Rejection("numeric status", fileWithParcel("status" to "0"), "Invalid data structure", "$.parcels[0].status"),
        Rejection(
            "duplicate parcel id",
            file(parcels = "[${obj(parcelFields)},${obj(parcelFields + ("owner" to "\"U2\""))}]"),
            "Array parcels contains duplicate id 'P1'",
        ),
        Rejection(
            "duplicate point id",
            file(points = "[${obj(pointFields)},${obj(pointFields + ("meters" to "1"))}]"),
            "Array points contains duplicate id 'A'",
        ),
    )

    @TestFactory
    fun `unknown fields with valid values are ignored`(): List<DynamicTest> {
        val expected = ParcelDataLoader.parse(file())
        // The last value repeats keys, but in different objects.
        return listOf("\"text\"", "1.5", "null", "{\"a\":[1,{\"b\":true}]}", "[{\"id\":1},{\"id\":2}]").map { value ->
            dynamicTest(value) {
                assertEquals(expected, ParcelDataLoader.parse(fileWithUnknown(value)))
                assertEquals(expected, ParcelDataLoader.parse(fileWithPoint("unknown" to value)))
                assertEquals(expected, ParcelDataLoader.parse(file().dropLast(1) + ",\"unknown\":$value}"))
            }
        }
    }

    @Test
    fun `empty arrays are accepted`() {
        assertEquals(InitialData(emptyList(), emptyList()), ParcelDataLoader.parse(file(parcels = "[]", points = "[]")))
    }

    @Test
    fun `boundary integers are accepted`() {
        val zeros = fileWithPoint("maxGrams" to "0", "slots" to "0", "meters" to "0")
        val zero = ParcelDataLoader.parse(zeros).points.single()
        val max = ParcelDataLoader.parse(fileWithParcel("grams" to "2147483647")).parcels.single()

        assertEquals(listOf(0, 0, 0), listOf(zero.maxGrams, zero.slots, zero.meters))
        assertEquals(Int.MAX_VALUE, max.grams)
    }

    @Test
    fun `initially redirected parcel is accepted`() {
        val parcel = ParcelDataLoader.parse(fileWithParcel("status" to "\"REDIRECTED\"")).parcels.single()

        assertEquals(ParcelStatus.REDIRECTED, parcel.status)
    }

    @Test
    fun `parcel and point may share an id`() {
        val data = ParcelDataLoader.parse(fileWithPoint("id" to "\"P1\""))

        assertEquals("P1", data.parcels.single().id)
        assertEquals("P1", data.points.single().id)
    }

    private companion object {
        const val DEPTH = 100_000
    }
}
