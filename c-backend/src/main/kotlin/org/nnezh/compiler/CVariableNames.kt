package org.nnezh.org.nnezh.compiler

import org.nnezh.org.nnezh.ICGenerator.*

/** Rewrites storage names at the C boundary, without changing fields or call targets. */
internal object CVariableNames {
    private val identifier = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val keywords = ("auto break case char const continue default do double else enum extern float for goto " +
        "if inline int long register restrict return short signed sizeof static struct switch typedef union unsigned " +
        "void volatile while _Alignas _Alignof _Atomic _Bool _Complex _Generic _Imaginary _Noreturn _Static_assert _Thread_local").split(' ').toSet()

    fun lower(elements: List<LLTACElement>): List<LLTACElement> {
        val roots = linkedSetOf<String>()
        elements.forEach { element -> mapStorage(element) { roots.add(it.substringBefore('.')); it } }
        val occupied = roots.toMutableSet()
        occupied.addAll(keywords)
        elements.forEach { element ->
            if (element is LLTACFunc) occupied.add(element.name)
            if (element is LLTACInstruction) {
                listOf(element.destination, element.arg1, element.arg2).forEach { operand ->
                    operand?.type?.let { occupied.add(it.toManglePart()) }
                    if (operand is Operand.FunctionCall) occupied.add(operand.name)
                }
            }
        }
        var next = 0
        val names = roots.associateWith { root ->
            if (identifier.matches(root) && root !in keywords) root else {
                var name = root.replace(Regex("[^A-Za-z0-9_]"), "_")
                if (!identifier.matches(name) || !occupied.add(name)) {
                    do { name = "bred_value_${next++}" } while (!occupied.add(name))
                }
                name
            }
        }
        return elements.map { element ->
            mapStorage(element) { path -> names.getValue(path.substringBefore('.')) + path.substringAfterRoot() }
        }
    }

    private fun String.substringAfterRoot(): String = indexOf('.').let { if (it < 0) "" else substring(it) }

    private fun mapStorage(element: LLTACElement, name: (String) -> String): LLTACElement {
        fun operand(value: Operand?): Operand? = if (value is Operand.Variable) value.copy(name = name(value.name)) else value
        return when (element) {
            is LLTACGlobalScalar -> element.copy(name = name(element.name))
            is LLTACGlobalStaticArray -> element.copy(name = name(element.name))
            is LLTACRetInstruction -> element.copy(value = element.value?.let { name(it.first) to it.second })
            is LLTACInstruction -> when (element.opcode) {
                LLTACOperation.LLTAC_STRUCT_DEF, LLTACOperation.LLTAC_STRUCT_DEF_END,
                LLTACOperation.LLTAC_FIELD, LLTACOperation.LLTAC_SUM_VARIANT,
                LLTACOperation.LLTAC_SUM_VARIANT_FIELD -> element
                LLTACOperation.LLTAC_LDF -> element.copy(destination = operand(element.destination), arg1 = operand(element.arg1))
                LLTACOperation.LLTAC_STF -> element.copy(destination = operand(element.destination), arg2 = operand(element.arg2))
                else -> element.copy(destination = operand(element.destination), arg1 = operand(element.arg1), arg2 = operand(element.arg2))
            }
            is LLTACFunc, is LLTACLabel -> element
        }
    }
}
