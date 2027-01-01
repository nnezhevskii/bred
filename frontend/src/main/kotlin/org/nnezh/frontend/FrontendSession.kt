package org.nnezh.frontend

import org.nnezh.SemanticAnalysisResult
import org.nnezh.bred.ast.ProgramRoot
import org.nnezh.bred.context.ProgramGlobalContext

/**
 * R3, C2 and the analysis facts of one run. Facts are keyed by node identity,
 * so [root] must be the analyzed instance and [context] the one it was analyzed with.
 * [externalProviders] names the provider of every external function of [context], in the profile order.
 * [explicitCalls] comes from R0, which still has the type arguments of calls.
 * These mutable legacy structures stay inside the frontend until the typed program is built.
 */
internal class FrontendSession(
    val root: ProgramRoot,
    val context: ProgramGlobalContext,
    val analysis: SemanticAnalysisResult,
    val externalProviders: List<String>,
    val explicitCalls: ExplicitCalls,
)
