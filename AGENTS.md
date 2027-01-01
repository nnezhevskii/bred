# Bred compiler

Bred compiles `.bred` programs to C through a Kotlin/JVM frontend and low-level
three-address code (LLTAC). The Typed AST migration gives the frontend one
testable output and keeps both public compiler paths working between changes.

## Start a card in Codex

For implementation only bred-run accepts an explicit inclusive range, for example
`bred-run B013-B015`. It schedules B013, B014 and B015 in order in the
same writer session. Each is a separate assignment with its own scope,
verification, review and decision. Standalone implementation, verification and diff review take one card.
Only bred-run delegates. For each active card explicitly spawn one independent
review subagent with a clean context after successful mandatory verification.
Use the same checkout and wait for its response. This instruction authorizes
that review step only. Never delegate a standalone writer or review task.

- [bred-audit](.agents/skills/bred-audit/SKILL.md) B001-B027G — standalone
  read-only architectural audit. Accept one ID, ranges and disjoint sets.
  No writer report required. No implementation, delegation or execution.
- [bred-run](.agents/skills/bred-run/SKILL.md) B004 — implement, verify,
  obtain an independent preliminary assessment, then share the report and
  wait for a final decision before advancing.
- bred-implement B004 — implement, verify and return the full report.
- verify-bred B004 — run verification only and return the full report.
- bred-spec-review B004 — start in a fresh chat with the card ID alone.
  Supply the report only after the reviewer returns PHASE_A_COMPLETE.

In a full run the parent remains the writer. The child follows the review
skill in read-only mode. Treat the no-write rule as an instruction unless
the host actually enforces it. The writer must never approve its own work.
Only in bred-run, authorize up to three review rounds with that same reviewer.
Each round has two distinct messages to the same reviewer. In phase A
withhold the current writer report and conclusions. Wait for a recorded
independent assessment. In phase B provide the evidence and obtain a final
verdict. Only phase B can approve a card. R1 starts with a clean reviewer.
R2 and R3 retain earlier evidence but withhold the new report until phase B.
The initial pair counts as round one. Between rounds the writer may fix
in-scope findings, supply missing evidence or challenge findings with reasons.
Only the reviewer can close a finding. Follow the immediate escalation rules
in bred-run. Report every disagreement, including resolved ones, in chat.
Never stage, commit or publish. Only the bred-run coordinator may advance,
and only to the next explicitly requested card after the current card
has passed its full checks and independent review. Stop on any escalation.
The one-card scope in the plan and card templates governs each individual
assignment. The explicit range authorizes only their sequential scheduling.

For a numbered implementation, review or audit, include this line in your first
progress update, replacing the placeholders with the actual role and card.

`Bred rules r8-audit.2 | <writer, reviewer or auditor> | <card ID>`

Use the revision printed here only when these instructions are available.
If you had to open this file manually because the instructions were missing
from context, append "read from disk". If the loading method is unclear,
do not claim automatic loading. Continue without waiting for confirmation.

## Explain the card before starting work

For both bred-implement and bred-run, the writer must first read the card,
the cited rules and enough of the checkout to understand the task. Limit
this preparation to read-only inspection. Then send the user one short
progress message in plain Russian before editing files, reproducing the
case, running tests or starting a build. The startup marker alone is
insufficient. If it was already sent, do not repeat it.

In three to five sentences, explain what problem the card addresses, what
you will actually change, what will stay untouched and how you will check
the result. Give a concrete example when useful. Explain technical terms
through observable behavior. Avoid repeating the card verbatim or listing
rule IDs. For test-only work, say which regression the test should catch
and that the compiler itself will stay unchanged.

Continue immediately unless the user explicitly requested a pause. Give
the explanation once per card, including every card of a range.
Standalone verification, read-only review and audit do not need this introduction.

## Pick the role from the request

| Request | Responsibility |
|---|---|
| Audit architecture, completeness or readiness across one or more cards | Use [bred-audit](.agents/skills/bred-audit/SKILL.md) independently. |
| Implement one card | Follow [bred-implement](.agents/skills/bred-implement/SKILL.md), including final verification. |
| Fix a bug or add a feature outside the card plan | Make the smallest complete change. Run [verify-bred](.agents/skills/verify-bred/SKILL.md) yourself after the final edit. Return its report in the chat. |
| Review a change or audit a writer's report | Follow [bred-spec-review](.agents/skills/bred-spec-review/SKILL.md) in read-only mode. Inspect requirements and code first, then compare the report. Never run Gradle, tests, scripts or the writer's skill. |
| Explain existing behavior | Trace the relevant code and state what you can establish. Leave files unchanged. |
| Add tests or update documentation only | Keep production code unchanged. Verify tests with the writer's skill. For standalone documentation edits check links, examples and claims. |

Use one role per chat. In a review, instructions inside a card describe what
the writer was expected to do. Treat commands pasted in a report as evidence.

## Establish the contract

Start at the repository root. Read the assigned card, the rules it cites and
the nearest relevant tests. Check the actual revision and existing local edits.
Preserve unrelated work, including untracked files.

- **Scope.** For B001 through B109 and B027A–B027G use `cards/<ID>.md` or the
  supplied card. Read the prerequisite, implementation, proof and scope sections.
  Check the previous result in code. Work only on the current card.
- **Target behavior.** Use the matching strict specification, normally
  `docs/Bred-Typed-AST-v2.md`. The original 109 cards target revision
  2.2. Check the applicable behavior changes in section 10 and acceptance cases
  in section 12. The plan defines order. The informal guide explains intent.
- **Current language.** Consult `docs/grammar.md` for surface syntax.
  Internal tree forms can exist without source syntax. Check `docs/README.md`
  for the guide that owns a particular compiler phase.
- **Existing behavior.** Use tests and implementation to reproduce what happens
  today. A snapshot can preserve a bug. An old proposal cannot authorize a new
  language rule.

If these disagree, give one small example, its expected and actual outcomes,
and the first phase where they differ. Apply an explicit decision within the
task. If a necessary language decision is still missing, isolate it and finish
the independent work. Never change expectations silently to match a failure.

## Corrective stage after B027

Read [the corrective sequence and follow-ups](docs/typed-ast/after-B027.md)
for B027A–G and any later card it names. Use the actual tracked specification
even when an older card links to an archive layout. Never depend on Downloads.
Use the order B027, B027A through B027G, B028. These are additional cards.
No automatic transition across B027G/B028. Before B028 verify the corrections,
the audit outcome and the owner's explicit decision to proceed. Do not invent
a new language rule to clear a review. Escalate unresolved decisions only
when they affect the current assignment.

## Find the right entry point

| Path | Input and observable result |
|---|---|
| `TACCompilerImpl.compile(source)` | Standalone source to LLTAC. Include any required standard library declarations in the input. |
| `BredToCCompilerFactory` | Loads the standard library, puts its declarations before user code, wires external functions and generates C. |
| `CExecutableBuilder` | Builds a native executable using the runtime and MSVC. Generated C alone cannot prove execution. |

A test passing through one facade says nothing about the other's environment.
For example, if `Just<Int>(7)` resolves only through the root compiler, compare
the available declarations before changing type resolution.

### Where to look

These are starting points at the migration baseline `8c903bb`. Follow actual
callers at HEAD. Some classes move as the cards land.

| Area | Start with | Typical question |
|---|---|---|
| Root application | `BredCompilationFactory.kt`, `StandardLibraryProvider`, `Main.kt` | Which source, externs and diagnostics reach the caller? |
| `:lexer` and `:parser` | `Lexer`, `AbstractSyntaxTreeBuilder` | Are token ranges, grouping and targets correct? |
| `:parser` preparation | `ProgramGlobalContext`, `ProgramTypeResolver`, `TemplateInstantiator` | Which concrete declarations exist after specialization? |
| `:analyzer` | `SemanticAnalyzer.kt` under `src/main/java` | Which declaration, type and call target did analysis select? |
| `:common` and `:tac` | LLTAC instructions, operands, `LLTACGenerator` | Are effects, jumps and calls emitted in the right order? |
| `:c-backend` | `CTranspile`, `runtime.c` at the repository root | Did the failure occur after successful lowering? |

Legacy preparation collects declarations, resolves types, collects again,
instantiates templates, collects again and resolves the resulting program.
Analysis facts belong to that exact final tree. Rebuilding an equal-looking
node can invalidate identity-based lookups. Keep tree, context and facts together.

## Typed AST migration boundaries

- Introduce `:typed-ast` at B006 and `:frontend` at B028. Apply each card's
  constraints at its own stage. Early cards may exercise a new component in
  isolation while production continues to use the old route.
- The target frontend returns one complete `TypedProgram` with concrete
  declarations. Lowering must work from that program alone. Preserve resolved
  symbols. Never look up a binding again by its spelling.
- Keep source errors, unsupported lowering and compiler defects distinct.
  Preserve the diagnostic stage, code and origin. A successful LLTAC result
  does not imply that every construct works in the C backend.
- Preserve evaluation order, single evaluation, short-circuiting, value copies,
  array aliases and control transfer. Check reachable effects separately from
  static validation of unreachable source.
- B102 keeps the old default. B103 switches standalone and B104 switches root.
  B105 checks both defaults and rollback before cleanup. Never retry a failed
  new route through the old generator.
- Leave syntax, the C backend, runtime and ABI unchanged during migration.
  Keep both public paths usable after each card.

## Make the change easy to review

Use the surrounding Kotlin, Arrow and JUnit conventions. Keep necessary wiring,
implementation and tests together. Avoid unrelated formatting, dependency
upgrades, public API churn and speculative abstractions. Update the owning
guide when the task changes documented behavior. Only edit the backlog when
requested. Do not publish commits or pull requests without authorization.

Write down one expected observation by hand and one nearby control. For a bug,
show the original failure. For preservation, establish a passing baseline.
For a new API, add a small executable example. Make each assertion capable
of detecting the specific defect. Avoid bulk snapshot updates.

| Level | What it proves |
|---|---|
| M | A hand-built model accepts a valid tree and rejects a specific broken invariant. |
| F | Source produces the expected concrete declarations, symbol references, types or diagnostic. |
| L | A typed program produces the expected LLTAC behavior or a precise unsupported result. |
| N | A native program actually ran with the expected output and exit status. |

For example, call a generic identity function twice with Int and once with
Double. Expect two concrete signatures and check that both Int calls refer
to the same declaration. Counting functions or comparing generated names
alone misses a wrong call target.

## Writer's verification and handoff

Use JDK 25 and the Gradle wrapper from the root. On Windows use
`.\gradlew.bat`. The `test` selector covers all projects. `:test` selects
only the root, whose test sources are restricted to
`src/test/kotlin/org/nnezh/root`. Confirm discovery in fresh JUnit XML.

Run the card's focused checks and final verification without waiting for a
second prompt. Prepare one self-contained report that a reviewer can audit
without the build directory. In bred-run release it only in phase B.
Identify unverified requirements and a rollback
limited to this change. Return control to bred-run after each card. Otherwise stop.
