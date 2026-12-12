package org.nnezh

import org.nnezh.bred.ast.BinaryOperator
import org.nnezh.bred.ast.UnaryOperator
import org.nnezh.bred.common.TypeSign
import org.nnezh.bred.context.ProgramGlobalContext
import org.nnezh.bred.typing.OperatorTypeRules

/** Compatibility facade for the operator rules also used by template specialization. */
class TypeValidator(globalContext: ProgramGlobalContext) {
    private val rules = OperatorTypeRules(globalContext)

    fun check(typeA: TypeSign, typeB: TypeSign): Boolean = rules.check(typeA, typeB)
    fun checkUnaryOperation(operation: UnaryOperator, type: TypeSign): Boolean = rules.checkUnaryOperation(operation, type)
    fun produceUnaryType(operation: UnaryOperator, operandType: TypeSign): TypeSign? = rules.produceUnaryType(operation, operandType)
    fun produceBinaryType(operation: BinaryOperator, typeA: TypeSign, typeB: TypeSign): TypeSign? =
        rules.produceBinaryType(operation, typeA, typeB)
}
