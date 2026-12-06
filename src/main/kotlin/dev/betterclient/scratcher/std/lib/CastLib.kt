package dev.betterclient.scratcher.std.lib

import dev.betterclient.scratcher.ast.ASTFile
import dev.betterclient.scratcher.ast.Parameter
import dev.betterclient.scratcher.ast.PrimitiveType
import dev.betterclient.scratcher.ast.parser.CompilationContext
import dev.betterclient.scratcher.codegen.ScratchEditor
import dev.betterclient.scratcher.codegen.opcode.MathOp
import dev.betterclient.scratcher.std.dsl.*

object CastLib {
    fun init(lib: ASTFile, editor: ScratchEditor) {
        editor.compile(lib, "toFloatOrDefault") {
            val str = arg("str", PrimitiveType.Str)
            val fallback = arg("fallback", PrimitiveType.Float)
            val returnArg = returnArg(PrimitiveType.Float)

            control.ifElse(
                condition = (str * 1.sc) equals str, //we can't actually use isNumber here because we don't have a stack
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    MemoryLib.heap[returnArg] = fallback
                }
            )
        }

        editor.compile(lib, "toFloat") {
            val str = arg("str", PrimitiveType.Str)
            val returnArg = returnArg(PrimitiveType.Float)

            control.ifElse(
                condition = (str * 1.sc) equals str,
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    call(ExceptionLib.panic, "Not a float!".sc)
                }
            )
        }

        editor.compile(lib, "toIntOrDefault") {
            val str = arg("str", PrimitiveType.Str)
            val fallback = arg("fallback", PrimitiveType.Integer)
            val returnArg = returnArg(PrimitiveType.Integer)

            control.ifElse(
                condition = ((str * 1.sc) equals str) and (str.math(MathOp.FLOOR) equals str),
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    MemoryLib.heap[returnArg] = fallback
                }
            )
        }

        editor.compile(lib, "toInt") {
            val str = arg("str", PrimitiveType.Str)
            val returnArg = returnArg(PrimitiveType.Integer)

            control.ifElse(
                condition = ((str * 1.sc) equals str) and (str.math(MathOp.FLOOR) equals str),
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    call(ExceptionLib.panic, "Not an integer!".sc)
                }
            )
        }

        editor.compile(lib, "toBoolOrDefault") {
            val str = arg("str", PrimitiveType.Str)
            val fallback = boolArg("fallback")
            val returnArg = returnArg(PrimitiveType.Bool)

            control.ifElse(
                condition = (str equals "true".sc) or (str equals "false".sc),
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    MemoryLib.heap[returnArg] = fallback
                }
            )
        }

        editor.compile(lib, "toBool") {
            val str = arg("str", PrimitiveType.Str)
            val returnArg = returnArg(PrimitiveType.Bool)

            control.ifElse(
                condition = (str equals "true".sc) or (str equals "false".sc),
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    call(ExceptionLib.panic, "Not a boolean!".sc)
                }
            )
        }

        editor.compile(lib, "toChar") {
            val str = arg("str", PrimitiveType.Str)
            val returnArg = returnArg(PrimitiveType.Char)

            control.ifElse(
                condition = str.length equals 1.sc,
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    call(ExceptionLib.panic, "Not a char!".sc)
                }
            )
        }


        editor.compile(lib, "toCharOrDefault") {
            val str = arg("str", PrimitiveType.Str)
            val fallback = arg("fallback", PrimitiveType.Char)
            val returnArg = returnArg(PrimitiveType.Char)

            control.ifElse(
                condition = str.length equals 1.sc,
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    MemoryLib.heap[returnArg] = fallback
                }
            )
        }

        if (CompilationContext.options.experimental.stackTraces)
            initStackTraceVariants(lib, editor)

        compileInline(
            lib,
            "toStr",
            parameters = mutableListOf(Parameter("value", PrimitiveType.Float)),
            returnType = PrimitiveType.Str,
        ) { args ->
            args[0] //just return the str
        }

        compileInline(
            lib,
            "toStr",
            parameters = mutableListOf(Parameter("value", PrimitiveType.Bool)),
            returnType = PrimitiveType.Str,
        ) { args ->
            args[0]
        }

        compileInline(
            lib,
            "toStr",
            parameters = mutableListOf(Parameter("value", PrimitiveType.Char)),
            returnType = PrimitiveType.Str,
        ) { args ->
            args[0]
        }
    }

    fun initStackTraceVariants(lib: ASTFile, editor: ScratchEditor) {
        fun CodeBuilder.panicWithStackTrace(stackTrace: DSLExpression, text: String, funcName: String) {
            call(ExceptionLib.panicWithStackTrace, stackTrace.concat("\ncast::${funcName}".sc), text.sc)
        }

        editor.compile(lib, "toFloatWS", userAccessible = false) {
            val stacktrace = arg("stacktrace", PrimitiveType.Str)
            val str = arg("str", PrimitiveType.Str)
            val returnArg = returnArg(PrimitiveType.Float)

            control.ifElse(
                condition = (str * 1.sc) equals str,
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    panicWithStackTrace(stacktrace, "Not a float!", "toFloat")
                }
            )
        }

        editor.compile(lib, "toIntWS", userAccessible = false) {
            val stacktrace = arg("stacktrace", PrimitiveType.Str)
            val str = arg("str", PrimitiveType.Str)
            val returnArg = returnArg(PrimitiveType.Integer)

            control.ifElse(
                condition = ((str * 1.sc) equals str) and (str.math(MathOp.FLOOR) equals str),
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    panicWithStackTrace(stacktrace, "Not an integer!", "toInt")
                }
            )
        }

        editor.compile(lib, "toBoolWS", userAccessible = false) {
            val stacktrace = arg("stacktrace", PrimitiveType.Str)
            val str = arg("str", PrimitiveType.Str)
            val returnArg = returnArg(PrimitiveType.Bool)

            control.ifElse(
                condition = (str equals "true".sc) or (str equals "false".sc),
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    panicWithStackTrace(stacktrace, "Not a boolean!", "toBool")
                }
            )
        }

        editor.compile(lib, "toCharWS", userAccessible = false) {
            val stacktrace = arg("stacktrace", PrimitiveType.Str)
            val str = arg("str", PrimitiveType.Str)
            val returnArg = returnArg(PrimitiveType.Char)

            control.ifElse(
                condition = str.length equals 1.sc,
                thenBlock = {
                    MemoryLib.heap[returnArg] = str
                },
                elseBlock = {
                    panicWithStackTrace(stacktrace, "Not a char!", "toChar")
                }
            )
        }
    }
}