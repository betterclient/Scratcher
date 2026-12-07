package dev.betterclient.scratcher.sugar.dispatch

import dev.betterclient.scratcher.ast.*
import dev.betterclient.scratcher.ast.Function
import dev.betterclient.scratcher.ast.parser.CompilationContext
import dev.betterclient.scratcher.getUniqueName
import dev.betterclient.scratcher.optimize.ASTVisitor
import dev.betterclient.scratcher.optimize.TCallGraph
import dev.betterclient.scratcher.optimize.visit
import dev.betterclient.scratcher.sugar.CompilerSugar
import org.antlr.v4.kotlinruntime.ast.Position
import java.math.BigInteger

object DynamicDispatchHandler : CompilerSugar() {
    override fun apply(func: Function, graph: TCallGraph, context: CompilationContext) {
        val literals = mutableListOf<Function>()
        val dynamicTypes = mutableSetOf<FunctionType>()
        graph.keys.forEach { collectDynamicCalls(it, literals, dynamicTypes) }
        val literalIds = literals.withIndex().associate { (index, literal) -> literal to index }
        val dispatchers = dynamicTypes.associateWith { type ->
            val targets = literals.filter { FunctionType.from(it).isAssignable(type) }
            if (targets.isEmpty()) {
                throw GeneralCompilerException("No function literal found for dynamic signature: $type")
            }
            createDispatcher(type, targets, literalIds)
        }

        graph.keys.forEach {
            rewriteToUseDispatcher(it, dispatchers, literalIds)
        }
    }

    private fun rewriteToUseDispatcher(
        func: Function,
        dispatchers: Map<FunctionType, DispatcherConfig>,
        literalIds: Map<Function, Int>
    ) {
        visit(func, object : ASTVisitor() {
            override fun visitDynamicCallExpression(
                function: Expression,
                args: List<Expression>,
                type: FunctionType,
                position: Position?
            ): Expression {
                val dispatcher = dispatchers[type]
                    ?: throw GeneralCompilerException("No dynamic dispatch target found for signature: $type")

                return CallExpression(
                    func = dispatcher.dispatcher,
                    arguments = listOf(function) + args,
                    position = position
                )
            }

            override fun visitFunctionLiteral(func: Function, position: Position?): Expression {
                return IntLiteral(literalIds[func]!!.toBigInteger(), position)
            }
        })
    }

    private fun createDispatcher(
        func: FunctionType,
        literals: List<Function>,
        literalIds: Map<Function, Int>
    ): DispatcherConfig {
        val args = func.parameterTypes.mapIndexed { i, it -> Parameter("par$i", it) }
        val pars = listOf(Parameter("funcIndex", PrimitiveType.Integer)) + args

        return DispatcherConfig(
            dispatcher = Function(
                "dispatcher$${getUniqueName()}",
                parameters = pars.toMutableList(),
                returnType = func.returnType,
                sourceAST = CompilationContext.std.dynamicDispatchLib,
                export = false,
                warp = true,
                private = false,
                operator = false,
                code = CodeBlock().also {
                    it.code.addAll(generateTree(
                        literals,
                        pars[0],
                        args,
                        literalIds
                    ))
                }
            ).also {
                CompilationContext.std.dynamicDispatchLib.functions.add(it)
            },
        )
    }

    private fun collectDynamicCalls(
        func: Function,
        literals: MutableList<Function>,
        dynamicTypes: MutableSet<FunctionType>
    ) {
        visit(func, object : ASTVisitor() {
            override fun visitFunctionLiteral(func: Function, position: Position?): Expression {
                if (func !in literals) literals.add(func)
                return super.visitFunctionLiteral(func, position)
            }

            override fun visitDynamicCallExpression(
                function: Expression,
                args: List<Expression>,
                type: FunctionType,
                position: Position?
            ): Expression {
                dynamicTypes.add(type)
                return super.visitDynamicCallExpression(function, args, type, position)
            }
        })
    }

    private fun generateTree(
        literals: List<Function>,
        indexToFind: Parameter,
        args: List<Parameter>,
        literalIds: Map<Function, Int>,
        lo: BigInteger = 0.toBigInteger(),
        hi: BigInteger = literals.lastIndex.toBigInteger()
    ): List<Statement> {
        if (lo == hi) {
            val call = CallExpression(
                literals[lo.toInt()],
                args.map { ParameterExpression(it, null) },
                null
            )
            return if (literals[lo.toInt()].returnType == PrimitiveType.Void) {
                listOf(
                    ExpressionStatement(call, null),
                    ReturnStatement(null, null)
                )
            } else {
                listOf(
                    ReturnStatement(call, null)
                )
            }
        }

        val mid = (lo + hi) / BigInteger.TWO

        return listOf(
            IfElseStatement(
                condition = BinaryExpression(
                    left = ParameterExpression(indexToFind, null),
                    right = IntLiteral(literalIds[literals[mid.toInt()]]!!.toBigInteger(), null),
                    operator = BinaryOperator.LESS_EQUAL,
                    position = null
                ),
                thenBlock = CodeBlock().also {
                    it.code.addAll(generateTree(literals, indexToFind, args, literalIds, lo, mid))
                },
                elseBlock = CodeBlock().also {
                    it.code.addAll(generateTree(literals, indexToFind, args, literalIds, mid + BigInteger.ONE, hi))
                },
                position = null
            )
        )
    }

    data class DispatcherConfig(
        val dispatcher: Function
    )
}