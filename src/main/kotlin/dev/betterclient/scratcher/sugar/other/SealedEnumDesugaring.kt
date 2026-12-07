package dev.betterclient.scratcher.sugar.other

import dev.betterclient.scratcher.ast.*
import dev.betterclient.scratcher.ast.Function
import dev.betterclient.scratcher.ast.parser.CompilationContext
import dev.betterclient.scratcher.ast.parser.ExpressionTypes
import dev.betterclient.scratcher.getUniqueName
import dev.betterclient.scratcher.optimize.ASTVisitor
import dev.betterclient.scratcher.optimize.TCallGraph
import dev.betterclient.scratcher.optimize.visit
import dev.betterclient.scratcher.std.lib.ExceptionLib
import dev.betterclient.scratcher.std.lib.MemoryLib
import dev.betterclient.scratcher.sugar.CompilerSugar
import org.antlr.v4.kotlinruntime.ast.Position

object SealedEnumDesugaring : CompilerSugar() {
    override fun apply(func: Function, graph: TCallGraph, context: CompilationContext) {
        visit(func, object : ASTVisitor() {
            override fun visitCheckSealedEnumTypeExpression(
                expr: Expression,
                targetVariant: Struct,
                sealedEnum: SealedEnum,
                tag: Int,
                position: Position?
            ): Expression {
                val visitedExpr = visit(expr)
                val tagOffset = if (CompilationContext.options.gc.refCountGC) 1 else 0
                val tagHeap = TemporaryHeapGetExpression(
                    index = if (tagOffset == 0) visitedExpr
                    else BinaryExpression(visitedExpr, BinaryOperator.ADD, IntLiteral(tagOffset.toBigInteger(), position), position),
                    type = null,
                    position = position
                )
                return BinaryExpression(tagHeap, BinaryOperator.EQUAL, IntLiteral(tag.toBigInteger(), position), position)
            }

            override fun visitSealedEnumCastExpression(
                expr: Expression,
                targetVariant: Struct,
                sealedEnum: SealedEnum,
                tag: Int,
                safe: Boolean,
                position: Position?
            ): Expression {
                val visitedExpr = visit(expr)
                val tagOffset = if (CompilationContext.options.gc.refCountGC) 1 else 0
                val ptrOffset = tagOffset + 1
                val enumValue = LocalVariable(
                    "sealedEnumCast@${getUniqueName()}",
                    ExpressionTypes.getExpressionType(visitedExpr)
                )
                val enumValueExpression = LocalVariableExpression(enumValue, position)
                val tagExpression = TemporaryHeapGetExpression(
                    index = BinaryExpression(enumValueExpression, BinaryOperator.ADD, IntLiteral(tagOffset.toBigInteger(), position), position),
                    type = null,
                    position = position
                )

                if (safe) {
                    val outValue = LocalVariable("sealedEnumCast@${getUniqueName()}", targetVariant.type.asNullable())

                    return StatementExpression(
                        statements = listOf(
                            VariableStatement(visitedExpr, enumValue, position),
                            VariableStatement(NullExpression, outValue, position),
                            IfStatement(
                                condition = BinaryExpression(
                                    tagExpression,
                                    BinaryOperator.EQUAL,
                                    IntLiteral(tag.toBigInteger(), position),
                                    position
                                ),
                                thenBlock = CodeBlock().also {
                                    it.code.add(
                                        LocalVariableAssignmentStatement(
                                            variable = outValue,
                                            assignment = TemporaryHeapGetExpression(
                                                index = BinaryExpression(enumValueExpression, BinaryOperator.ADD, IntLiteral(ptrOffset.toBigInteger(), position), position),
                                                type = targetVariant.type,
                                                position = position
                                            ),
                                            position = position
                                        )
                                    )
                                },
                                position = position
                            )
                        ),
                        expression = LocalVariableExpression(outValue, position),
                        position = position
                    )
                }

                fun panic(message: String) = ExpressionStatement(
                    CallExpression(
                        func = ExceptionLib.panic,
                        arguments = listOf(StringLiteral(message, position)),
                        position = position
                    ),
                    position
                )

                val castFailure = CodeBlock()
                if (CompilationContext.options.obfuscation.enabled) {
                    castFailure.code.add(panic("Scratcher runtime error: Cast"))
                } else if (CompilationContext.options.detailedSealedCasts) {
                    var nextFailure = castFailure
                    sealedEnum.types.forEachIndexed { index, variant ->
                        val elseBlock = CodeBlock()
                        val variantTag = if (variant.parameters.isEmpty()) -index - 1 else index
                        nextFailure.code.add(
                            IfElseStatement(
                                condition = BinaryExpression(
                                    tagExpression,
                                    BinaryOperator.EQUAL,
                                    IntLiteral(variantTag.toBigInteger(), position),
                                    position
                                ),
                                thenBlock = CodeBlock().also {
                                    it.code.add(panic(
                                        "Scratcher runtime error: Type error when casting to: ${targetVariant.sourceAST.simplePath}::${targetVariant.name}, found: ${variant.sourceAST.simplePath}::${variant.name}"
                                    ))
                                },
                                elseBlock = elseBlock,
                                position = position
                            )
                        )
                        nextFailure = elseBlock
                    }
                    nextFailure.code.add(panic(
                        "Scratcher runtime error: Type error when casting to: ${targetVariant.sourceAST.simplePath}::${targetVariant.name}, found: unknown"
                    ))
                } else {
                    castFailure.code.add(panic(
                        "Scratcher runtime error: Type error when casting to: ${targetVariant.sourceAST.simplePath}::${targetVariant.name}"
                    ))
                }

                return StatementExpression(
                    statements = listOf(
                        VariableStatement(visitedExpr, enumValue, position),
                        IfStatement(
                            condition = BinaryExpression(
                                tagExpression,
                                BinaryOperator.NOT_EQUAL,
                                IntLiteral(tag.toBigInteger(), position),
                                position
                            ),
                            thenBlock = castFailure,
                            position = position
                        )
                    ),
                    expression = TemporaryHeapGetExpression(
                        index = BinaryExpression(enumValueExpression, BinaryOperator.ADD, IntLiteral(ptrOffset.toBigInteger(), position), position),
                        type = targetVariant.type,
                        position = position
                    ),
                    position = position
                )
            }

            override fun visitSealedEnumConstructionExpression(
                sealedEnum: SealedEnum,
                targetVariant: Struct,
                args: List<Expression>,
                position: Position?
            ): Expression {
                val visitedArgs = args.map { visit(it) }
                val wrapper = MemoryLib.ensureVariantAllocFunc(CompilationContext.std.memLib, sealedEnum, targetVariant)
                return CallExpression(wrapper, visitedArgs, position)
            }
        })
    }
}