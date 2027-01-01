package org.nnezh.frontend

import org.nnezh.typedast.NodeOrigin
import org.nnezh.typedast.NonEmpty
import org.nnezh.typedast.TypedProgram

sealed interface FrontendResult {
    class Success(val program: TypedProgram, warnings: List<Warning>) : FrontendResult {
        val warnings: List<Warning> = java.util.List.copyOf(warnings)
    }

    class Failure(val errors: NonEmpty<Diagnostic>, warnings: List<Warning>) : FrontendResult {
        val warnings: List<Warning> = java.util.List.copyOf(warnings)
    }

    data class InternalError(
        val message: String,
        val cause: Throwable? = null,
        val origin: NodeOrigin? = null,
    ) : FrontendResult
}
