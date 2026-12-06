package dev.betterclient.scratcher.translation

import dev.betterclient.scratcher.ast.ASTEventListener
import dev.betterclient.scratcher.ast.Function
import dev.betterclient.scratcher.ast.TLVariable
import dev.betterclient.scratcher.ast.parser.CompilationContext
import dev.betterclient.scratcher.codegen.ScratchEditor
import dev.betterclient.scratcher.codegen.ast.*
import dev.betterclient.scratcher.codegen.opcode.EventListener
import dev.betterclient.scratcher.codegen.opcode.ScratchVariable
import dev.betterclient.scratcher.gc.GCInfo
import dev.betterclient.scratcher.gc.GCLib
import dev.betterclient.scratcher.gc.name
import dev.betterclient.scratcher.obfuscate
import dev.betterclient.scratcher.std.lib.MemoryLib

class EntrypointTranslator(
    val getFunctionLocalSize: (Function) -> Pair<Int, GCInfo>,
    val toScratch: (Function) -> ScratchASTFunction,
    val toScratchTL: (TLVariable) -> ScratchVariable,
    val topLevelInit: ScratchASTFunction,
    val topLevelInitLocals: Pair<Int, GCInfo>
) {
    fun translateAll(editor: ScratchEditor, listeners: List<ASTEventListener>) {
        generateResetEvent(editor, listeners.size)

        var index = 1
        for (listener in listeners) {
            translateListener(editor, listener, index)

            index++
        }
    }

    private fun translateListener(
        editor: ScratchEditor,
        listener: ASTEventListener,
        reservedIndex: Int
    ) {
        val func = listener.ctx ?: return
        val (localSize, gc) = getFunctionLocalSize(func)
        val alloc = if (localSize == 0) { listOf() } else if (CompilationContext.options.gc.markAndSweepGC) {
            listOf(
                CallFunction(
                    MemoryLib.alloc.precompiledCode,
                    listOf(localSize.toString().scratch, gc.name.toString().scratch, reservedIndex.toString().scratch) //allocate slots for the entrypoint
                ),
                ListStatements.AddToList( //tell the garbage collector about us
                    GCLib.rootsList,
                    ListExpressions.ItemAtIndex(MemoryLib.heap, reservedIndex.toString().scratch)
                )
            )
        } else {
            listOf(
                CallFunction(
                    MemoryLib.alloc.precompiledCode,
                    listOf(localSize.toString().scratch, reservedIndex.toString().scratch) //allocate slots for the entrypoint
                )
            )
        }

        val index = if (localSize == 0) "-1".scratch else ListExpressions.ItemAtIndex(MemoryLib.heap, reservedIndex.toString().scratch)

        val args = if (listener.event is EventListener.ProcedureCall) {
            listOf(index) + listener.event.func.parent.prototype.arguments.map { LiteralExpression(it.asValue!!) } //with our args
        } else {
            listOf(index)
        }

        val call = if (CompilationContext.options.experimental.stackTraces) {
            val trace = if (listener.event is EventListener.ProcedureCall) {
                "Exported function ${listener.sourceAST.simplePath}::${func.name}"
            } else {
                "GreenFlag block in ${listener.sourceAST.simplePath}"
            }.scratch

            CallFunction(
                toScratch(func),
                args.toMutableList().apply { add(1, trace) }
            )
        } else {
            CallFunction(
                toScratch(func), args
            )
        }

        val wait = if (listener.event is EventListener.ProcedureCall) listOf() else {
            listOf(
                ControlStatements.Wait("0".scratch), //give time to the reset entrypoint so it can allocate slots for us (idk if this is actually needed)
            )
        }

        editor.addEventListener(ScratchASTEventListener(
            event = listener.event,
            code = wait + alloc + call
        ))
    }

    private fun generateResetEvent(editor: ScratchEditor, entrypointCount: Int) {
        val func = ScratchASTFunction(
            obfuscate("compiler@reset"),
            runWithoutScreenRefresh = true,
            args = listOf(),
            code = mutableListOf<ScratchStatement>(
                ListStatements.ClearList(MemoryLib.heap),
                ListStatements.ClearList(MemoryLib.freeList)
            ).also { list ->
                if (CompilationContext.options.gc.markAndSweepGC) {
                    list.add(ListStatements.ClearList(GCLib.rootsList))
                    list.add(ListStatements.ClearList(GCLib.markedList))
                }
                repeat(entrypointCount) {
                    list.add(ListStatements.AddToList(MemoryLib.heap, "reserved".scratch))
                    if (CompilationContext.options.gc.markAndSweepGC) {
                        list.add(ListStatements.AddToList(GCLib.markedList, "0".scratch))
                    }
                }
                val index = if (topLevelInitLocals.first > 0) {
                    list.add(ListStatements.AddToList(MemoryLib.heap, "reserved".scratch)) //reserve for initLocals
                    if (CompilationContext.options.gc.markAndSweepGC) {
                        list.add(ListStatements.AddToList(GCLib.markedList, "0".scratch))
                    }
                    entrypointCount + 1
                } else -1

                if (index != -1) {
                    list.add(CallFunction(
                        MemoryLib.alloc.precompiledCode, //alloc for initLocals
                        mutableListOf(topLevelInitLocals.first.toString().scratch, index.toString().scratch).also {
                            if (CompilationContext.options.gc.markAndSweepGC) it.add(1, topLevelInitLocals.second.name.toString().scratch)
                        }
                    ))
                }

                list.add(CallFunction(
                    topLevelInit,
                    mutableListOf(
                        if (index == -1) {
                            "-1".scratch
                        } else {
                            ListExpressions.ItemAtIndex(MemoryLib.heap, index.toString().scratch)
                        }
                    ).also {
                        if (CompilationContext.options.experimental.stackTraces) {
                            it.add(0, "Compiler generated reset event".scratch)
                        }
                    }
                ))

                if (CompilationContext.options.gc.markAndSweepGC) {
                    list.add(
                        VariableStatements.SetVariableTo(
                            variable = toScratchTL(CompilationContext.std.gc.variables.find { it.name == "gc_reserved" }!!),
                            value = (entrypointCount + 1).toString().scratch
                        )
                    )
                }
            }
        )

        editor.addFunction(func)
        editor.addEventListener(ScratchASTEventListener(
            event = EventListener.GreenFlag,
            code = listOf(
                CallFunction(
                    func, listOf()
                )
            )
        ))
    }
}