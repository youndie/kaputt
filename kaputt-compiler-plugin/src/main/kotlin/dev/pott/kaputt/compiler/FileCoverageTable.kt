package dev.pott.kaputt.compiler

import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.backend.common.lower.DeclarationIrBuilder
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.DescriptorVisibilities
import org.jetbrains.kotlin.descriptors.Modality
import org.jetbrains.kotlin.ir.builders.declarations.addConstructor
import org.jetbrains.kotlin.ir.builders.declarations.addField
import org.jetbrains.kotlin.ir.builders.declarations.buildClass
import org.jetbrains.kotlin.ir.builders.irBlockBody
import org.jetbrains.kotlin.ir.builders.irCall
import org.jetbrains.kotlin.ir.builders.irDelegatingConstructorCall
import org.jetbrains.kotlin.ir.builders.irExprBody
import org.jetbrains.kotlin.ir.builders.irInt
import org.jetbrains.kotlin.ir.builders.irString
import org.jetbrains.kotlin.ir.declarations.IrClass
import org.jetbrains.kotlin.ir.declarations.IrDeclarationOrigin
import org.jetbrains.kotlin.ir.declarations.IrDeclarationOriginImpl
import org.jetbrains.kotlin.ir.declarations.IrField
import org.jetbrains.kotlin.ir.declarations.IrFile
import org.jetbrains.kotlin.ir.expressions.IrExpression
import org.jetbrains.kotlin.ir.expressions.impl.IrGetFieldImpl
import org.jetbrains.kotlin.ir.expressions.impl.IrInstanceInitializerCallImpl
import org.jetbrains.kotlin.ir.expressions.impl.IrVarargImpl
import org.jetbrains.kotlin.ir.symbols.IrSimpleFunctionSymbol
import org.jetbrains.kotlin.ir.types.defaultType
import org.jetbrains.kotlin.ir.types.typeWith
import org.jetbrains.kotlin.ir.util.addChild
import org.jetbrains.kotlin.ir.util.constructors
import org.jetbrains.kotlin.ir.util.createThisReceiverParameter
import org.jetbrains.kotlin.name.Name
import java.io.File

/** The runtime functions a JVM compilation records coverage through. */
class CoverageSymbols(
    /** `isMutationActive(id, reached, index)`. */
    val guard: IrSimpleFunctionSymbol,
    /** `mutationCoverageTable(vararg chunks)`. */
    val tableFactory: IrSimpleFunctionSymbol,
)

/**
 * The coverage table of one source file: a class added to the file, holding one static
 * `BooleanArray` with a slot per mutation point, which every guard in the file is handed with its
 * slot. A coverage hit is then a store into that array rather than a call (#17).
 *
 * A class of its own rather than a top-level field of the file: reading the field loads the class,
 * and a file facade's initializer runs the file's other top-level initializers too, earlier than
 * the program would. This class's initializer only creates the table.
 */
class FileCoverageTable(
    private val context: IrPluginContext,
    private val symbols: CoverageSymbols,
    private val file: IrFile,
) {
    private val ids = mutableListOf<String>()
    private val irBuiltIns = context.irBuiltIns

    private val holder: IrClass by lazy {
        context.irFactory
            .buildClass {
                name = Name.identifier("${File(file.fileEntry.name).name.substringBefore('.').toJvmIdentifier()}\$KaputtCoverage")
                kind = ClassKind.CLASS
                visibility = DescriptorVisibilities.PUBLIC
                modality = Modality.FINAL
                origin = ORIGIN
            }.apply {
                parent = file
                superTypes = listOf(irBuiltIns.anyType)
                createThisReceiverParameter()
                val holderSymbol = symbol
                addConstructor {
                    isPrimary = true
                    visibility = DescriptorVisibilities.PRIVATE
                    origin = ORIGIN
                }.apply {
                    body =
                        DeclarationIrBuilder(context, symbol).irBlockBody {
                            +irDelegatingConstructorCall(
                                irBuiltIns.anyClass.owner.constructors
                                    .single(),
                            )
                            +IrInstanceInitializerCallImpl(startOffset, endOffset, holderSymbol, irBuiltIns.unitType)
                        }
                }
            }
    }

    private val field: IrField by lazy {
        holder.addField {
            name = Name.identifier("reached")
            type = irBuiltIns.booleanArray.defaultType
            isStatic = true
            isFinal = true
            visibility = DescriptorVisibilities.PUBLIC
            origin = ORIGIN
        }
    }

    /** The guard for [id], the next slot of the table. */
    fun guardCall(
        builder: DeclarationIrBuilder,
        id: String,
    ): IrExpression {
        val slot = ids.size
        ids += id
        return builder.irCall(symbols.guard).apply {
            arguments[0] = builder.irString(id)
            arguments[1] = IrGetFieldImpl(builder.startOffset, builder.endOffset, field.symbol, field.type)
            arguments[2] = builder.irInt(slot)
        }
    }

    /** Adds the table to the file, once every guard of the file has its slot. */
    fun finish() {
        if (ids.isEmpty()) return
        val builder = DeclarationIrBuilder(context, field.symbol)
        val stringType = irBuiltIns.stringType
        val chunks = ids.chunked(IDS_PER_CHUNK).map { builder.irString(it.joinToString(",")) }
        field.initializer =
            builder.irExprBody(
                builder.irCall(symbols.tableFactory).apply {
                    arguments[0] =
                        IrVarargImpl(
                            builder.startOffset,
                            builder.endOffset,
                            irBuiltIns.arrayClass.typeWith(stringType),
                            stringType,
                            chunks,
                        )
                },
            )
        file.addChild(holder)
    }

    private fun String.toJvmIdentifier(): String = map { if (it.isLetterOrDigit() || it == '_') it else '_' }.joinToString("")

    companion object {
        val ORIGIN: IrDeclarationOrigin = IrDeclarationOriginImpl("KAPUTT_COVERAGE_TABLE", isSynthetic = true)

        /** Thirteen bytes an id: a chunk stays far below the 65 535 bytes of one string constant. */
        private const val IDS_PER_CHUNK = 2_000
    }
}
