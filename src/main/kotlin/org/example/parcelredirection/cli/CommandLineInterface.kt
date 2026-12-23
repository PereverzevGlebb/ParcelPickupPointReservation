package org.example.parcelredirection.cli

import org.example.parcelredirection.application.RedirectionService
import org.example.parcelredirection.infrastructure.ResponseJson

/** Turns one command line into one response. Quoting belongs to this layer only; the service gets plain values. */
class CommandLineInterface(private val service: RedirectionService) {

    fun execute(line: String): String {
        val words = parseWords(line) ?: return USAGE
        val arguments = words.drop(1)
        return when (words.firstOrNull() to arguments.size) {
            "find" to 2 -> ResponseJson.encode(service.findOptions(arguments[0], arguments[1]))
            "confirm" to 4 ->
                ResponseJson.encode(service.confirm(arguments[0], arguments[1], arguments[2], arguments[3]))
            "slots" to 0 -> slots()
            else -> USAGE
        }
    }

    /** Shows points only: a snapshot is not protected by ownership checks, so parcels and receipts must stay hidden. */
    private fun slots(): String =
        service.snapshot().points.values
            .sortedBy { it.id }
            .joinToString(" ") { "${it.id}=${it.slots}" }

    /** Returns null if the quoting is invalid. */
    private fun parseWords(line: String): List<String>? {
        val words = mutableListOf<String>()
        for (match in WORD.findAll(line)) {
            val (quoted, plain, invalid) = match.destructured
            // Stop at once: searching on from every later quote would take quadratic time.
            if (invalid.isNotEmpty()) return null
            words += plain.ifEmpty { quoted.replace(ESCAPE, "$1") }
        }
        return words
    }

    companion object {
        /**
         * A quoted word, a plain word, or a character that fits neither, such as an unclosed quote.
         * The possessive `*+` avoids deep recursion on long arguments.
         */
        private val WORD = Regex(""""((?:[^"\\]|\\.)*+)"(?!\S)|([^\s"]+)(?!\S)|(\S)""")

        /** Only quotes and backslashes can be escaped; any other backslash is an ordinary character. */
        private val ESCAPE = Regex("""\\(["\\])""")

        val HELP = """
            Available commands:
              find <callerId> <parcelId>
              confirm <callerId> <parcelId> <pointId> <requestKey>
              slots
            Quote an argument that is empty or contains spaces: "request 123". Inside quotes use \" and \\.
        """.trimIndent()

        private val USAGE = "Invalid command. $HELP"
    }
}
