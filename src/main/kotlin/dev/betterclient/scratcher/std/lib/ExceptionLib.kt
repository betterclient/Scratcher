package dev.betterclient.scratcher.std.lib

import dev.betterclient.scratcher.ast.ASTFile
import dev.betterclient.scratcher.ast.InlineStandardLibFunction
import dev.betterclient.scratcher.ast.Parameter
import dev.betterclient.scratcher.ast.PrimitiveType
import dev.betterclient.scratcher.ast.StandardLibASTFunction
import dev.betterclient.scratcher.codegen.ScratchEditor
import dev.betterclient.scratcher.codegen.opcode.StopMode
import dev.betterclient.scratcher.std.dsl.compile
import dev.betterclient.scratcher.std.dsl.compileInline
import dev.betterclient.scratcher.std.dsl.concat
import dev.betterclient.scratcher.std.dsl.equals
import dev.betterclient.scratcher.std.dsl.sc

object ExceptionLib {
    lateinit var panic: StandardLibASTFunction
    lateinit var assertNonNull: StandardLibASTFunction
    lateinit var panicWithStackTrace: StandardLibASTFunction
    lateinit var assertWithStackTrace: StandardLibASTFunction

    lateinit var getStackTrace: StandardLibASTFunction
    lateinit var getStackTraceWS: InlineStandardLibFunction

    fun init(lib: ASTFile, editor: ScratchEditor) {
        panic = editor.compile(lib, "panic") {
            val message = arg("message", PrimitiveType.Str)
            control.stop(StopMode.OTHER_SCRIPTS_IN_SPRITE)
            sensing.ask(message)
            control.stop(StopMode.ALL)
        }

        panicWithStackTrace = editor.compile(lib, "panicWS", userAccessible = false) {
            val stackTrace = arg("stackTrace", PrimitiveType.Str)
            val message = arg("message", PrimitiveType.Str)

            control.stop(StopMode.OTHER_SCRIPTS_IN_SPRITE)
            sensing.ask(message.concat("\nStacktrace: \n".sc).concat(stackTrace))
            control.stop(StopMode.ALL)
        }

        assertNonNull = editor.compile(lib, "compiler@assertNonNull", userAccessible = false) {
            val value = arg("value", PrimitiveType.Integer)
            val errorMsg = arg("error", PrimitiveType.Str)
            val out = returnArg(PrimitiveType.Integer)

            control.ifElse(
                condition = value equals "null".sc,
                thenBlock = {
                    call(panic, errorMsg)
                },
                elseBlock = {
                    MemoryLib.heap[out] = value
                }
            )
        }

        assertWithStackTrace = editor.compile(lib, "compiler@assertNonNullWS", userAccessible = false) {
            val stackTrace = arg("stacktrace", PrimitiveType.Str)
            val value = arg("value", PrimitiveType.Integer)
            val errorMsg = arg("error", PrimitiveType.Str)
            val out = returnArg(PrimitiveType.Integer)

            control.ifElse(
                condition = value equals "null".sc,
                thenBlock = {
                    call(panicWithStackTrace, stackTrace.concat("\ncompiler@assertNonNull".sc), errorMsg)
                },
                elseBlock = {
                    MemoryLib.heap[out] = value
                }
            )
        }

        getStackTrace = editor.compile(lib, "getStackTrace") {
            val returnArg = returnArg(PrimitiveType.Str)
            MemoryLib.heap[returnArg] = "Stack traces are disabled!".sc
        }

        getStackTraceWS = compileInline(
            lib,
            "getStackTraceWS",
            parameters = mutableListOf(Parameter("stackTrace", PrimitiveType.Str)),
            returnType = PrimitiveType.Str,
            userAccessible = false
        ) {
            it[0]
        }
    }
}