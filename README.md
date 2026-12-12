# bred

Kotlin compiler for the **bred** language (`.bred` files): lexer -> AST -> semantic analysis -> LLTAC (low-level three-address code) -> C -> `.exe`.

## Pipeline

```text
.bred source + implicit stdlib.bred -> Lexer -> Parser / AST -> TemplateInstantiator -> SemanticAnalyzer -> LLTACGenerator -> CTranspile -> runtime.c + MSVC cl.exe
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

Requires **JDK 25**. The project currently uses `azul-25.0.3` locally.

```powershell
$env:JAVA_HOME = "C:\Users\Nikita\.jdks\azul-25.0.3"
.\gradlew test
```

Stack: Kotlin 2.3, Gradle, JUnit 5, arrow-kt, Kover.

The 2026-12-12 repair and review follow-up pass all 570 tests, including native
MSVC execution. See the [repair report](docs/REPAIR_REPORT_2026-12-12.md) for
changes, remaining limitations, and compatibility notes: Int token magnitudes
are now Long, generated user C function names are internal, and the CLI defaults
to removing intermediate C files unless `keep-c=true`.

Documented follow-ups live in `docs/TODO.md`. A green module smoke test is:

```powershell
.\gradlew :parser:test :analyzer:test :tac:test :c-backend:test :test
```

## Run From CLI

Default input is `examples/3ac.bred`; default output is `main.exe`.

```powershell
.\gradlew run
```

CLI arguments:

```text
.\gradlew run --args="<source.bred> <output.exe> <keep-c>"
```

| Argument | Default | Meaning |
|----------|---------|---------|
| `source.bred` | `examples/3ac.bred` | Input `.bred` file |
| `output.exe` | `main.exe` | Executable to produce; `.exe` is added by the builder if missing |
| `keep-c` | `false` | `true` keeps the intermediate C file next to the output executable |

Example:

```powershell
.\gradlew run --args="examples/3ac.bred build/out/demo.exe true"
```

The CLI prints build messages, then launches the executable after the builder reports success. The program inherits console input and output, and the CLI waits for it to finish and returns its exit code. Compilation, build, and launch failures return a non-zero code.

Generated root-level artifacts such as `main.c`, `main.obj`, and `main.exe`
are ignored. If they were tracked in an older checkout, remove them from the
index once with `git rm --cached -- main.c main.obj`.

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
val compiler = BredToCCompilerFactory().create()
val result: Either<List<String>, List<String>> = compiler.compile("examples/3ac.bred")
```

Result shape:

- `Left(List<String>)`: source read errors, lexer errors, parser errors, template instantiation errors, semantic errors, or C generation errors.
- `Right(List<String>)`: generated C body lines, without `runtime.c` prepended.

Before type resolution, this layer parses root-level `stdlib.bred` and merges
its declarations before the user program. Stdlib read, lexer, or parser
failures are returned with a `Standard library error:` prefix.

This layer only compiles to C lines. It does not write files and does not call a C compiler.

### C Lines -> `.exe`

```kotlin
val cLines: List<String> = ...
val messages: List<String> = CExecutableBuilder().build(
    cLines = cLines,
    outputExe = "build/out/program.exe",
    keepIntermediateC = false,
)
```

For programmatic success/failure handling, use
`buildResult(cLines, Path.of("build/out/program.exe"))`. It returns
`CBuildResult(executable: Path?, messages: List<String>)`; `isSuccess` is true
only when a newly produced executable has been installed at the output path.
The legacy `build` overloads return the same messages.

What it does:

1. Reads `runtime.c` from the active `StandardLibraryProvider`.
2. Prepends the runtime to `cLines`.
3. Writes an intermediate `.c` file next to the output executable.
4. Runs MSVC `cl.exe` through `vcvars64.bat` with `/Od`.
5. Produces the requested `.exe`.
6. Deletes the intermediate `.c` file unless `keepIntermediateC = true`.
7. Returns compiler output and I/O/build messages as `List<String>`.

An existing C file is never overwritten or deleted. If the implicit C name is
occupied, the builder creates a unique sibling; an explicitly supplied
`intermediateCFile` must not exist. The compiler builds into a private staging
directory. A failed build preserves the previous executable and cannot report
it as new output. MSVC receives `/utf-8`; string lengths are byte lengths.

The builder reports ordinary build problems in the returned message list: missing `runtime.c`, missing `vcvars64.bat`, compiler failures, interrupted compiler runs, missing output executable, and I/O failures.

## Language Status

**Implemented:** functions, `val`/`var`, `if`/`while`/`for`, assignments, calls, operators, implicit `stdlib.bred`, extern C function signatures, static arrays, global arrays and scalar literal constants, product types and field access, sum types with payload patterns in statement `when`, and typeclass/template specialization. Strings use UTF-8 bytes and support copying, concatenation, content comparisons, and embedded NUL.

**Not implemented / restricted:** global `var`, `else if`, inferred `val x = expr`, mutable static array declarations, general postfix chains, and value-producing `when`. Global initializers support primitive literals and unary `-`/`!`; arbitrary constant expressions and calls are not supported.

The executable entry point is `main(): Unit` or `main(): Int`, with no parameters.
Unit main exits with code 0; Int main returns its result as the process exit code.
Other signatures produce a diagnostic before native compilation.

Known gaps and follow-ups: [`docs/TODO.md`](docs/TODO.md).

## Documentation

| File | Contents |
|------|----------|
| [`docs/grammar.md`](docs/grammar.md) | Syntax reference (lexer, parsers, EBNF) |
| [`docs/semantic_analysis_draft.md`](docs/semantic_analysis_draft.md) | Semantic passes, errors, known gaps |
| [`docs/TODO.md`](docs/TODO.md) | Actionable items (G-IDs) |
| [`skills/`](skills/) | Agent rules for tests, grammar maintenance, reviews |

**Stable integration fixture:** [`test-fixtures/deploymentHealthRadar.bred`](test-fixtures/deploymentHealthRadar.bred), checked by parser, analyzer, and root API tests. It uses `Maybe` from `stdlib.bred`.

## Examples

| File | Role |
|------|------|
| `test-fixtures/deploymentHealthRadar.bred` | Stable integration fixture |
| `examples/ai_generated.bred` | Larger example; not a root test source set |
| `examples/3ac.bred` | Interactive `Maybe<Int>` and `when` demo (default CLI input) |
| `examples/simple.bred`, `max.bred`, `sandbox.bred` | Ad-hoc scratch (non-normative) |

## Tests

- **Lexer/parser/analyzer:** module tests under `lexer/`, `parser/`, and `analyzer/`.
- **Root API:** `org.nnezh.root.BredCompilationFactoryTest`.
- **C backend:** `c-backend/src/test/kotlin`; covers array pointers, local/global static arrays, string concat, C string literal escaping, and logical `!`.
- **TAC sequences** — [TACInstructionSequenceTest](tac/src/test/kotlin/org/nnezh/lltag/TACInstructionSequenceTest.kt) checks typed instructions, operands and jump targets for the [Bred fixtures](tac/src/test/resources/).
- **Native regressions:** root execution tests compile with MSVC and verify output, exit codes, and timeouts. They are skipped when MSVC is unavailable. See the [December repair report](docs/REPAIR_REPORT_2026-12-12.md) for verified changes and remaining limits.
