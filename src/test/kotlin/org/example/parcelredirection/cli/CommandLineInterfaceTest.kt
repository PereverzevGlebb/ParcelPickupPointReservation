package org.example.parcelredirection.cli

import org.example.parcelredirection.TestData
import org.example.parcelredirection.application.InitialData
import org.example.parcelredirection.application.RedirectionService
import org.example.parcelredirection.application.RequestKey
import org.example.parcelredirection.infrastructure.InvalidDataException
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CommandLineInterfaceTest {

    private class Session {
        val service = RedirectionService(InitialData(TestData.parcels, TestData.points))
        private val cli = CommandLineInterface(service)

        fun execute(line: String): String = cli.execute(line)
    }

    @Test
    fun `find returns options as JSON`() {
        assertEquals(
            """{"options":[{"pointId":"A","meters":800},{"pointId":"B","meters":800}]}""",
            Session().execute("find U1 P1"),
        )
    }

    @Test
    fun `extra whitespace between arguments is ignored`() {
        val session = Session()

        assertEquals(session.execute("find U1 P1"), session.execute("  find   U1\tP1  "))
    }

    @TestFactory
    fun `request key reaches the service without outer quotes`(): List<DynamicTest> =
        listOf(
            "k1" to "k1",
            "\"k1\"" to "k1",
            "\"request 123\"" to "request 123",
            "\"  padded  \"" to "  padded  ",
            """"say \"hi\""""" to """say "hi"""",
            """"a\\b"""" to """a\b""",
            """"ends with \\"""" to """ends with \""",
            """"\\\""""" to """\"""",
            """"other \n escape"""" to """other \n escape""",
            """plain\\word""" to """plain\\word""",
        ).map { (argument, expectedKey) ->
            dynamicTest(argument) {
                val session = Session()

                session.execute("confirm U1 P1 A $argument")

                assertEquals(setOf(RequestKey("U1", expectedKey)), session.service.snapshot().receipts.keys)
            }
        }

    @TestFactory
    fun `very long quoted argument is handled`(): List<DynamicTest> =
        listOf(
            "plain text" to "a".repeat(100_000),
            "escaped quotes" to "\\\"".repeat(50_000),
            "mixed" to "ab \\\\ \\\" ".repeat(12_500),
        ).flatMap { (name, content) ->
            listOf(
                dynamicTest("closed, $name") {
                    val session = Session()

                    session.execute("confirm U1 P1 A \"$content\"")

                    val expectedKey = content.replace("\\\"", "\"").replace("\\\\", "\\")
                    assertEquals(setOf(RequestKey("U1", expectedKey)), session.service.snapshot().receipts.keys)
                },
                dynamicTest("unclosed, $name") {
                    val response = assertTimeoutPreemptively(Duration.ofSeconds(2)) {
                        Session().execute("confirm U1 P1 A \"$content")
                    }

                    assertTrue(response.startsWith("Invalid command."))
                },
            )
        }

    @Test
    fun `empty quoted key is passed on as an empty string`() {
        assertContains(Session().execute("confirm U1 P1 A \"\""), "\"code\":\"INVALID_REQUEST_KEY\"")
    }

    @TestFactory
    fun `invalid command shows usage and does not change state`(): List<DynamicTest> =
        listOf(
            "",
            "   ",
            "unknown U1 P1",
            "FIND U1 P1",
            "find",
            "find U1",
            "find U1 P1 A",
            "confirm U1 P1 A",
            "confirm U1 P1 A request 123",
            "slots A",
            "confirm U1 P1 A \"k1",
            "confirm U1 P1 A k1\"",
            "confirm U1 P1 A \"k1\\\"",
            "confirm U1 P1 A \"k\"1",
            "confirm U1 P1 A \"k\"\"1\"",
        ).map { line ->
            dynamicTest("'$line'") {
                val session = Session()
                val before = session.service.snapshot()

                assertTrue(session.execute(line).startsWith("Invalid command. Available commands:"))
                assertEquals(before, session.service.snapshot())
            }
        }

    @Test
    fun `slots shows only points`() {
        val session = Session()
        session.execute("confirm U1 P1 A k1")

        assertEquals("A=0 B=2 C=1 D=1 E=0", session.execute("slots"))
    }

    @TestFactory
    fun `demo reproduces the example from the task`(): List<DynamicTest> =
        listOf(emptyList(), listOf("demo")).map { args ->
            dynamicTest("arguments: $args") {
                val out = StringBuilder()
                val err = StringBuilder()

                // Uses the bundled parcels.json.
                val exitCode = run(args, out, err)

                assertEquals(0, exitCode)
                assertEquals("", err.toString())
                val responses = out.lines().filter { it.isNotEmpty() && !it.startsWith("#") }.chunked(2)
                val firstReceipt = responses[1][1]
                val secondReceipt = responses[3][1]
                assertEquals(
                    listOf(
                        listOf(
                            "> find U1 P1",
                            """{"options":[{"pointId":"A","meters":800},{"pointId":"B","meters":800}]}""",
                        ),
                        listOf("> confirm U2 P2 A k1", firstReceipt),
                        listOf(
                            "> confirm U1 P1 A k1",
                            """{"error":{"code":"POINT_FULL",""" +
                                """"message":"Pickup point is full. An alternative is available.",""" +
                                """"alternative":{"pointId":"B","meters":800}}}""",
                        ),
                        listOf("> confirm U1 P1 B k1", secondReceipt),
                        listOf("> confirm U1 P1 B k1", secondReceipt),
                        listOf("> slots", "A=0 B=1 C=1 D=1 E=0"),
                    ),
                    responses,
                )
                assertTrue(RECEIPT.matchEntire(firstReceipt)?.destructured?.toList() == listOf("P2", "A"))
                assertTrue(RECEIPT.matchEntire(secondReceipt)?.destructured?.toList() == listOf("P1", "B"))
            }
        }

    @Test
    fun `invalid data is reported without a stack trace`() {
        val out = StringBuilder()
        val err = StringBuilder()

        val exitCode = run(emptyList(), out, err) {
            throw InvalidDataException("Field points[0].id must not be blank.")
        }

        assertEquals(1, exitCode)
        assertEquals("", out.toString())
        assertEquals("Cannot load parcel data. Field points[0].id must not be blank.", err.trim().toString())
    }

    @TestFactory
    fun `unknown mode is rejected before anything runs`(): List<DynamicTest> =
        listOf(listOf("unknown"), listOf("demo", "extra")).map { args ->
            dynamicTest("arguments: $args") {
                val out = StringBuilder()
                val err = StringBuilder()

                val exitCode = run(args, out, err)

                assertEquals(2, exitCode)
                assertEquals("", out.toString())
                assertContains(err, "Unknown arguments: ${args.joinToString(" ")}.")
            }
        }

    private companion object {
        val RECEIPT = Regex("""\{"confirmationId":"[^"]+","parcelId":"([^"]+)","pointId":"([^"]+)"}""")
    }
}
