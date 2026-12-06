package dev.betterclient.scratcher.sugar.other

import dev.betterclient.scratcher.ast.*
import dev.betterclient.scratcher.ast.Function
import dev.betterclient.scratcher.ast.parser.CompilationContext
import dev.betterclient.scratcher.optimize.ASTVisitor
import dev.betterclient.scratcher.optimize.TCallGraph
import dev.betterclient.scratcher.optimize.visit
import dev.betterclient.scratcher.std.lib.ExceptionLib
import dev.betterclient.scratcher.sugar.CompilerSugar
import org.antlr.v4.kotlinruntime.ast.Position

object StackTraces : CompilerSugar() {
    override fun apply(
        func: Function,
        graph: TCallGraph,
        context: CompilationContext
    ) {
        if(!CompilationContext.options.experimental.stackTraces) return

        val param = Parameter("compiler@stackTrace", PrimitiveType.Str)
        func.parameters.add(0, param)

        fun getFuncPair(lib: ASTFile, name: String): Pair<Function, Function> {
            val from = lib.functions.find { it.name == name }!!
            val to = lib.functions.find { it.name == "${name}WS" }!!

            return from to to
        }

        val rewriteFuncs = mapOf(
            ExceptionLib.panic to ExceptionLib.panicWithStackTrace,
            ExceptionLib.assertNonNull to ExceptionLib.assertWithStackTrace,
            ExceptionLib.getStackTrace to ExceptionLib.getStackTraceWS,

            getFuncPair(CompilationContext.std.castLib, "toInt"),
            getFuncPair(CompilationContext.std.castLib, "toFloat"),
            getFuncPair(CompilationContext.std.castLib, "toChar"),
            getFuncPair(CompilationContext.std.castLib, "toBool"),

            getFuncPair(CompilationContext.std.arrayInternalLib, "replace"),
            getFuncPair(CompilationContext.std.arrayInternalLib, "itemAt")
        )

        val expr: (Position?) -> Expression = {
            val location = if (it != null) "${it.start.line}:${it.start.column}" else "Unknown"

            val stackTraceLine = if (func.isEventListener) {
                "\nEventListener ${func.sourceAST.simplePath}@$location"
            } else {
                "\n${func.sourceAST.simplePath}::${func.name}@$location"
            }

            ConcatExpression(
                ParameterExpression(param, null),
                StringLiteral(stackTraceLine, null),
                null
            )
        }

        visit(func, object : ASTVisitor() {
            override fun visitCallExpression(func: Function, args: List<Expression>, position: Position?): Expression {
                //bypass for stdlib functions!
                rewriteFuncs[func]?.let { replacement ->
                    return CallExpression(replacement, listOf(expr(position)) + args, position)
                }

                //will we visit this function in the near future
                if (!(graph.containsKey(func) && func !is StandardLibASTFunction && func !is InlineStandardLibFunction)) {
                    return super.visitCallExpression(func, args, position)
                }

                return CallExpression(func, listOf(expr(position)) + args, position)
            }
        })
    }
}