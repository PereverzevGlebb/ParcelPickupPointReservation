package org.example.parcelredirection.infrastructure

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.StreamReadFeature
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import org.example.parcelredirection.application.InitialData
import org.example.parcelredirection.domain.Parcel
import org.example.parcelredirection.domain.ParcelStatus
import org.example.parcelredirection.domain.PickupPoint
import java.io.IOException

/** The input data cannot be used to start a session. */
class InvalidDataException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Loads and validates the session data. Every problem with the data is reported as [InvalidDataException]. */
object ParcelDataLoader {

    private const val DEFAULT_RESOURCE = "parcels.json"

    private val strictJsonFactory = JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    fun load(resourceName: String = DEFAULT_RESOURCE): InitialData = parse(readResource(resourceName))

    internal fun parse(text: String): InitialData {
        checkSyntax(text)
        return deserialize(text).toInitialData()
    }

    private fun readResource(name: String): String =
        try {
            val stream = javaClass.getResourceAsStream("/$name")
                ?: throw InvalidDataException("Resource '$name' was not found on the classpath.")
            stream.use { it.readBytes() }.decodeToString(throwOnInvalidSequence = true)
        } catch (e: IOException) {
            throw InvalidDataException("Resource '$name' could not be read as UTF-8 text.", e)
        }

    /**
     * kotlinx.serialization does not check the syntax inside unknown fields and silently accepts duplicate keys,
     * so the whole text goes through a strict parser first. Empty text and a second root value pass this check
     * and are rejected by [deserialize].
     */
    private fun checkSyntax(text: String) {
        try {
            strictJsonFactory.createParser(text).use { parser ->
                while (parser.nextToken() != null) {
                    // Reading the tokens is the check itself.
                }
            }
        } catch (e: JsonProcessingException) {
            val position = e.location?.let { " at line ${it.lineNr}, column ${it.columnNr}" }.orEmpty()
            throw InvalidDataException("Invalid JSON$position: ${e.originalMessage}", e)
        }
    }

    private fun deserialize(text: String): ParcelDataFile =
        try {
            json.decodeFromString<ParcelDataFile>(text)
        } catch (e: IllegalArgumentException) {
            throw InvalidDataException("Invalid data structure: ${e.message}", e)
        }

    private fun ParcelDataFile.toInitialData(): InitialData {
        parcels.forEachIndexed { index, parcel ->
            val path = "parcels[$index]"
            requireNotBlank(parcel.id, "$path.id")
            requireNotBlank(parcel.owner, "$path.owner")
            requireNotBlank(parcel.country, "$path.country")
            requireNotNegative(parcel.grams, "$path.grams")
        }
        points.forEachIndexed { index, point ->
            val path = "points[$index]"
            requireNotBlank(point.id, "$path.id")
            requireNotBlank(point.country, "$path.country")
            requireNotNegative(point.maxGrams, "$path.maxGrams")
            requireNotNegative(point.slots, "$path.slots")
            requireNotNegative(point.meters, "$path.meters")
        }
        requireUniqueIds(parcels.map { it.id }, "parcels")
        requireUniqueIds(points.map { it.id }, "points")

        return InitialData(
            parcels = parcels.map { Parcel(it.id, it.owner, it.country, it.grams, it.status) },
            points = points.map { PickupPoint(it.id, it.country, it.maxGrams, it.slots, it.meters) },
        )
    }

    private fun requireNotBlank(value: String, path: String) {
        if (value.isBlank()) throw InvalidDataException("Field $path must not be blank.")
    }

    private fun requireNotNegative(value: Int, path: String) {
        if (value < 0) throw InvalidDataException("Field $path must not be negative, but was $value.")
    }

    private fun requireUniqueIds(ids: List<String>, arrayName: String) {
        val seen = mutableSetOf<String>()
        ids.firstOrNull { !seen.add(it) }?.let { id ->
            throw InvalidDataException("Array $arrayName contains duplicate id '$id'.")
        }
    }
}

// No default values: every field is required, and a missing one fails deserialization.

@Serializable
private data class ParcelDataFile(
    val parcels: List<ParcelDto>,
    val points: List<PickupPointDto>,
)

@Serializable
private data class ParcelDto(
    val id: String,
    val owner: String,
    val country: String,
    @Serializable(with = StrictIntSerializer::class) val grams: Int,
    val status: ParcelStatus,
)

@Serializable
private data class PickupPointDto(
    val id: String,
    val country: String,
    @Serializable(with = StrictIntSerializer::class) val maxGrams: Int,
    @Serializable(with = StrictIntSerializer::class) val slots: Int,
    @Serializable(with = StrictIntSerializer::class) val meters: Int,
)

/** Accepts only unquoted integer literals; the default serializer also accepts `"5"` and `1e3`. */
private object StrictIntSerializer : KSerializer<Int> {
    override val descriptor = PrimitiveSerialDescriptor("StrictInt", PrimitiveKind.INT)

    override fun deserialize(decoder: Decoder): Int {
        val element = (decoder as JsonDecoder).decodeJsonElement()
        return (element as? JsonPrimitive)
            ?.takeUnless { it.isString }
            ?.content
            ?.toIntOrNull()
            ?: throw SerializationException("Expected an integer between 0 and ${Int.MAX_VALUE}, but was $element")
    }

    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
}
