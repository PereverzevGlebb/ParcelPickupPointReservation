package org.example.parcelredirection.infrastructure

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.example.parcelredirection.TestData
import org.example.parcelredirection.application.ConfirmResult
import org.example.parcelredirection.application.FindOptionsResult
import org.example.parcelredirection.application.InitialData
import org.example.parcelredirection.application.RedirectionError
import org.example.parcelredirection.application.RedirectionService
import org.example.parcelredirection.domain.PointOption
import org.example.parcelredirection.domain.Receipt
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals

class ResponseJsonTest {

    private val expectedErrors: Map<RedirectionError, String> = mapOf(
        RedirectionError.ParcelNotFound to
            """{"error":{"code":"PARCEL_NOT_FOUND","message":"Parcel not found."}}""",
        RedirectionError.InvalidRequestKey to
            """{"error":{"code":"INVALID_REQUEST_KEY","message":"Request key must not be blank."}}""",
        RedirectionError.RequestKeyConflict to
            """{"error":{"code":"REQUEST_KEY_CONFLICT",""" +
            """"message":"Request key was already used with different inputs."}}""",
        RedirectionError.ParcelAlreadyRedirected to
            """{"error":{"code":"PARCEL_ALREADY_REDIRECTED","message":"Parcel has already been redirected."}}""",
        RedirectionError.ParcelNotEligible to
            """{"error":{"code":"PARCEL_NOT_ELIGIBLE","message":"Parcel is not eligible for redirection."}}""",
        RedirectionError.PointNotFound to
            """{"error":{"code":"POINT_NOT_FOUND","message":"Pickup point not found."}}""",
        RedirectionError.PointNotEligible to
            """{"error":{"code":"POINT_NOT_ELIGIBLE","message":"Pickup point cannot accept this parcel."}}""",
        RedirectionError.PointFull(PointOption("B", 800)) to
            """{"error":{"code":"POINT_FULL","message":"Pickup point is full. An alternative is available.",""" +
            """"alternative":{"pointId":"B","meters":800}}}""",
        RedirectionError.PointFull(alternative = null) to
            """{"error":{"code":"POINT_FULL",""" +
            """"message":"Pickup point is full. No other eligible pickup points remain.","alternative":null}}""",
    )

    @Test
    fun `found options keep their order`() {
        val result = FindOptionsResult.Found(listOf(PointOption("B", 800), PointOption("A", 900)))

        assertEquals(
            """{"options":[{"pointId":"B","meters":800},{"pointId":"A","meters":900}]}""",
            ResponseJson.encode(result),
        )
    }

    @Test
    fun `no options give an empty array`() {
        assertEquals("""{"options":[]}""", ResponseJson.encode(FindOptionsResult.Found(emptyList())))
    }

    @Test
    fun `receipt contains confirmation, parcel and point ids`() {
        assertEquals(
            """{"confirmationId":"R1","parcelId":"P1","pointId":"B"}""",
            ResponseJson.encode(ConfirmResult.Confirmed(Receipt("R1", "P1", "B"))),
        )
    }

    @TestFactory
    fun `every error has the specified form in both operations`(): List<DynamicTest> =
        expectedErrors.map { (error, expected) ->
            dynamicTest(error.toString()) {
                assertEquals(expected, ResponseJson.encode(ConfirmResult.Rejected(error)))
                assertEquals(expected, ResponseJson.encode(FindOptionsResult.Rejected(error)))
            }
        }

    @Test
    fun `expected errors cover every error type`() {
        assertEquals(
            RedirectionError::class.java.permittedSubclasses.toSet(),
            expectedErrors.keys.map { it.javaClass }.toSet<Class<*>>(),
        )
    }

    @Test
    fun `responses for unknown and other people's parcels are identical`() {
        val service = RedirectionService(InitialData(TestData.parcels, TestData.points))
        val expected = expectedErrors.getValue(RedirectionError.ParcelNotFound)

        listOf("P2", "P999").forEach { parcelId ->
            assertEquals(expected, ResponseJson.encode(service.findOptions("U1", parcelId)))
            assertEquals(expected, ResponseJson.encode(service.confirm("U1", parcelId, "A", "k")))
        }
    }

    @Test
    fun `special characters are escaped and survive parsing`() {
        val parcelId = "a\"b\\c\n\t\u0001"
        val pointId = "Київ-\uD83D\uDCE6"

        val json = ResponseJson.encode(ConfirmResult.Confirmed(Receipt("R1", parcelId, pointId)))

        assertEquals(
            """{"confirmationId":"R1","parcelId":"a\"b\\c\n\t\u0001","pointId":"Київ-""" + "\uD83D\uDCE6\"}",
            json,
        )
        val parsed = Json.parseToJsonElement(json).jsonObject
        assertEquals(parcelId, parsed.getValue("parcelId").jsonPrimitive.content)
        assertEquals(pointId, parsed.getValue("pointId").jsonPrimitive.content)
    }
}
