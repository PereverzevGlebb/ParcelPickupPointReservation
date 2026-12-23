package org.example.parcelredirection

import org.example.parcelredirection.application.RedirectionService
import org.example.parcelredirection.domain.ParcelStatus
import org.example.parcelredirection.infrastructure.ParcelDataLoader
import org.example.parcelredirection.infrastructure.ResponseJson
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Replays the examples of the specification (7.1, 7.2, 7.4) on the bundled parcels.json and the JSON responses. */
class AcceptanceTest {

    private class Session {
        private val service = RedirectionService(ParcelDataLoader.load())

        fun find(callerId: String, parcelId: String): String =
            ResponseJson.encode(service.findOptions(callerId, parcelId))

        fun confirm(callerId: String, parcelId: String, pointId: String, requestKey: String): String =
            ResponseJson.encode(service.confirm(callerId, parcelId, pointId, requestKey))

        /** Compares the whole state: only A, B and the redirected parcels may differ from the task data. */
        fun assertState(a: Int = 1, b: Int = 2, redirected: Set<String> = emptySet()) {
            val state = service.snapshot()
            val expectedPoints = TestData.points.map { point ->
                when (point.id) {
                    "A" -> point.copy(slots = a)
                    "B" -> point.copy(slots = b)
                    else -> point
                }
            }
            val expectedParcels = TestData.parcels.map { parcel ->
                if (parcel.id in redirected) parcel.copy(status = ParcelStatus.REDIRECTED) else parcel
            }
            assertEquals(expectedPoints.toSet(), state.points.values.toSet())
            assertEquals(expectedParcels.toSet(), state.parcels.values.toSet())
            assertEquals(redirected.sorted(), state.receipts.values.map { it.parcelId }.sorted())
        }
    }

    @Test
    fun `end-to-end scenario, specification 7_1`() {
        val session = Session()

        // 1. U1 sees A then B.
        assertEquals(options(A, B), session.find("U1", "P1"))
        session.assertState()

        // 2. U2 books A.
        val receipt1 = session.confirm("U2", "P2", "A", "k1")
        assertReceipt(receipt1, "P2", "A")
        session.assertState(a = 0, redirected = setOf("P2"))

        // 3. U1 tries A and gets B as a suggestion.
        assertEquals(pointFull(alternative = B), session.confirm("U1", "P1", "A", "k1"))
        session.assertState(a = 0, redirected = setOf("P2"))

        // 4. U1 confirms B with the same key: the failed attempt did not reserve it.
        val receipt2 = session.confirm("U1", "P1", "B", "k1")
        assertReceipt(receipt2, "P1", "B")
        assertNotEquals(confirmationId(receipt1), confirmationId(receipt2))
        session.assertState(a = 0, b = 1, redirected = setOf("P1", "P2"))

        // 5. An identical retry returns the original receipt.
        assertEquals(receipt2, session.confirm("U1", "P1", "B", "k1"))
        session.assertState(a = 0, b = 1, redirected = setOf("P1", "P2"))

        // 6. The same key with another point.
        assertEquals(REQUEST_KEY_CONFLICT, session.confirm("U1", "P1", "A", "k1"))
        session.assertState(a = 0, b = 1, redirected = setOf("P1", "P2"))

        // 7. The same key with another own parcel.
        assertEquals(REQUEST_KEY_CONFLICT, session.confirm("U1", "P3", "B", "k1"))
        session.assertState(a = 0, b = 1, redirected = setOf("P1", "P2"))

        // 8. A new key for a redirected parcel.
        assertEquals(PARCEL_ALREADY_REDIRECTED, session.confirm("U1", "P1", "B", "k2"))
        session.assertState(a = 0, b = 1, redirected = setOf("P1", "P2"))

        // 9. Another caller's parcel, even with a key that U2 has used successfully.
        assertEquals(PARCEL_NOT_FOUND, session.confirm("U2", "P1", "B", "k1"))
        session.assertState(a = 0, b = 1, redirected = setOf("P1", "P2"))

        // 10. A redirected parcel has no options.
        assertEquals(options(), session.find("U1", "P1"))
        session.assertState(a = 0, b = 1, redirected = setOf("P1", "P2"))
    }

    @TestFactory
    fun `separate cases on fresh data, specification 7_2`(): List<DynamicTest> {
        fun case(request: String, expected: String, call: Session.() -> String) = dynamicTest(request) {
            val session = Session()

            assertEquals(expected, session.call())
            session.assertState()
        }

        return listOf(
            case("find(U2, P2)", options(C, A, B)) { find("U2", "P2") },
            case("find(U1, P2): another owner", PARCEL_NOT_FOUND) { find("U1", "P2") },
            case("find(U1, P999): unknown", PARCEL_NOT_FOUND) { find("U1", "P999") },
            case("confirm(U1, P2, A, k): another owner", PARCEL_NOT_FOUND) { confirm("U1", "P2", "A", "k") },
            case("confirm(U1, P999, A, k): unknown", PARCEL_NOT_FOUND) { confirm("U1", "P999", "A", "k") },
            case("find(U1, P3): delivered", options()) { find("U1", "P3") },
            case("confirm(U1, P3, A, k): delivered", PARCEL_NOT_ELIGIBLE) { confirm("U1", "P3", "A", "k") },
            case("confirm(U1, P3, E, k): delivered, full", PARCEL_NOT_ELIGIBLE) { confirm("U1", "P3", "E", "k") },
            case("confirm(U1, P1, E, k): full", pointFull(alternative = A)) { confirm("U1", "P1", "E", "k") },
            case("confirm(U1, P1, C, k): weight limit", POINT_NOT_ELIGIBLE) { confirm("U1", "P1", "C", "k") },
            case("confirm(U1, P1, D, k): country", POINT_NOT_ELIGIBLE) { confirm("U1", "P1", "D", "k") },
            case("confirm(U1, P1, Z, k): unknown point", POINT_NOT_FOUND) { confirm("U1", "P1", "Z", "k") },
            case("confirm(U1, P1, A, ''): empty key", INVALID_REQUEST_KEY) { confirm("U1", "P1", "A", "") },
            case("confirm(U1, P1, A, '  '): blank key", INVALID_REQUEST_KEY) { confirm("U1", "P1", "A", "  ") },
        )
    }

    @Test
    fun `requests after a successful confirm, specification 7_4`() {
        val session = Session()

        // 1. U1 books the last slot of A.
        val receipt = session.confirm("U1", "P1", "A", "k1")
        assertReceipt(receipt, "P1", "A")
        session.assertState(a = 0, redirected = setOf("P1"))

        // 2. An identical retry returns the original receipt although A is full.
        assertEquals(receipt, session.confirm("U1", "P1", "A", "k1"))
        session.assertState(a = 0, redirected = setOf("P1"))

        // 3. The same key with another point.
        assertEquals(REQUEST_KEY_CONFLICT, session.confirm("U1", "P1", "B", "k1"))
        session.assertState(a = 0, redirected = setOf("P1"))

        // 4. A new key for a redirected parcel.
        assertEquals(PARCEL_ALREADY_REDIRECTED, session.confirm("U1", "P1", "B", "k2"))
        session.assertState(a = 0, redirected = setOf("P1"))

        // 5. Another caller repeats the owner's request.
        assertEquals(PARCEL_NOT_FOUND, session.confirm("U2", "P1", "A", "k1"))
        session.assertState(a = 0, redirected = setOf("P1"))
    }

    @Test
    fun `new session starts with fresh state`() {
        val first = Session()
        val firstReceipt = first.confirm("U1", "P1", "A", "k1")
        first.assertState(a = 0, redirected = setOf("P1"))

        val second = Session()

        second.assertState()
        assertEquals(options(A, B), second.find("U1", "P1"))
        val secondReceipt = second.confirm("U1", "P1", "A", "k1")
        assertReceipt(secondReceipt, "P1", "A")
        assertNotEquals(firstReceipt, secondReceipt)
    }

    private fun assertReceipt(json: String, parcelId: String, pointId: String) {
        val expected = """{"confirmationId":"${confirmationId(json)}","parcelId":"$parcelId","pointId":"$pointId"}"""
        assertEquals(expected, json)
    }

    /** The ID is random, so it is taken from the response itself. */
    private fun confirmationId(json: String): String =
        Regex(""""confirmationId":"([^"]+)"""").find(json)?.groupValues?.get(1)
            ?: throw AssertionError("Expected a receipt but got $json")

    /** Expected responses are written as text, independently of the production encoder. */
    private companion object {
        const val A = """{"pointId":"A","meters":800}"""
        const val B = """{"pointId":"B","meters":800}"""
        const val C = """{"pointId":"C","meters":100}"""

        fun options(vararg points: String) = """{"options":[${points.joinToString(",")}]}"""

        fun pointFull(alternative: String) =
            """{"error":{"code":"POINT_FULL","message":"Pickup point is full. An alternative is available.",""" +
                """"alternative":$alternative}}"""

        const val PARCEL_NOT_FOUND =
            """{"error":{"code":"PARCEL_NOT_FOUND","message":"Parcel not found."}}"""
        const val INVALID_REQUEST_KEY =
            """{"error":{"code":"INVALID_REQUEST_KEY","message":"Request key must not be blank."}}"""
        const val REQUEST_KEY_CONFLICT =
            """{"error":{"code":"REQUEST_KEY_CONFLICT",""" +
                """"message":"Request key was already used with different inputs."}}"""
        const val PARCEL_ALREADY_REDIRECTED =
            """{"error":{"code":"PARCEL_ALREADY_REDIRECTED","message":"Parcel has already been redirected."}}"""
        const val PARCEL_NOT_ELIGIBLE =
            """{"error":{"code":"PARCEL_NOT_ELIGIBLE","message":"Parcel is not eligible for redirection."}}"""
        const val POINT_NOT_FOUND =
            """{"error":{"code":"POINT_NOT_FOUND","message":"Pickup point not found."}}"""
        const val POINT_NOT_ELIGIBLE =
            """{"error":{"code":"POINT_NOT_ELIGIBLE","message":"Pickup point cannot accept this parcel."}}"""
    }
}
