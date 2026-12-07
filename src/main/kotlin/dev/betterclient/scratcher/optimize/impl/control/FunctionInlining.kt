package dev.betterclient.scratcher.optimize.impl.control

import dev.betterclient.scratcher.cli.OptimizationMode
import dev.betterclient.scratcher.ast.*
import dev.betterclient.scratcher.ast.Function
import dev.betterclient.scratcher.ast.parser.CompilationContext
import dev.betterclient.scratcher.getUniqueName
import dev.betterclient.scratcher.optimize.*
import org.antlr.v4.kotlinruntime.ast.Position
import java.math.BigInteger
import java.util.IdentityHashMap

object FunctionInlining : Optimization("Function inlining") {
    override fun apply(
        func: Function,
        graph: TCallGraph,
        context: CompilationContext
    ): Boolean {
        if (context.isPreOptimize || context.options.performance.optimizationMode != OptimizationMode.AGGRESSIVE) {
            return false
        }

        val eligible = InlineEligibility.findEligible(func, graph)

        var modified = false
        visit(func, object : ASTVisitor() {
            override fun visitCallExpression(func: Function, args: List<Expression>, position: Position?): Expression {
                if (eligible.contains(func) && args.size == func.parameters.size) {
                    modified = true
                    val out = inline(func, args, position)
                    return out
                }

                return super.visitCallExpression(func, args, position)
            }
        })
        return modified
    }

    fun inline(func: Function, args: List<Expression>, position: Position? = null): Expression {
        val prepend = mutableListOf<Statement>()

        //put args in variables (this will be inlined in later optimizations if only used once)
        val argVars = IdentityHashMap<Parameter, LocalVariable>().apply {
            func.parameters.forEach {
                put(it, LocalVariable("FunctionInlining@${it.name}${getUniqueName()}", it.type))
            }
        }
        args.forEachIndexed { index, arg ->
            prepend.add(VariableStatement(arg, argVars[func.parameters[index]]!!, arg.position))
        }
        val returnVar = LocalVariable("FunctionInlining@${func.name}@return${getUniqueName()}", func.returnType)
        if (func.returnType != PrimitiveType.Void) {
            prepend.add(VariableStatement(null, returnVar, null))
        }
        val hasReturned = LocalVariable("FunctionInlining@${func.name}@hasReturned${getUniqueName()}", PrimitiveType.Bool)
        prepend.add(VariableStatement(BooleanLiteral(false, null), hasReturned, null))

        //returns are something...
        val out = visitCopy(func, EarlyReturnRewriter(hasReturned))
        visit(out, object : ASTVisitor() {
            override fun visitParameterExpression(parameter: Parameter, position: Position?): Expression {
                return LocalVariableExpression(argVars[parameter]!!, position)
            }

            override fun visitReturnStatement(expression: Expression?, position: Position?): Statement? {
                expression?.let {
                    return LocalVariableAssignmentStatement(returnVar, it, position)
                }
                return null
            }

            override fun visitExpressionStatement(expression: Expression, position: Position?): Statement? {
                if (expression is CallExpression && expression.func.sourceAST == CompilationContext.std.typeChecker) return null

                return super.visitExpressionStatement(expression, position)
            }
        })
        prepend.addAll(out.code)

        return StatementExpression(
            statements = prepend,
            expression = if (func.returnType == PrimitiveType.Void) NullExpression else LocalVariableExpression(returnVar, position),
            position = position
        )
    }
}

object InlineEligibility {
    fun findEligible(targetFunc: Function, graph: TCallGraph): List<Function> {
        val costs = mutableMapOf<Function, BigInteger>() //need big integer to not overflow when we hit a recursive function and try to inline it!
        visit(targetFunc, object : ASTVisitor() {
            override fun visitCallExpression(func: Function, args: List<Expression>, position: Position?): Expression {
                costs[func] = (costs[func]?: 0.toBigInteger()) + calculateCost(targetFunc, func, graph).toBigInteger()

                return super.visitCallExpression(func, args, position)
            }
        })

        return costs.filter { (_, cost) -> cost <= 5000.toBigInteger() }.keys.toList().filter { it !is StandardLibASTFunction && it !is InlineStandardLibFunction }
    }

    private fun calculateCost(func: Function, targetFunc: Function, graph: TCallGraph): Int {
        var currentCost = 0

        //do not inline
        if (targetFunc.name == "markTopLevels" && targetFunc.sourceAST == CompilationContext.std.gc) return Int.MAX_VALUE
        if (targetFunc.sourceAST == CompilationContext.std.typeChecker) return Int.MAX_VALUE
        if (targetFunc.sourceAST == CompilationContext.std.refCountGC) return Int.MAX_VALUE
        if (targetFunc.export) return Int.MAX_VALUE
        if (OptimizationUtils.isRecursive(targetFunc, graph)) return Int.MAX_VALUE

        val hasSingleReturnNonVoid = targetFunc.returnType != PrimitiveType.Void &&
                countReturns(targetFunc.code) == 1

        if (!func.warp && targetFunc.warp) return Int.MAX_VALUE

        visit(targetFunc, object : ASTVisitor() {
            override fun shouldVisitCodeBlock(block: CodeBlock) = VisitMode.READ_ONLY
            override fun visitReturnStatement(expression: Expression?, position: Position?): Statement? {
                currentCost += if (hasSingleReturnNonVoid) 50 else 600
                return super.visitReturnStatement(expression, position)
            }

            override fun visitWhileStatement(condition: Expression, block: CodeBlock, position: Position?): Statement? {
                currentCost += 300
                return super.visitWhileStatement(condition, block, position)
            }

            override fun visitIfStatement(condition: Expression, thenBlock: CodeBlock, position: Position?): Statement? {
                currentCost += 50
                return super.visitIfStatement(condition, thenBlock, position)
            }

            override fun visitIfElseStatement(
                condition: Expression,
                thenBlock: CodeBlock,
                elseBlock: CodeBlock,
                position: Position?
            ): Statement? {
                currentCost += 100
                return super.visitIfElseStatement(condition, thenBlock, elseBlock, position)
            }

            override fun visitExpr(expression: Expression) {
                currentCost += 20
            }

            override fun visitStatement(statement: Statement) {
                currentCost += 50
            }

            override fun visitVariableStatement(defaultValue: Expression?, variable: LocalVariable, position: Position?): Statement? {
                currentCost += 100
                return super.visitVariableStatement(defaultValue, variable, position)
            }

            override fun visitCallExpression(func: Function, args: List<Expression>, position: Position?): Expression {
                if (func.sourceAST == CompilationContext.std.typeChecker) return super.visitCallExpression(func, args, position)

                currentCost += when (func) {
                    is InlineStandardLibFunction -> 100
                    is StandardLibASTFunction -> 20
                    else -> 20
                }

                return super.visitCallExpression(func, args, position)
            }

            override fun visitNonNullAssertExpression(expression: Expression, position: Position?): Expression {
                currentCost += 100
                return super.visitNonNullAssertExpression(expression, position)
            }

            override fun visitNonNullOrElseExpression(operand1: Expression, operand2: Expression, position: Position?): Expression {
                currentCost += 200

                return super.visitNonNullOrElseExpression(operand1, operand2, position)
            }

            override fun visitCodeBlock(block: CodeBlock): CodeBlock {
                val before = currentBlock
                currentBlock = block
                for (stmt in block.code) {
                    if (stmt is ExpressionStatement &&
                        stmt.expression is CallExpression &&
                        stmt.expression.func.sourceAST == CompilationContext.std.typeChecker
                    ) {
                        continue
                    }
                    visitStatementWithBuffer(stmt)
                }
                currentBlock = before
                return block
            }
        })

        return currentCost
    }

    private fun countReturns(block: CodeBlock): Int {
        var count = 0
        visit(block, object : ASTVisitor() {
            override fun shouldVisitCodeBlock(block: CodeBlock): VisitMode {
                return VisitMode.READ_ONLY
            }

            override fun visitReturnStatement(expression: Expression?, position: Position?): Statement? {
                count++
                return super.visitReturnStatement(expression, position)
            }
        })
        return count
    }
}

class EarlyReturnRewriter(
    val hasReturned: LocalVariable
) : ASTVisitor() {

    override fun shouldVisitCodeBlock(block: CodeBlock): VisitMode {
        return VisitMode.COPY
    }

    override fun visitCodeBlock(block: CodeBlock): CodeBlock {
        val mode = shouldVisitCodeBlock(block)
        if (mode != VisitMode.COPY) {
            return super.visitCodeBlock(block)
        }

        val visitedBlock = super.visitCodeBlock(block)

        val processed = sequentiallyWrap(visitedBlock.code)
        visitedBlock.code.clear()
        visitedBlock.code.addAll(processed)

        return visitedBlock
    }

    private fun sequentiallyWrap(statements: List<Statement>): List<Statement> {
        val rewrittenStatements = mutableListOf<Statement>()
        var hasPossibleReturnBefore = false
        val currentDeferred = mutableListOf<Statement>()

        for (stmt in statements) {
            if (hasPossibleReturnBefore) {
                currentDeferred.add(stmt)
            } else {
                rewrittenStatements.add(stmt)
                if (containsHasReturnedSet(stmt)) {
                    hasPossibleReturnBefore = true
                }
            }
        }

        if (currentDeferred.isNotEmpty()) {
            val processedDeferred = sequentiallyWrap(currentDeferred)
            val innerBlock = CodeBlock(processedDeferred.toMutableList())
            val condition = UnaryExpression(UnaryOperator.NOT, LocalVariableExpression(hasReturned, null), null)
            rewrittenStatements.add(IfStatement(condition, innerBlock, null))
        }

        return rewrittenStatements
    }

    override fun visitReturnStatement(expression: Expression?, position: Position?): Statement {
        val list = mutableListOf<Statement>()
        list.add(ReturnStatement(expression?.let { visit(it) }, position))
        list.add(LocalVariableAssignmentStatement(hasReturned, BooleanLiteral(true, null), null))
        return CompositeStatement(list, position)
    }

    override fun visitWhileStatement(condition: Expression, block: CodeBlock, position: Position?): Statement {
        val visited = super.visitWhileStatement(condition, block, position) as WhileStatement
        if (containsHasReturnedSet(visited.block)) {
            val loopCondition = BinaryExpression(
                visited.condition,
                BinaryOperator.AND,
                UnaryExpression(UnaryOperator.NOT, LocalVariableExpression(hasReturned, null), null),
                visited.condition.position
            )
            return WhileStatement(loopCondition, visited.block, position)
        }
        return visited
    }

    private fun containsHasReturnedSet(statement: Statement): Boolean {
        return when (statement) {
            is LocalVariableAssignmentStatement -> statement.variable == hasReturned
            is VariableStatement -> statement.variable == hasReturned
            is IfStatement -> containsHasReturnedSet(statement.thenBlock)
            is IfElseStatement -> containsHasReturnedSet(statement.thenBlock) || containsHasReturnedSet(statement.elseBlock)
            is WhileStatement -> containsHasReturnedSet(statement.block)
            is RepeatStatement -> containsHasReturnedSet(statement.block)
            is CompositeStatement -> statement.statements.any { containsHasReturnedSet(it) }
            else -> false
        }
    }

    private fun containsHasReturnedSet(block: CodeBlock): Boolean {
        return block.code.any { containsHasReturnedSet(it) }
    }
}