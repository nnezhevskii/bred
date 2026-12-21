# bred

Kotlin compiler for the **bred** language (`.bred` files): lexer -> AST -> semantic analysis -> LLTAC (low-level three-address code) -> C -> `.exe`.

## A small program

The root compiler loads [stdlib.bred](stdlib.bred) automatically. This complete
program uses its `Maybe<T>` and `printInt` declarations.

```bred
fun main() {
    val m: Maybe<Int> = Just<Int>(7)
    when (m) {
        Just(n) -> { printInt(n + 1) }
        Nothing -> { println("empty") }
    }
}
```

The `Just` branch binds `n` to 7, so the program prints `8`. Standalone
`TACCompilerImpl.compile(source)` requires the stdlib declarations to be
included in the source if used.

## Pipeline

```text
Parse user source and stdlib.bred separately, then merge roots (stdlib first)
-> collect -> resolve -> collect -> instantiate -> collect -> resolve
-> SemanticAnalyzer -> LLTACGenerator -> CTranspile -> runtime.c + MSVC cl.exe
```

| Stage | Package | Entry |
|-------|---------|-------|
| Lexer | `org.nnezh.lexer` | `Lexer.tokenize()` |
| AST | `org.nnezh.bred.ast` | `AbstractSyntaxTreeBuilder` |
| Semantic | `org.nnezh` | `SemanticAnalyzer` |
| TAC | `org.nnezh.org.nnezh.ICGenerator` | `LLTACGenerator`, `TACCompilerImpl` |
| C backend | `org.nnezh.org.nnezh.compiler` | `CTranspile` |
| Standard library/runtime wiring | `org.nnezh` | `StandardLibraryProvider` |
| Root compile API | `org.nnezh` | `BredToCCompilerFactory`, `CExecutableBuilder` |
| CLI | `org.nnezh` | `Main.kt` |

## Build and test

Use **JDK 25** and the Gradle wrapper from the repository root. Set `JAVA_HOME`
to your local JDK installation. The root compiler looks
for `stdlib.bred` and the executable builder looks for `runtime.c` in the
working directory by default.

```powershell
$env:JAVA_HOME = "C:\Path\To\jdk-25"
.\gradlew.bat test --continue
```

Stack: Kotlin 2.3, Gradle, JUnit 5, arrow-kt, Kover.

The root [Gradle build](build.gradle.kts) runs only tests under
`src/test/kotlin/org/nnezh/root`. Use `test` for all modules or `:test` for the
root suite alone. Native execution tests require [MSVC](#msvc-setup).
The [verification record](docs/README.md#проверка-сборки) lists module counts
and explains how to check for skips.

For a focused check of the conditional branch fixture, run

```powershell
.\gradlew.bat :tac:test --tests '*TACInstructionSequenceTest.isPositive'
```

## Run From CLI

Default input is `examples/3ac.bred`; default output is `main.exe`.

```powershell
.\gradlew.bat run
```

CLI arguments:

```text
.\gradlew.bat run --args="<source.bred> <output.exe> <keep-c>"
```

| Argument | Default | Meaning |
|----------|---------|---------|
| `source.bred` | `examples/3ac.bred` | Input `.bred` file |
| `output.exe` | `main.exe` | Executable to produce; `.exe` is added by the builder if missing |
| `keep-c` | `false` | `true` keeps the intermediate C file next to the output executable |

Example:

```powershell
.\gradlew.bat run --args="examples/3ac.bred build/out/demo.exe true"
```

Enter `42` when the program waits for input. The program prints `value 42` and exits
with code 0. Only the exact argument `true` enables C retention. The build log
reports the actual path, which can differ from `demo.c` if that file exists.

The CLI prints build messages, then launches the executable after the builder reports success. The program inherits console input and output, and the CLI waits for it to finish and returns its exit code. Compilation, build, and launch failures return a non-zero code.

Gradle's `run` task reports a nonzero program exit as a task failure. The JVM
CLI itself propagates the executable's exit code. Generated `main.c`, `*.obj`,
and `*.exe` files are ignored by Git.

## MSVC Setup

The executable builder invokes MSVC through `vcvars64.bat`, then runs `cl.exe`.

Default `vcvars64.bat` path:

```text
C:\Program Files\Microsoft Visual Studio\18\Community\VC\Auxiliary\Build\vcvars64.bat
```

Override it with:

```powershell
$env:VCVARS64_PATH = "C:\Path\To\VC\Auxiliary\Build\vcvars64.bat"
```

The C compiler is invoked with `/Od`; C optimizations are intentionally disabled.

## Root Compile API

There are two independent root-level entities.

### `.bred` File -> C Lines

```kotlin
import arrow.core.Either
import org.nnezh.BredToCCompilerFactory
import org.nnezh.CExecutableBuilder

val compiler = BredToCCompilerFactory().create()
val result: Either<List<String>, List<String>> = compiler.compile("examples/3ac.bred")
```

Result shape:

- `Left(List<String>)` carries read, lexing, parsing, resolution, specialization, semantic, TAC, or C generation errors.
- `Right(List<String>)`: generated C body lines, without `runtime.c` prepended.

Before type resolution, this layer parses root-level `stdlib.bred` and merges
its declarations before the user program. Stdlib read, lexer, or parser
failures are returned with a `Standard library error:` prefix.

This layer only compiles to C lines. A successful result can lack `main` or
contain calls to externs that the bundled runtime does not implement.
[Native build limits](docs/3ac_to_c_generation.md#98-completeness-boundaries)
and [extern availability](docs/semantic_analysis_draft.md#12-standard-library-and-extern-functions)
describe these cases.

### C Lines -> `.exe`

```kotlin
// Continue from the compile result above.
val cLines = result.fold({ errors -> error(errors.joinToString("\n")) }, { it })
val build = CExecutableBuilder().buildResult(
    cLines = cLines,
    outputExe = java.nio.file.Path.of("build/out/program.exe"),
    keepIntermediateC = false,
)
build.messages.forEach(::println)
check(build.isSuccess)
```

For programmatic success/failure handling, use
`buildResult(cLines, Path.of("build/out/program.exe"))`. It returns
`CBuildResult(executable: Path?, messages: List<String>)`; `isSuccess` is true
only when a newly produced executable has been installed at the output path.
The legacy `build` overloads return the same messages.

What it does:

1. Reads the configured runtime file. The CLI passes `StandardLibraryProvider.runtimePath`.
2. Prepends the runtime to `cLines`.
3. Writes an intermediate `.c` file next to the output executable.
4. Runs MSVC `cl.exe` through `vcvars64.bat` with `/Od`.
5. Produces the requested `.exe`.
6. Deletes the intermediate `.c` file unless `keepIntermediateC = true`.
7. Returns the installed executable path on success and the build messages in `CBuildResult`.

An existing C file is never overwritten or deleted. If the implicit C name is
occupied, the builder creates a unique sibling; an explicitly supplied
`intermediateCFile` must not exist. The compiler builds into a private staging
directory. A successful build replaces an existing output executable. A failed build preserves the previous executable and cannot report
it as new output. MSVC receives `/utf-8`; string lengths are byte lengths.

The builder reports ordinary build problems in the returned message list: missing `runtime.c`, missing `vcvars64.bat`, compiler failures, interrupted compiler runs, missing output executable, and I/O failures.

## Language Status

**Implemented:** functions, `val`/`var`, `if`/`while`/`for`, assignments, calls, operators, implicit `stdlib.bred`, extern C function signatures, static arrays, global arrays and scalar literal constants, product types and field access, sum types with payload patterns in statement `when`, and typeclass/template specialization. Strings use UTF-8 bytes and support copying, concatenation, content comparisons, and embedded NUL.

**Not implemented / restricted:** global `var`, `else if`, inferred `val x = expr`, mutable static array declarations, general postfix chains, and value-producing `when`. Global initializers support primitive literals and unary `-`/`!`; arbitrary constant expressions and calls are not supported.

Products may refer to later declarations, and empty products support
zero-argument construction. The [C backend](docs/3ac_to_c_generation.md#41-struct-definitions)
orders definitions by their fields and reports cycles in by-value layouts.
Generic products can appear in fields and sum payloads. Recursive template
expansion is diagnosed during specialization.

For values of the same type, `==` compares products field by field and sums
by their tag and active payload. `!=` negates this result. Two arrays compare
equal when they refer to the same storage.

An array binding without a size such as `val b: Array<Int> = a` shares storage
with `a`. A `var` reference can be rebound. Empty arrays are valid and have no
valid index. The analyzer rejects indexing known empty arrays and storing
references into nested array slots. There are no runtime bounds checks.
Returning a reference that may point to a local array produces [`UNSAFE_ARRAY_RETURN`](docs/semantic_analysis_draft.md#85-returning-arrays).

For an executable, declare one `main(): Unit` or `main(): Int` with no parameters.
Unit main exits with code 0; Int main returns its result as the process exit code.
Other signatures produce a diagnostic before native compilation.

Known gaps and follow-ups: [`docs/TODO.md`](docs/TODO.md).

## Documentation

See the [development roadmap](docs/ROADMAP.md) for the next compiler fixes,
their acceptance tests and the proposed first language extension.

The [documentation index](docs/README.md) links to the compiler guides,
[compatibility notes](docs/README.md#совместимость) and project rules.
For language questions, start with the [grammar](docs/grammar.md) and
[semantic checks](docs/semantic_analysis_draft.md). For compiler changes,
follow the [pipeline](docs/PARSER_ANALYZER_INTERACTION.md) from parsing to TAC
and the [C backend](docs/3ac_to_c_generation.md) from TAC to generated code.

**Stable integration fixture:** [`test-fixtures/deploymentHealthRadar.bred`](test-fixtures/deploymentHealthRadar.bred), checked by parser, analyzer, and root API tests. It uses `Maybe` from `stdlib.bred`.

## Examples

Checked on 2026-12-15 with the root compiler and MSVC at `8ba24ae`.
All five programs that built exited with code 0. The two interactive examples
received `42` on standard input.

| Source | Observed result |
|---|---|
| [3ac.bred](examples/3ac.bred) | Built and ran. The interactive Maybe/when demo printed `value 42` for input `42`. |
| [difficult.bred](examples/difficult.bred) | Ran the arena simulation, printed the leaderboard and read an integer at the end. |
| [type_system_flex.bred](examples/type_system_flex.bred) | Ranked Int, Signal, Strategy and Verdict using typeclass instances. |
| [sandbox.bred](examples/sandbox.bred) | Empty `main`. Exited without printing anything. |
| [simple.bred](examples/simple.bred) | Generated C. The linker reports LNK1561 because there is no `main`. |
| [max.bred](examples/max.bred) | Parser rejects the untyped declaration `val z = ...` at line 20. |
| [ai_generated.bred](examples/ai_generated.bred) | Semantic analysis reports a missing return in `add` and an unknown variable `total` at 22:5. |
| [deploymentHealthRadar.bred](test-fixtures/deploymentHealthRadar.bred) | Ran the integration fixture with stdlib. The last line was `reason: offline service blocks deploy`. |

## Tests

- **Lexer/parser/analyzer:** module tests under `lexer/`, `parser/`, and `analyzer/`.
- **Root API:** `org.nnezh.root.BredCompilationFactoryTest`.
- **C backend:** `c-backend/src/test/kotlin`; covers array pointers, local/global static arrays, string concat, C string literal escaping, and logical `!`.
- **TAC sequences** — [TACInstructionSequenceTest](tac/src/test/kotlin/org/nnezh/lltag/TACInstructionSequenceTest.kt) checks typed instructions, operands and jump targets for the [Bred fixtures](tac/src/test/resources/).
- **Native regressions:** root execution tests compile with MSVC and verify output, exit codes, and timeouts. They are skipped when MSVC is unavailable. See [array](src/test/kotlin/org/nnezh/root/ArrayExecutionTest.kt), [product and sum](src/test/kotlin/org/nnezh/root/ProductFieldExecutionTest.kt) and [equality](src/test/kotlin/org/nnezh/root/EqualityExecutionTest.kt) cases.
