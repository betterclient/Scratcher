package dev.betterclient.scratcher.sugar

import dev.betterclient.scratcher.ast.Function
import dev.betterclient.scratcher.ast.parser.CompilationContext
import dev.betterclient.scratcher.optimize.TCallGraph
import dev.betterclient.scratcher.optimize.generateCallGraph
import dev.betterclient.scratcher.sugar.dispatch.DynamicDispatchHandler
import dev.betterclient.scratcher.sugar.lambda.LambdaDesugaring
import dev.betterclient.scratcher.sugar.loop.ContinueAndBreakDesugaring
import dev.betterclient.scratcher.sugar.loop.RepeatToWhile
import dev.betterclient.scratcher.sugar.loop.WhileConditionSafety
import dev.betterclient.scratcher.sugar.nullability.SafeNullOperations
import dev.betterclient.scratcher.sugar.other.CaseSensitiveEquals
import dev.betterclient.scratcher.sugar.other.SealedEnumDesugaring
import dev.betterclient.scratcher.sugar.other.ShortCircuit
import dev.betterclient.scratcher.sugar.other.StackTraces
import dev.betterclient.scratcher.sugar.`when`.WhenDesugaring

object Desugaring {
    private val sugar = listOf(
        CaseSensitiveEquals,

        RepeatToWhile,
        ContinueAndBreakDesugaring,
        WhileConditionSafety,

        SafeNullOperations,
        WhenDesugaring,
        LambdaDesugaring,

        SealedEnumDesugaring,
        DynamicDispatchHandler,

        ShortCircuit
    )

    fun apply(
        functions: MutableList<Function>,
        context: CompilationContext,
        runDynamicDispatch: Boolean = true
    ) {
        sugar.forEach { s ->
            val callGraph = generateCallGraph(functions)
            if (s is DynamicDispatchHandler) {
                if (!runDynamicDispatch) return@forEach
                s.apply(callGraph.keys.first(), callGraph, context)
                functions.addAll(CompilationContext.std.dynamicDispatchLib.functions)
                return@forEach
            }

            callGraph.keys.forEach { func ->
                s.apply(func, callGraph, context)
            }

            if (s is LambdaDesugaring) {
                functions.addAll(CompilationContext.std.lambdaLib.functions)
            }
        }
        context.generateGCNames()
    }

    fun applyDynamicDispatch(functions: MutableList<Function>, context: CompilationContext) {
        val callGraph = generateCallGraph(functions)
        DynamicDispatchHandler.apply(callGraph.keys.first(), callGraph, context)
        functions.addAll(CompilationContext.std.dynamicDispatchLib.functions)
        context.generateGCNames()
    }

    fun applyStackTraces(functions: List<Function>, context: CompilationContext) {
        val callGraph = generateCallGraph(functions)
        callGraph.keys.forEach { StackTraces.apply(it, callGraph, context) }
    }
}

abstract class CompilerSugar {
    abstract fun apply(func: Function, graph: TCallGraph, context: CompilationContext)
}