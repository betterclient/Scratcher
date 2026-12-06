package dev.betterclient.scratcher.gc

import dev.betterclient.scratcher.ast.Function
import dev.betterclient.scratcher.ast.*
import dev.betterclient.scratcher.ast.parser.CompilationContext
import dev.betterclient.scratcher.optimize.visit
import dev.betterclient.scratcher.std.lib.ArrayLib
import dev.betterclient.scratcher.std.lib.MemoryLib
import java.math.BigInteger

object RefCountGC {
    private lateinit var lib: ASTFile
    private lateinit var inc: Function
    private lateinit var structDecs: Map<Struct, Function>
    private lateinit var sealedDecs: Map<SealedEnum, Function>

    fun run(
        context: CompilationContext,
        reachableFunctions: MutableList<Function>
    ) {
        reachableFunctions.addAll(instrument(context, reachableFunctions))
    }

    fun instrument(
        context: CompilationContext,
        functions: Collection<Function>
    ): List<Function> {
        setup(context)
        functions.forEach { func ->
            visit(func, RefCountVisitor(
                structDecs = structDecs,
                sealedDecs = sealedDecs,
                inc = inc,
                generateDecList = { list ->
                    getOrCreateDecArray(list, lib, structDecs)
                },
                compilationContext = context,
                currentFunction = func
            ))
        }
        return listOf(inc) + structDecs.values + sealedDecs.values + listDecMap.values
    }

    fun decFunctions(): Set<Function> =
        (structDecs.values + sealedDecs.values + listDecMap.values).toSet()

    fun incFunction(): Function = inc

    private fun setup(context: CompilationContext) {
        if (context.refCountGCSetupDone) return
        context.refCountGCSetupDone = true

        listDecMap.clear()

        val reachableStructs = context.asts.flatMap { (_, ast) -> ast.structs } +
                CompilationContext.std.compilerLib.structs +
                CompilationContext.std.lambdaLib.structs +
                CompilationContext.std.listPoolLib.structs
        reachableStructs.forEach { struct ->
            val refParam = Parameter("compiler@refcount", PrimitiveType.Integer)
            struct.parameters.add(0, refParam)
        }

        lib = CompilationContext.std.refCountGC

        val ptrArg = Parameter("ptr", PrimitiveType.Integer)
        inc = Function(
            name = "inc",
            parameters = mutableListOf(ptrArg),
            returnType = PrimitiveType.Void,
            export = false,
            warp = true,
            operator = false,
            private = false,
            sourceAST = lib,
            userAccessible = false,
            code = CodeBlock().also { code ->
                code.code.add(isNotNeg1(
                    left = ParameterExpression(ptrArg, null),
                    then = CodeBlock().also { thenBlock ->
                        thenBlock.code.add(TemporaryHeapSetStatement(
                            index = ParameterExpression(ptrArg, null),
                            data = BinaryExpression(
                                left = TemporaryHeapGetExpression(ParameterExpression(ptrArg, null), null, null),
                                right = IntLiteral(BigInteger.ONE, null),
                                operator = BinaryOperator.ADD,
                                position = null
                            ),
                            position = null
                        ))
                    }
                ))
            }
        ).also { lib.functions.add(it) }

        structDecs = reachableStructs.associateWith { struct ->
            Function(
                name = "dec@${struct.sourceAST.simplePath}::${struct.name}",
                parameters = mutableListOf(Parameter("ptr", PrimitiveType.Integer)),
                returnType = PrimitiveType.Void,
                export = false,
                warp = true,
                operator = false,
                sourceAST = lib,
                userAccessible = false,
                private = false,
            ).also {
                lib.functions.add(it)
            }
        }

        val reachableSealedEnums = context.asts.values.flatMap { it.sealedEnums } +
                CompilationContext.std.compilerLib.sealedEnums +
                CompilationContext.std.lambdaLib.sealedEnums
        sealedDecs = reachableSealedEnums.distinct().associateWith { sealed ->
            Function(
                name = "dec@${sealed.sourceAST.simplePath}::${sealed.name}",
                parameters = mutableListOf(Parameter("ptr", PrimitiveType.Integer)),
                returnType = PrimitiveType.Void,
                export = false,
                warp = true,
                operator = false,
                sourceAST = lib,
                userAccessible = false,
                private = false,
            ).also {
                lib.functions.add(it)
            }
        }

        structDecs.forEach { (struct, function) ->
            val ptrArg = function.parameters[0]
            val thenBlock0 = CodeBlock().also {
                it.code.add(VariableAssignmentStatement(ParameterExpression(ptrArg, null), struct.parameters[0], struct, IntLiteral((-1).toBigInteger(), null), null)) //long story

                struct.parameters.drop(1).forEach { par ->
                    if (struct.name.startsWith("Closure@") && par.name == "func") return@forEach
                    val fieldExpr = MemberExpression(
                        expression = ParameterExpression(ptrArg, null),
                        member = par,
                        struct = struct,
                        position = null
                    )
                    buildDecCall(par.type, fieldExpr, structDecs, lib)?.let { stmt ->
                        it.code.add(stmt)
                    }
                }

                val freePtr: Expression = if (CompilationContext.options.gc.markAndSweepGC) {
                    BinaryExpression(
                        left = ParameterExpression(ptrArg, null),
                        right = IntLiteral(BigInteger.ONE, null),
                        operator = BinaryOperator.SUBTRACT,
                        position = null
                    )
                } else {
                    ParameterExpression(ptrArg, null)
                }

                val freeSize: Expression = if (CompilationContext.options.gc.markAndSweepGC) {
                    IntLiteral((struct.sizeOnHeap + 1).toBigInteger(), null)
                } else {
                    IntLiteral(struct.sizeOnHeap.toBigInteger(), null)
                }

                //list pool destructor
                if (struct.sourceAST == CompilationContext.std.listPoolLib) {
                    it.code.add(ExpressionStatement(
                        CallExpression(
                            func = CompilationContext.std.listPoolLib.functions.find { func -> func.name == "free" }!!,
                            arguments = listOf(ParameterExpression(ptrArg, null)),
                            position = null
                        ),
                        null
                    ))
                }

                it.code.add(ExpressionStatement(
                    CallExpression(
                        func = MemoryLib.free,
                        arguments = listOf(freePtr, freeSize),
                        position = null
                    ),
                    null
                ))
            }

            function.code.code.add(
                isNotNeg1(ParameterExpression(ptrArg, null), CodeBlock().also { thenBlock ->
                    thenBlock.code.add(VariableAssignmentStatement(
                        target = ParameterExpression(ptrArg, null),
                        variable = struct.parameters[0],
                        struct = struct,
                        assignment = BinaryExpression(
                            left = MemberExpression(
                                expression = ParameterExpression(ptrArg, null),
                                member = struct.parameters[0],
                                struct = struct,
                                position = null
                            ),
                            right = IntLiteral(BigInteger.ONE, null),
                            operator = BinaryOperator.SUBTRACT,
                            position = null
                        ),
                        position = null
                    ))
                    thenBlock.code.add(IfStatement(
                        condition = BinaryExpression(
                            left = MemberExpression(
                                expression = ParameterExpression(ptrArg, null),
                                member = struct.parameters[0],
                                struct = struct,
                                position = null
                            ),
                            right = IntLiteral(BigInteger.ZERO, null),
                            operator = BinaryOperator.EQUAL,
                            position = null
                        ),
                        thenBlock = thenBlock0,
                        position = null
                    ))
                })
            )
        }

        sealedDecs.forEach { (enumDef, function) ->
            val ptrArg = function.parameters[0]
            val ptr = ParameterExpression(ptrArg, null)

            fun heapGet(index: Expression) = TemporaryHeapGetExpression(index, null, null)
            fun heapGetAt(offset: Long) = heapGet(BinaryExpression(ptr, BinaryOperator.ADD, IntLiteral(offset.toBigInteger(), null), null))

            val freePtr: Expression = if (CompilationContext.options.gc.markAndSweepGC) {
                BinaryExpression(ptr, BinaryOperator.SUBTRACT, IntLiteral(BigInteger.ONE, null), null)
            } else {
                ptr
            }
            val enumSize: Long = if (CompilationContext.options.gc.refCountGC) 3 else 2
            val freeSize: Expression = if (CompilationContext.options.gc.markAndSweepGC) {
                IntLiteral((enumSize + 1).toBigInteger(), null)
            } else {
                IntLiteral(enumSize.toBigInteger(), null)
            }

            function.code.code.add(isNotNeg1(ptr, CodeBlock().also { body ->
                body.code.add(TemporaryHeapSetStatement(
                    index = ptr,
                    data = BinaryExpression(heapGet(ptr), BinaryOperator.SUBTRACT, IntLiteral(BigInteger.ONE, null), null),
                    position = null
                ))
                body.code.add(IfStatement(
                    condition = BinaryExpression(heapGet(ptr), BinaryOperator.EQUAL, IntLiteral(BigInteger.ZERO, null), null),
                    thenBlock = CodeBlock().also { freeBlock ->
                        freeBlock.code.add(TemporaryHeapSetStatement(ptr, IntLiteral((-1).toBigInteger(), null), null))
                        val taggedVariants = enumDef.types.withIndex().filter { it.value.parameters.isNotEmpty() }
                        if (taggedVariants.isNotEmpty()) {
                            fun dispatch(lo: Int, hi: Int): Statement {
                                val mid = (lo + hi) / 2
                                val variant = taggedVariants[mid].value
                                return IfElseStatement(
                                    condition = BinaryExpression(heapGetAt(1), BinaryOperator.LESS_THAN, IntLiteral(mid.toBigInteger(), null), null),
                                    thenBlock = if (lo <= mid - 1) CodeBlock().also { it.code.add(dispatch(lo, mid - 1)) } else CodeBlock(),
                                    elseBlock = CodeBlock().also { eqOrGreater ->
                                        eqOrGreater.code.add(IfElseStatement(
                                            condition = BinaryExpression(heapGetAt(1), BinaryOperator.EQUAL, IntLiteral(mid.toBigInteger(), null), null),
                                            thenBlock = CodeBlock().also { decBlock ->
                                                buildDecCall(variant.type, heapGetAt(2), structDecs, lib)?.let { decBlock.code.add(it) }
                                            },
                                            elseBlock = if (mid + 1 <= hi) CodeBlock().also { it.code.add(dispatch(mid + 1, hi)) } else CodeBlock(),
                                            position = null
                                        ))
                                    },
                                    position = null
                                )
                            }
                            freeBlock.code.add(dispatch(0, taggedVariants.lastIndex))
                        }
                        freeBlock.code.add(ExpressionStatement(CallExpression(MemoryLib.free, listOf(freePtr, freeSize), null), null))
                    },
                    position = null
                ))
            }))
        }
    }

    private fun isNotNeg1(left: Expression, then: CodeBlock): Statement {
        return IfStatement(
            condition = BinaryExpression(
                left = left,
                right = StringLiteral("null", null),
                operator = BinaryOperator.NOT_EQUAL,
                position = null
            ),
            thenBlock = then,
            position = null
        )
    }

    private val listDecMap = mutableMapOf<Type, Function>()

    private fun getOrCreateDecArray(
        arrayType: ArrayType,
        lib: ASTFile,
        structDecs: Map<Struct, Function>
    ): Function {
        val key = arrayType.elementType.asNonNull()
        return listDecMap.getOrPut(key) {
            val ptrArg = Parameter("ptr", PrimitiveType.Integer)
            val function = Function(
                name = "decList@${arrayType.toSafeString()}",
                parameters = mutableListOf(ptrArg),
                returnType = PrimitiveType.Void,
                export = false,
                warp = true,
                operator = false,
                sourceAST = lib,
                private = false,
                userAccessible = false
            )
            lib.functions.add(function)

            val thenBlock = CodeBlock()

            thenBlock.code.add(TemporaryHeapSetStatement(
                index = ParameterExpression(ptrArg, null),
                data = BinaryExpression(
                    left = TemporaryHeapGetExpression(ParameterExpression(ptrArg, null), null, null),
                    right = IntLiteral(BigInteger.ONE, null),
                    operator = BinaryOperator.SUBTRACT,
                    position = null
                ),
                position = null
            ))

            val freeBlock = CodeBlock()
            freeBlock.code.add(TemporaryHeapSetStatement(ParameterExpression(ptrArg, null), IntLiteral((-1).toBigInteger(), null), null))

            val elemType = arrayType.elementType.asNonNull()

            if (elemType is SimpleType || elemType is ArrayType || elemType is SealedEnumType) {
                val iVar = LocalVariable("i", PrimitiveType.Integer)
                freeBlock.localVariables.add(iVar)
                freeBlock.code.add(VariableStatement(IntLiteral(BigInteger.ZERO, null), iVar, null))

                val lengthExpr = TemporaryHeapGetExpression(
                    if (ArrayLib.lengthOffset == 0) ParameterExpression(ptrArg, null)
                    else BinaryExpression(ParameterExpression(ptrArg, null), BinaryOperator.ADD, IntLiteral(ArrayLib.lengthOffset.toBigInteger(), null), null),
                    null,
                    null
                )
                val dataPtrExpr = if (ArrayLib.dataOffset == 0) ParameterExpression(ptrArg, null)
                else BinaryExpression(ParameterExpression(ptrArg, null), BinaryOperator.ADD, IntLiteral(ArrayLib.dataOffset.toBigInteger(), null), null)

                val itemExpr = TemporaryHeapGetExpression(
                    BinaryExpression(dataPtrExpr, BinaryOperator.ADD, LocalVariableExpression(iVar, null), null),
                    null,
                    null
                )

                val loopBlock = CodeBlock()
                buildDecCall(elemType, itemExpr, structDecs, lib)?.let { decStmt ->
                    loopBlock.code.add(decStmt)
                }
                loopBlock.code.add(LocalVariableAssignmentStatement(
                    iVar,
                    BinaryExpression(LocalVariableExpression(iVar, null), BinaryOperator.ADD, IntLiteral(BigInteger.ONE, null), null),
                    null
                ))

                freeBlock.code.add(WhileStatement(
                    condition = BinaryExpression(LocalVariableExpression(iVar, null), BinaryOperator.LESS_THAN, lengthExpr, null),
                    block = loopBlock,
                    position = null
                ))
            }

            val lengthForFree = TemporaryHeapGetExpression(
                if (ArrayLib.lengthOffset == 0) ParameterExpression(ptrArg, null)
                else BinaryExpression(ParameterExpression(ptrArg, null), BinaryOperator.ADD, IntLiteral(ArrayLib.lengthOffset.toBigInteger(), null), null),
                null,
                null
            )
            val freePtr: Expression = if (CompilationContext.options.gc.markAndSweepGC) {
                BinaryExpression(ParameterExpression(ptrArg, null), BinaryOperator.SUBTRACT, IntLiteral(BigInteger.ONE, null), null)
            } else {
                ParameterExpression(ptrArg, null)
            }
            val baseFreeSize = BinaryExpression(IntLiteral(ArrayLib.headerSize.toBigInteger(), null), BinaryOperator.ADD, lengthForFree, null)
            val freeSize: Expression = if (CompilationContext.options.gc.markAndSweepGC) {
                BinaryExpression(baseFreeSize, BinaryOperator.ADD, IntLiteral(BigInteger.ONE, null), null)
            } else {
                baseFreeSize
            }
            freeBlock.code.add(ExpressionStatement(CallExpression(MemoryLib.free, listOf(freePtr, freeSize), null), null))

            thenBlock.code.add(IfStatement(
                condition = BinaryExpression(
                    left = TemporaryHeapGetExpression(ParameterExpression(ptrArg, null), null, null),
                    right = IntLiteral(BigInteger.ZERO, null),
                    operator = BinaryOperator.EQUAL,
                    position = null
                ),
                thenBlock = freeBlock,
                position = null
            ))

            function.code.code.add(isNotNeg1(ParameterExpression(ptrArg, null), thenBlock))
            function
        }
    }

    private fun buildDecCall(
        type: Type,
        expr: Expression,
        structDecs: Map<Struct, Function>,
        lib: ASTFile
    ): Statement? {
        return when (val targetType = type.asNonNull()) {
            is SimpleType -> {
                val targetStruct = targetType.sourceAST.structs.find { it.name == targetType.name } ?: return null
                val decFunc = structDecs[targetStruct] ?: return null
                ExpressionStatement(CallExpression(decFunc, listOf(expr), null), null)
            }
            is FunctionType -> findClosureStruct(targetType)?.let { structDecs[it] }?.let {
                ExpressionStatement(CallExpression(it, listOf(expr), null), null)
            }
            is ArrayType -> {
                val decListFunc = getOrCreateDecArray(targetType, lib, structDecs)
                ExpressionStatement(CallExpression(decListFunc, listOf(expr), null), null)
            }
            is SealedEnumType -> {
                val decFunc = sealedDecs.entries.find { it.key.type == targetType }?.value ?: return null
                ExpressionStatement(CallExpression(decFunc, listOf(expr), null), null)
            }
            else -> null
        }
    }
}