package org.nnezh.bred.common

enum class CallTargetKind {
    FUNCTION,
    PRODUCT_CONSTRUCTOR,
    SUM_CONSTRUCTOR,
}

/** The signature and interpretation selected by semantic analysis. */
data class ResolvedCallTarget(
    val signature: FunctionSignature,
    val kind: CallTargetKind,
)
