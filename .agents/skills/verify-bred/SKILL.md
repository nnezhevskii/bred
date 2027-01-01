---
name: verify-bred
description: Run the writer's final Bred checks after implementation. Produce a portable report with command exit codes, JUnit XML counts, compiler entry points and compileClasspath evidence. Exclude read-only reviews.
---

# Verify the writer's final change

Run the checks yourself from the Bred root on JDK 25. Use `.\gradlew.bat`
on Windows. Keep evidence for the final version of the change. After editing
again, repeat affected checks and the full build.

Preserve the complete ID, including any B027 suffix. For B027D distinguish
the temporary investigation from the final unmodified green suite. Attach
both results. For B027F distinguish JVM controls from actual native execution.

## Range isolation

Verify only the active card. Use its pre-card working tree as the comparison
base, even when HEAD is unchanged. For each card run fresh focused checks,
required dependency checks and the full build. Save this card's evidence
before another invocation overwrites XML. Never reuse another card's run,
sum repeated suites across cards or treat a later green build as proof of
an earlier checkpoint. Label the report with the current ID and predecessor.

## 1. Identify the change and run the checks

1. Record the card, specification revision, comparison base, HEAD, operating
   system, JDK, `./gradlew --version` and `./gradlew projects`. Inspect
   `git status --short --untracked-files=all`. Separate your changed and new
   files from existing local work. For a dirty baseline, describe how to
   distinguish the card's diff from earlier edits.
2. Run the card's commands, including focused tests. Save each run's results
   before another run overwrites them. Check the dependencies below. Finish
   with `./gradlew build --continue --rerun-tasks`. Run identical commands
   only once for the same final state. A separate required `test` invocation
   still needs its own result.
3. Capture each command's exit code immediately. Use `$?` in Bash for a
   direct command or `$LASTEXITCODE` in PowerShell for a native process.
   When piping through tee, capture the wrapper's own status. For a command
   that could not start, write "not run", the reason and "no exit code".
4. Preserve the first relevant error and any retry result. Never disable a
   failing test to obtain a successful build. Do not execute undefined native
   behavior or allocate huge arrays for frontend boundary checks.

## 2. Check compileClasspath

Run these for existing modules, plus any required by the card.

~~~sh
./gradlew :tac:dependencies --configuration compileClasspath
./gradlew :typed-ast:dependencies --configuration compileClasspath
~~~

Copy the configuration header and project dependency lines. Preserve indentation,
repeat markers, unresolved entries and FAILED lines. If no project dependencies
appear, include the entire configuration tree so the reader can check absence.
A successful command can still print resolution failures.

- Before a module exists, show the relevant projects output and mark the check
  inapplicable. If the assigned card requires the missing module, report a defect.
- From B006, `:typed-ast` must have no Bred project dependencies.
- From B108, `:tac` must exclude `:parser`, `:lexer` and `:analyzer` even
  transitively on compileClasspath. Record earlier graphs without imposing
  this final constraint. At B108 also inspect LLTACGenerator imports directly.

## 3. Account for the tests

Record the full build's start and end times. Match its test task outcomes to
fresh `build/test-results/test/TEST-*.xml` files under each project, including
the root. Parse XML with an XML parser. Exclude stale files and separate runs.
If freshness is uncertain, flag the gap.

- Sum tests, failures, errors and skipped from the suite headers per module.
  Compute `passed = tests - failures - errors - skipped`. Cross-check testcase
  entries. Keep focused counts outside the full-build total.
- Include verbatim opening testsuite tags for the card's key suites and every
  suite with failures, errors or skips. Name affected methods and explain
  differences from the baseline. Include relevant testcase evidence when
  method discovery or skipping matters.
- Report NO-SOURCE, SKIPPED, missing XML and unexpected cached results
  explicitly. A task that did not execute cannot prove a fresh pass.
- Map each acceptance requirement to an executed class and method or to its
  required non-test evidence. Starting at B003, locate both
  `BredAutonomousSmokeTest` and `BredRootSmokeTest`. Before then show the
  actual checks for each entry point. Root test discovery is restricted to
  `src/test/kotlin/org/nnezh/root`.
- If MSVC is unavailable, state "Native execution was not verified." A skipped
  optional native check is a limitation. A missing mandatory check leaves the
  card unverified.

## 4. Prepare one portable report

For a standalone check, return the report in chat. Within bred-run retain
it in the writer context until phase B. Never put this handoff in the
checkout. Required card deliverables such as baseline.md remain reviewable.
For inventory claims, document the population, unit of counting, inclusion
and exclusion rules, method, and per-category counts. Explain what establishes
completeness independently of the extraction method. For method anchors
include the actual target method, not just file and line existence.

Use the following headings and table columns. Put raw excerpts in fenced
blocks. The reviewer must be able to check arithmetic from the pasted text.

~~~text
Card and spec | base and HEAD | working tree | changed and new paths
OS | JDK | Gradle | modules
Command | exit code | result or blocker
Full build time window
Module | task outcome | XML files | tests | passed | failures | errors | skipped
Full build total
XML excerpts and failed, errored or skipped methods | baseline differences
Requirement | M/F/L/N or other check | class.method or evidence | observation
Standalone path | root path | native execution
compileClasspath by module | raw excerpts | stage-specific assessment
Remaining gaps | rollback | conclusion
~~~

Distinguish a clean pass, a run with skips, a failure and insufficient evidence.
Do not declare a card complete while required checks remain unproven.
