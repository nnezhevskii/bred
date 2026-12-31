package org.nnezh.typedast

class MatchExpression private constructor(
    val subject: TypedExpression,
    origin: NodeOrigin,
    val branches: NonEmpty<MatchBranch>,
    sums: List<SumDefinition>
) : TypedExpression(matchType(subject.type, branches, sums), origin) {
    constructor(
        subject: TypedExpression,
        branches: NonEmpty<MatchBranch>,
        origin: NodeOrigin,
        discardResult: Boolean = false,
        sums: List<SumDefinition> = emptyList()
    ) : this(subject, origin, if (discardResult) NonEmpty(branches.map {
        MatchBranch(it.pattern, discard(it.body), it.origin)
    }) else branches, sums)
}

private fun matchType(
    subject: ExpressionType,
    branches: NonEmpty<MatchBranch>,
    sums: List<SumDefinition>
): ExpressionType {
    checkPatterns(subject, branches, sums)
    if (subject == NeverType) return NeverType

    // A transfer in a pattern stops selection. A transfer in a body affects only that path.
    val possibleBodies = branches.takeWhile { branch ->
        val pattern = branch.pattern
        pattern !is ValuePattern || pattern.value.type != NeverType
    }
    return inferCommonType(possibleBodies.map { it.body.type })
}
