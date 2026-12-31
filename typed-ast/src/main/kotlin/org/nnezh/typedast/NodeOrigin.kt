package org.nnezh.typedast

sealed interface NodeOrigin {
    data class Source(val span: SourceSpan) : NodeOrigin
    data class Synthetic(val span: SourceSpan) : NodeOrigin
    data class External(val providerId: String) : NodeOrigin {
        init {
            require(providerId.isNotEmpty()) { "Provider identifier must be non-empty" }
        }
    }
}
