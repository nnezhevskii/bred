package org.nnezh.bred.ast

data class ASTError(
    val message: String,
    val typeArgumentMismatchAt: NodeLocation? = null,
    val ambiguousTemplateVariantAt: NodeLocation? = null,
    val specializationNameCollisionAt: NodeLocation? = null,
) {
    // The standalone compiler includes this representation in its diagnostics.
    override fun toString() = "ASTError(message=$message)"
}
