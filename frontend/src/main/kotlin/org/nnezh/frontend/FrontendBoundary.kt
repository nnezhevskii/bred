package org.nnezh.frontend

import java.util.concurrent.CancellationException

/** Expected input errors are returned explicitly. Only assertion failures are caught among Errors. */
internal fun frontendBoundary(compile: () -> FrontendResult): FrontendResult = try {
    compile()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (interrupted: InterruptedException) {
    Thread.currentThread().interrupt()
    throw interrupted
} catch (failure: AssertionError) {
    FrontendResult.InternalError(failure.message ?: "Frontend assertion failed", failure)
} catch (failure: Exception) {
    FrontendResult.InternalError(failure.message ?: "Unexpected frontend exception", failure)
}
