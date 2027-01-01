package org.nnezh.frontend

data class FrontendInput(val sourceId: String, val text: String)

class FrontendEnvironment(
    val standardLibrary: FrontendInput?,
    externals: List<ExternalSignature>,
) {
    val externals: List<ExternalSignature> = java.util.List.copyOf(externals)
}

class ExternalSignature(
    val providerId: String,
    val name: String,
    parameterTypes: List<ExternalType>,
    val returnType: ExternalType,
) {
    init {
        require(providerId.isNotEmpty()) { "Expected a non-empty external provider ID" }
    }

    val parameterTypes: List<ExternalType> = java.util.List.copyOf(parameterTypes)
}

sealed interface ExternalType {
    data object Int : ExternalType
    data object Long : ExternalType
    data object Double : ExternalType
    data object Boolean : ExternalType
    data object String : ExternalType
    data object Unit : ExternalType

    data class Array(val element: ExternalType) : ExternalType

    class Named(val name: kotlin.String, typeArguments: List<ExternalType> = emptyList()) : ExternalType {
        val typeArguments: List<ExternalType> = java.util.List.copyOf(typeArguments)

        override fun equals(other: Any?): kotlin.Boolean =
            other is Named && name == other.name && typeArguments == other.typeArguments

        override fun hashCode(): kotlin.Int = 31 * name.hashCode() + typeArguments.hashCode()
    }
}
