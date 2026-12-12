package familyhub.hubkit.client

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * The hub's JSON conventions (`fh:ios/HubKit/Sources/HubKit/Client/HubJSON.swift`, family-hub v1.11.0): UTF-8,
 * snake_case keys spelled out on each model (`@SerialName`, no naming strategy, so the keys of maps pass unchanged),
 * and RFC 3339 times. The hub answers times in UTC with milliseconds; any fraction (or none) and any offset is read.
 *
 * The reader is as strict as kotlinx.serialization allows: no lenient syntax, no comments, no trailing commas, no
 * special floating-point values, no coercion of `null` or of an unknown enum value to a default. Unknown keys are
 * ignored, as the Swift `Codable` models do. Where kotlinx.serialization is laxer than Foundation even so, HubKit
 * closes the gap itself: every text passes [StrictJson] (RFC 8259 syntax, no key twice) before it is read, and every
 * Boolean and Int field of a model reads through [StrictBoolean] and [StrictInt]. Bytes that are not UTF-8 are not
 * JSON.
 */
object HubJson {
    /** The configuration every body is read and written with. */
    @OptIn(ExperimentalSerializationApi::class)
    val json: Json = Json {
        // As deep as Foundation reads ([StrictJson.MAX_DEPTH]); kotlinx.serialization's own default is 400.
        maxNestingDepth = StrictJson.MAX_DEPTH
        // An error must never quote the body: it may hold a session token.
        exceptionsWithDebugInfo = false
        ignoreUnknownKeys = true
        isLenient = false
        coerceInputValues = false
        allowSpecialFloatingPointValues = false
        allowStructuredMapKeys = false
        allowTrailingComma = false
        allowComments = false
        explicitNulls = true
        encodeDefaults = true
        prettyPrint = false
    }

    /**
     * Decodes [body] as [strategy]. Throws [SerializationException] (an [IllegalArgumentException]) when the bytes are
     * not UTF-8 JSON of that shape.
     */
    fun <T> decode(strategy: DeserializationStrategy<T>, body: ByteArray): T {
        val text = utf8(body)
        StrictJson.check(text)
        return json.decodeFromString(strategy, text)
    }

    /** Parses [body] as any JSON value; throws [SerializationException] when it is not UTF-8 JSON. */
    fun parse(body: ByteArray): JsonElement = parse(utf8(body))

    /** Parses [text] as any JSON value; throws [SerializationException] when it is not JSON. */
    fun parse(text: String): JsonElement {
        StrictJson.check(text)
        return json.parseToJsonElement(text)
    }

    /**
     * The text of UTF-8 [body]; malformed bytes are an error, never a replacement character. A leading UTF-8 byte
     * order mark is dropped, as Foundation's `JSONDecoder` does.
     */
    fun utf8(body: ByteArray): String {
        val start = if (body.size >= 3 && body[0] == BOM0 && body[1] == BOM1 && body[2] == BOM2) 3 else 0
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body, start, body.size - start))
                .toString()
        } catch (e: CharacterCodingException) {
            throw SerializationException("the body is not UTF-8", e)
        }
    }

    private const val BOM0 = 0xEF.toByte()
    private const val BOM1 = 0xBB.toByte()
    private const val BOM2 = 0xBF.toByte()

    /** Formats a time as the hub does: RFC 3339 in UTC with milliseconds, `2026-12-08T16:40:00.000Z`. */
    fun formatTime(time: Instant): String {
        // Rounded down to the millisecond (`toEpochMilli` floors, also before 1970).
        val ms = time.toEpochMilli()
        val t =LocalDateTime.ofEpochSecond(Math.floorDiv(ms, 1000L), 0, ZoneOffset.UTC)
        return "%04d-%02d-%02dT%02d:%02d:%02d.%03dZ".format(
            t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute, t.second, Math.floorMod(ms, 1000L),
        )
    }

    /**
     * Parses an RFC 3339 time, `YYYY-MM-DDTHH:MM:SS[.fraction](Z|±HH:MM)` (`T` and `Z` in either case). Null for
     * anything else. Like the Swift parser, a day past the month's end rolls over and a leap second (`:60`) reads as
     * the next second; the fraction is kept to the nanosecond.
     */
    fun parseTime(s: String): Instant? {
        val b = s.encodeToByteArray()
        fun num(from: Int, n: Int): Int? {
            if (from + n > b.size) return null
            var v = 0
            for (i in from until from + n) {
                if (b[i] !in DIGIT_0..DIGIT_9) return null
                v = v * 10 + (b[i] - DIGIT_0)
            }
            return v
        }
        fun at(i: Int, c: Char) = i < b.size && b[i] == c.code.toByte()

        val year = num(0, 4) ?: return null
        if (!at(4, '-')) return null
        val month = num(5, 2) ?: return null
        if (!at(7, '-')) return null
        val day = num(8, 2) ?: return null
        if (!(at(10, 'T') || at(10, 't'))) return null
        val hour = num(11, 2) ?: return null
        if (!at(13, ':')) return null
        val minute = num(14, 2) ?: return null
        if (!at(16, ':')) return null
        val second = num(17, 2) ?: return null
        if (month !in 1..12 || day !in 1..31 || hour >= 24 || minute >= 60 || second >= 61) return null
        var i = 19
        var nanos = 0L
        if (at(i, '.')) {
            i++
            val start = i
            var scale = 100_000_000L
            while (i < b.size && b[i] in DIGIT_0..DIGIT_9) {
                nanos += (b[i] - DIGIT_0) * scale
                scale /= 10
                i++
            }
            if (i == start) return null
        }
        var offset = 0
        if (at(i, 'Z') || at(i, 'z')) {
            i++
        } else if (at(i, '+') || at(i, '-')) {
            val sign = if (at(i, '-')) -1 else 1
            val oh = num(i + 1, 2) ?: return null
            if (!at(i + 3, ':')) return null
            val om = num(i + 4, 2) ?: return null
            if (oh >= 24 || om >= 60) return null
            offset = sign * (oh * 3600 + om * 60)
            i += 6
        } else {
            return null
        }
        if (i != b.size) return null
        // Days past the month's end and second 60 roll over, as Foundation's Calendar does.
        val base = LocalDateTime.of(year, month, 1, hour, minute, 0)
            .plusDays((day - 1).toLong())
            .plusSeconds(second.toLong())
        return base.toInstant(ZoneOffset.UTC).minusSeconds(offset.toLong()).plusNanos(nanos)
    }

    private const val DIGIT_0 = '0'.code.toByte()
    private const val DIGIT_9 = '9'.code.toByte()
}

/** An [Instant] as an RFC 3339 string ([HubJson.parseTime], [HubJson.formatTime]). */
object InstantSerializer : KSerializer<Instant> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("familyhub.Instant", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): Instant {
        val s = decoder.decodeString()
        return HubJson.parseTime(s) ?: throw SerializationException("not an RFC 3339 time")
    }

    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(HubJson.formatTime(value))
}
