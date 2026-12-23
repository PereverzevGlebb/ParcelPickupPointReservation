package org.example.parcelredirection.cli

import org.example.parcelredirection.application.InitialData
import org.example.parcelredirection.application.RedirectionService
import org.example.parcelredirection.infrastructure.InvalidDataException
import org.example.parcelredirection.infrastructure.ParcelDataLoader
import java.io.BufferedReader
import java.nio.charset.Charset
import kotlin.system.exitProcess

private const val EXIT_OK = 0
private const val EXIT_INVALID_DATA = 1
private const val EXIT_INVALID_ARGUMENTS = 2

private class DemoStep(val description: String, val command: String)

/** The example from the original task. */
private val demoSteps = listOf(
    DemoStep("U1 looks for pickup points for P1", "find U1 P1"),
    DemoStep("U2 takes the last slot of A for P2", "confirm U2 P2 A k1"),
    DemoStep("U1 tries A and gets B as a suggestion", "confirm U1 P1 A k1"),
    DemoStep("U1 confirms B", "confirm U1 P1 B k1"),
    DemoStep("U1 retries after a simulated lost response and gets the same receipt", "confirm U1 P1 B k1"),
    DemoStep("B has one slot left", "slots"),
)

fun main(args: Array<String>) {
    // Without an explicit charset bufferedReader() would assume UTF-8 instead of the platform encoding.
    val input = System.`in`.bufferedReader(Charset.defaultCharset())
    exitProcess(run(args.toList(), input, System.out, System.err))
}

/** Returns the process exit code. */
internal fun run(
    args: List<String>,
    input: BufferedReader,
    out: Appendable,
    err: Appendable,
    loadData: () -> InitialData = ParcelDataLoader::load,
): Int {
    val runMode: (CommandLineInterface) -> Unit = when (args) {
        emptyList<String>(), listOf("demo") -> { cli -> runDemo(cli, out) }
        listOf("interactive") -> { cli -> runInteractive(cli, input, out) }
        else -> {
            val given = args.joinToString(" ")
            err.appendLine("Unknown arguments: $given. Supported modes: demo (default), interactive.")
            return EXIT_INVALID_ARGUMENTS
        }
    }
    val data = try {
        loadData()
    } catch (e: InvalidDataException) {
        err.appendLine("Cannot load parcel data. ${e.message}")
        return EXIT_INVALID_DATA
    }
    runMode(CommandLineInterface(RedirectionService(data)))
    return EXIT_OK
}

private fun runDemo(cli: CommandLineInterface, out: Appendable) {
    demoSteps.forEach { step ->
        out.appendLine("# ${step.description}")
        out.appendLine("> ${step.command}")
        out.appendLine(cli.execute(step.command))
        out.appendLine()
    }
}

/** Runs commands in one session until `exit` or the end of input. Blank lines are skipped. */
private fun runInteractive(cli: CommandLineInterface, input: BufferedReader, out: Appendable) {
    out.appendLine("Interactive session. Type 'exit' to finish. ${CommandLineInterface.HELP}")
    input.lineSequence()
        .map { it.trim() }
        .takeWhile { it != "exit" }
        .filter { it.isNotEmpty() }
        .forEach { out.appendLine(cli.execute(it)) }
}
