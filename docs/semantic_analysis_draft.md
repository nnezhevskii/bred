# bred - Semantic Analysis

This document describes the current `analyzer` module. The older semantic code
under the main source tree is intentionally out of scope.

Source of truth:

- `analyzer/src/main/java/org/nnezh/SemanticAnalyzer.kt`
- `analyzer/src/main/java/org/nnezh/TypeValidator.kt`
- `analyzer/src/main/java/org/nnezh/SemanticError.kt`
- `analyzer/src/test/kotlin/org/nnezh/SemanticAnalyzerTest.kt`
- `analyzer/src/test/kotlin/org/nnezh/SemanticAnalyzerTestSupport.kt`
- shared context and signatures in `common` and `parser/src/main/.../context`
- compiler-wide type ownership in the [type system guide](type_system.md)

## 1. Public API

```kotlin
class SemanticAnalyzer(val globalContext: ProgramGlobalContext) {
    fun analyze(root: ProgramRoot): Either<List<SemanticError>, List<SemanticError.SemanticWarning>>
    fun analyzeWithResult(root: ProgramRoot): Either<List<SemanticError>, SemanticAnalysisResult>
}
```

Result shape:

- `Left(List<SemanticError>)`: at least one critical semantic error.
- `Right(List<SemanticWarning>)`: no critical errors; warnings may be present.

The warning-list shape belongs to `analyze`. `analyzeWithResult` returns
`Right(SemanticAnalysisResult)` with `warnings`, `expressionTypes`,
`resolvedSymbols`, `resolvedCalls`, and `resolvedVariants`. All four fact maps use AST object
identity. Root/TAC compilation currently consumes the facts but does not expose
warnings in its successful result (G-103).

Tests normally require no errors and no warnings unless a warning is the
expected result.

## 2. Setup Before Traversal

The ordinary analyzer test pipeline is:

```text
source -> Lexer -> AbstractSyntaxTreeBuilder -> ProgramContextCollector
       -> ProgramTypeResolver -> ProgramContextCollector -> SemanticAnalyzer
```

Template/typeclass integration tests use the full front half of the compiler:

```text
source -> Lexer -> AbstractSyntaxTreeBuilder -> ProgramContextCollector
       -> ProgramTypeResolver -> ProgramContextCollector -> TemplateInstantiator
       -> ProgramContextCollector -> ProgramTypeResolver
       -> SemanticAnalyzer
```

`ProgramContextCollector` builds a `ProgramGlobalContext`, and
`ProgramTypeResolver` turns parser-level `TypeRef` values into context-owned
`TypeSign` instances before semantic analysis. The context records:

- primitive types `Int`, `Long`, `Double`, `String`, `Boolean`, and `Unit`;
- user-declared product and sum types from `ProgramRoot.types`;
- product fields and product mutability metadata;
- sum variants and constructor metadata;
- declared functions;
- typeclasses;
- instances;
- extern C function metadata whose signatures are resolved through the same
  context registry.

The root compiler parses root-level `stdlib.bred` and merges it before the user
program before this pipeline starts. The semantic analyzer therefore sees bred
stdlib declarations as ordinary declarations that happen to appear first.

`SemanticAnalyzer` registers `globalContext.externFunctionSignatures` before analyzing
the program, so externs used by semantic analysis and template instantiation
come from the same registry.

The analyzer expects a resolved AST. Running it directly on parser output can
produce false mismatches such as `TypeRef("String")` versus the context-owned
`String` type. Active compiler entry points run `ProgramTypeResolver` before
semantic analysis.

The analyzer then:

1. visits global variables;
2. registers user function signatures;
3. visits the program's functions.

Typeclass and instance declarations are not visited by the semantic analyzer.
They are accepted by the parser and are mainly consumed by template
instantiation.

## 3. Scope Model

The analyzer uses an internal recursive `Scope`.

Each scope contains:

- variable bindings: `name -> (TypeSign, isMutable)`;
- a shared identity table for expression types:
  `IdentityHashMap<ExpressionASTNode, TypeSign>`;
- shared identity tables `resolvedSymbols` for bindings and `resolvedCalls`
  for selected signatures and target kinds (including bare nullary constructors);
- a shared identity table `resolvedVariants` from each variant pattern of a `when`
  to the variant it selected. Value patterns are ordinary expressions and have no entry;
- registered function signatures;
- the expected return type for the current function;
- a flag controlling local control-flow checks.

Variable lookup walks parent scopes. Function lookup walks parent scopes and
matches exact name plus exact argument type list.

Array variables are represented by context-owned `Array<T>` `TypeSign` values
created with `ProgramGlobalContext.arrayOf(elementType)`. Consumers should use
`type.isArray`, `type.elementTypeOrNull`, and `type.arguments` instead of
matching the raw type name.

Array parameters are converted to the same representation during function
signature registration and when function arguments are put into scope. Top-level
static array declarations (`val name: T[n]`) are also bound as `Array<T>`; their
initializer, when present, is checked for exact size and element type.

## 4. Diagnostics

`SemanticErrorType` currently contains:

```text
VARIABLE_OVERSHADOW
VARIABLE_REDECLARATION
UNKNOWN_VARIABLE
VARIABLE_CHANGING_IMMUTABLE
UNEXPECTED_LVALUE
FUNCTION_NOT_FOUND
FUNCTION_IS_USED_AS_VARIABLE
REDEFINE_FUNCTION
FUNCTION_EXISTS_BUT_WRONG_ARGUMENTS
COULDNT_RESOLVE_ARGUMENT_TYPE
TYPE_CHECKER_INCOMPATIBLE_TYPES
TYPE_CHECKER_INCONSISTENT_ARRAY_TYPE
ARRAY_INDEX_IS_NOT_INTEGER
INVALID_AMOUNT_OF_ARGUMENTS_IN_ARRAYS_INITIALIZATION
ARRAY_IS_EXPECTED_BUT_GOT_SCALAR
CONSTRUCTOR_IS_EXPECTED
CONSTRUCTOR_IS_FOUND_BUT_WRONG_ARGUMENTS
BLOCK_CONTAINS_MORE_THAN_ONE_RETURN
BLOCK_CONTAINS_CODE_AFTER_RETURN
METHOD_HAS_NO_RETURN
METHOD_HAS_WRONG_RETURN
UNSAFE_ARRAY_RETURN
UNSAFE_ARRAY_STORE
EMPTY_ARRAY_ACCESS
EXPLICIT_RETURN_IS_EXPECTED
UNKNOWN_FIELD
```

Current emitted wrappers:

| Wrapper | Critical |
|---------|----------|
| `VariableScopeSemanticError` | yes |
| `FunctionSemanticError` | yes |
| `TypeSemanticError` | yes |
| `ControlFlowSemanticError` | value supplied at creation; current errors are critical |
| `SemanticWarning` | no |

Each wrapper can carry an optional `SemanticDiagnosticDetail`. The detail does
not change semantic behavior; it only gives the formatter enough context to
produce human-readable diagnostics. Existing wrapper constructors remain
compatible because the detail parameter has a default value.

`SemanticDiagnosticFormatter` is the shared user-facing formatter for the active
pipeline. `BredToCCompiler` and `TACCompilerImpl` use it when reporting semantic
failures. The formatter prefers exact detail data such as variable names,
expected/actual types, call argument types, overload candidates, and array
sizes. If a diagnostic has no detail, it falls back to the error type plus an AST
node summary. Source positions are best-effort: variable and operator based
nodes use existing token/operator positions, while statement-level nodes without
stored spans are described by subject.

Example formatted diagnostics:

```text
Semantic error UNKNOWN_VARIABLE at 2:18: unknown variable 'missing'.
Semantic error TYPE_CHECKER_INCOMPATIBLE_TYPES: cannot initialize 'n: Int': expected Int, got String.
Semantic error FUNCTION_EXISTS_BUT_WRONG_ARGUMENTS: no overload of 'takeInt' accepts (String); candidates: takeInt(Int): Unit.
```

`VARIABLE_OVERSHADOW` is emitted as a warning, not as a critical error.

Some enum values exist but are not covered by current tests or are not normally
emitted by the current analyzer, for example `FUNCTION_IS_USED_AS_VARIABLE` and
`METHOD_HAS_NO_RETURN`.

## 5. Variables

### 5.1 Declarations

For scalar local declarations:

1. Hide the declared name while analyzing the initializer, so self-reference
   reports `UNKNOWN_VARIABLE`.
2. Analyze the initializer expression and require its type to equal the declared type.
3. Register the declaration once. A name already in the current scope produces
   `VARIABLE_REDECLARATION`; a name found only in a parent scope produces
   `VARIABLE_OVERSHADOW`. Successful registration allocates the binding's symbol ID.
   The saved right border of a `for` has no name in the source and never produces this warning.

The same redeclaration and shadowing policy is used for global scalar
variables.

### 5.2 Assignment

Assignments require a parser-level left value:

- variable expression;
- array element access;
- product field access chain rooted at an identifier.

The analyzer additionally:

- analyzes the left side;
- analyzes the right side;
- rejects assignment to immutable scalar variables with
  `VARIABLE_CHANGING_IMMUTABLE`;
- rejects product field assignment with `VARIABLE_CHANGING_IMMUTABLE` unless
  the final owner product type in the field chain was declared with `mut`;
- requires left and right types to be equal.

Array element assignment is allowed even when the array binding was declared
with `val`; mutability is checked only for scalar variable lvalues.

Product field assignment depends on product type mutability, not on the root
binding. For example, `val counter: Counter = ...` may still assign
`counter.value = ...` when `Counter` is declared as `type mut Counter(...)`.

## 6. Functions

### 6.1 Registration

Before function bodies are analyzed, user functions are registered after global
variables are processed.

A user function signature is:

```text
name + argument `TypeSign` list from the active `ProgramGlobalContext`
```

Return type and parameter names are not part of duplicate detection. Therefore
same name and same argument types with a different return type is
`REDEFINE_FUNCTION` when sent directly to the analyzer. In the full pipeline,
ordinary overloads with distinct signatures may fail earlier in template
instantiation with `Generated function name collision` (G-87).

Array parameters are registered as `Array<elementType>`:

```text
fun take(values: Int[])
```

is registered as:

```kotlin
FunctionSignature("take", listOf(context.arrayOf(context.intType)), ...)
```

### 6.2 Calls

For a function call:

1. Analyze all argument expressions.
2. Read each argument type from the expression type table.
3. Resolve a function by exact name and exact positional argument types.
4. If no function signature matches, try constructor metadata by exact
   constructor name and argument types. Product constructors return the product
   type; sum variant constructors return the owning sum type.
5. If constructors exist for this name, require exactly one match. Both
   zero matches and multiple matches produce `CONSTRUCTOR_IS_FOUND_BUT_WRONG_ARGUMENTS`.
6. If function candidates exist for the name but no function matches and there
   are no constructor candidates, emit `FUNCTION_EXISTS_BUT_WRONG_ARGUMENTS`.
7. If no function or constructor with that name exists, emit
   `FUNCTION_NOT_FOUND`.
8. Store the resolved result type and `ResolvedCallTarget(signature, kind)` on
   the call expression. A matching function has kind `FUNCTION`, even if its
   name also names a constructor. Constructor selection records either
   `PRODUCT_CONSTRUCTOR` or `SUM_CONSTRUCTOR`; lowering does not repeat lookup.

For a sum variant nested inside a generic call, [template instantiation](type_system.md#8-template-instantiation)
also checks for a matching function before using the variant's result type.
Forward function references are valid because all user functions are registered
before bodies are visited. Global initializers are analyzed earlier, before
user function registration (G-50).

Function names are not first-class values. A bare function name in expression
position is analyzed as a variable and normally produces `UNKNOWN_VARIABLE`.
Bare nullary constructor names, such as `Nothing`, are accepted as expressions
when exactly one zero-argument constructor with that name is visible in the
global context.

For example, suppose both `type A = Take(value: Int) | Empty` and
`type B = Take(value: Int) | Empty` are in scope. In a function body,
`val a: A = Take(2)` fails at step 5. The declared result type does not
break the tie. A bare `Empty` produces `UNKNOWN_VARIABLE` when no variable
of that name exists. Inside a generic identity call, `id(Take(2))` fails
earlier during specialization with `Cannot infer return type for function Take`.
These three cases are tracked together under [G-72](TODO.md#g-72).

## 7. Expression Type Rules

Literal types:

| Expression node | Type |
|-----------------|------|
| `IntLiteralExpressionASTNode` | `Int` |
| `LongLiteralExpressionASTNode` | `Long` |
| `DoubleLiteralExpressionASTNode` | `Double` |
| `StringLiteralExpressionASTNode` | `String` |
| `BooleanLiteralExpressionASTNode` | `Boolean` |

Variables read their type from scope. Function calls read their result type
from the resolved signature.

### 7.1 Unary Operators

`TypeValidator.produceUnaryType` defines:

| Operator | Operand type | Result |
|----------|--------------|--------|
| `-` | `Int` | `Int` |
| `-` | `Long` | `Long` |
| `-` | `Double` | `Double` |
| `!` | `Boolean` | `Boolean` |

Other operands produce `TYPE_CHECKER_INCOMPATIBLE_TYPES`.

The analyzer stores the produced type on the unary expression node.

### 7.2 Binary Operators

`OperatorTypeRules.produceBinaryType`, shared by template instantiation and the
analyzer's `TypeValidator` facade, defines:

| Operators | Accepted operands | Result |
|-----------|-------------------|--------|
| `==`, `!=` | equal types | `Boolean` |
| `+` | `Int`/`Int`, `Long`/`Long`, `Double`/`Double`, `String`/`String` | operand type |
| `-`, `*`, `/` | `Int`/`Int`, `Long`/`Long`, `Double`/`Double` | operand type |
| `%` | `Int`/`Int`, `Long`/`Long` | operand type |
| `&&`, `\|\|` | `Boolean` and `Boolean` | `Boolean` |
| `<`, `>`, `<=`, `>=` | numeric/numeric or `String`/`String` | `Boolean` |

Products of the same type compare field by field. Empty products of that
type compare equal. Sums compare tags and the payload of the selected variant.
Nested values follow the same rules. String operators compare content through
`bred_compare_string`, including embedded NUL. Arrays compare by storage identity.
The [C backend](3ac_to_c_generation.md#74-binary-operations) implements `!=`
as the negation of structural equality for products and sums.
Both sides of `&&` and `||` are evaluated
during lowering, including calls with side effects.

There is no numeric promotion for arithmetic. `Int + Double`, `Int + Long`,
and `Long + Double` are rejected.

Note: the implementation of relational operators accepts mixed
`Int`/`Long`/`Double` comparisons because it checks that both operands are
numeric, not that they are equal. This is tracked in `docs/TODO.md`.

## 8. Arrays

### 8.1 Local Arrays

For a local static array declaration:

```bred
val values: Int[3] = [1, 2, 3]
```

the analyzer:

1. analyzes the initializer list when present;
2. checks that initializer length equals declaration size;
3. checks that the initializer element type equals the declared element type;
4. puts the variable as `Array<Int>` in scope.

`val values: Int[3]` without initializer is valid and puts `Array<Int>` in
scope.

Empty initializer lists are valid only when the declared size is `0`.

### 8.2 Global Static Arrays

Top-level immutable static arrays use the same scope representation as local
arrays:

```bred
val values: Int[3] = [1, 2, 3]
```

The analyzer binds `values` as `Array<Int>`, so `values[0]` and calls expecting
`Int[]` work from function bodies. Global array initializers are checked for
exact size, homogeneous element type, and declared element compatibility.
The array name is hidden while its own initializer is analyzed, so
`val values: Int[1] = [values[0]]` reports `UNKNOWN_VARIABLE`.

### 8.3 Array Initialization Expressions

Initializer lists are accepted only directly in local or global static array
declarations. In return values, scalar initializers, call arguments, operators,
or nested initializer elements they produce a semantic diagnostic, including
the empty list. They are not general array values.

Each element is analyzed. If the set of element types has more than one member,
the analyzer emits `TYPE_CHECKER_INCONSISTENT_ARRAY_TYPE`.

For a non-empty homogeneous list, the expression type is the element type.
For an empty list, no element type is stored; size checking still happens at
the declaration node.

### 8.4 Array Access

For `values[index]`, the analyzer:

1. resolves `values`;
2. requires `type.isArray`;
3. analyzes `index`;
4. requires the index type to be `Int`;
5. rejects access to a known empty array with `EMPTY_ARRAY_ACCESS`;
6. stores `type.elementTypeOrNull` on the access expression.

Using array access on a scalar variable produces `ARRAY_IS_EXPECTED_BUT_GOT_SCALAR`.

The empty-array check covers local and global sized declarations and chains
of immutable references. A rebindable `var`, a parameter or a call result
does not carry a known length. There is no general runtime bounds check.
Storing an array reference into a nested slot is rejected with
`UNSAFE_ARRAY_STORE` because that slot may outlive the referenced array.
This conservative rule also rejects stores of caller-owned array references.

### 8.5 Returning Arrays

After checking the return type, the analyzer checks whether the array's
storage can outlive the current call. A failed check produces
`UNSAFE_ARRAY_RETURN` on the explicit return, before TAC generation.

- Parameters and globals can be returned. A local sized array cannot.
- A local `val` alias inherits the result for its initializer at declaration
  time. Later shadowing does not affect that binding.
- A function call returning an array is safe to return only if every array
  argument is safe to return. The check applies recursively to nested calls
  and also runs on specialized functions.
- The check is conservative. A `var` reference could be rebound and is
  rejected even if it happens to be unchanged. The analyzer does not infer
  which argument a particular callee returns. Other array expressions whose
  lifetime is unknown are rejected as well.

Passing a local array to a function and using the result inside the caller
is valid. For instance, `val view: Array<Int> = pass(local)` can be indexed
while `local` is alive, but `return view` would let it escape.

## 9. Product and Sum Types

Product and sum declarations themselves are collected and resolved before the
analyzer walks functions. Direct visit branches for `DeclareProductTypeASTNode`,
`DeclareSumTypeASTNode`, sum variants, and sum variant fields are no-ops in the
analyzer because the active metadata is already in `ProgramGlobalContext`.

### 9.1 Product Constructors and Fields

Product constructor calls use ordinary call syntax and are resolved through
constructor metadata after ordinary functions:

```bred
type Person(name: String, age: Int)

fun age(): Int {
    val person: Person = Person("Nika", 7)
    return person.age
}
```

The argument list must match the product fields exactly by type and position.

Field access chains are resolved from the root variable through product
metadata. Each intermediate field must itself be a product type when another
field follows. Unknown fields produce `UNKNOWN_FIELD`. The final field type is
stored in the expression type table.

Field assignment first resolves the final owner product and field type. The
assigned value must equal the field type, and the final owner product type must
be mutable:

```bred
type mut Address(city: String)
type Person(address: Address)

fun move(person: Person): Unit {
    person.address.city = "Berlin"
}
```

In this example the final owner is `Address`, so `Address` must be `mut`.

### 9.2 Sum Constructors and When

Sum variant constructors are resolved through the same constructor metadata as
product constructors:

```bred
type MaybeInt = Nothing | Just<Int>

fun choose(flag: Boolean): MaybeInt {
    if (flag) { return Just(1) }
    return Nothing
}
```

The constructor result type is the owning sum type. Wrong payload types produce
`CONSTRUCTOR_IS_FOUND_BUT_WRONG_ARGUMENTS`.

For a `when` expression, the analyzer first analyzes the subject. If the subject
type is a known sum type:

- a branch condition written as a bare variable expression is treated as a sum
  variant name;
- a branch condition written as a function-call expression whose callee is a
  variant name is treated as a payload pattern, for example `Just(payload)` or
  `Success(code, message)`;
- payload pattern arguments must be simple variable names, must match the
  variant payload arity, must not duplicate or redeclare visible variable
  names, and are put into a branch-local scope with the corresponding payload
  field types;
- duplicate variant branches and unknown variant names are rejected as
  `TYPE_CHECKER_INCOMPATIBLE_TYPES`;
- a condition that is neither a bare variant nor a payload pattern is analyzed
  as an expression and must have the same type as the subject. It uses the
  same equality rules as `==`.
- without `else`, recognized bare variants and payload patterns together must
  cover all variants. An ordinary expression does not contribute to coverage.

All branch bodies are analyzed as blocks under a branch-local scope. Payload
bindings are visible inside the branch body and do not escape after the branch.
The expression type stored for `when` is `Unit`; branch result values are not
joined into a value-producing expression type.

## 10. Control Flow and Returns

The parser appends a synthetic non-explicit Unit return to functions with no
top-level explicit return. The analyzer ignores non-explicit synthetic returns
for control-flow guarantees.

Return expression checking:

- explicit `return` with no expression has type `Unit`;
- explicit `return expression` uses the expression type;
- the actual return type must equal the current function's expected type;
- mismatches produce `METHOD_HAS_WRONG_RETURN`.

Non-`Unit` functions must have a guaranteed explicit return. A block guarantees
return if it contains:

- an explicit return statement; or
- an `if` statement with an `else` branch where both branches guarantee return; or
- a nested block that guarantees return.

`while` and `for` bodies do not satisfy the function-level return requirement.

Block flow checks ignore synthetic returns and assignments explicitly marked
`AssignmentOrigin.FOR_INCREMENT`, and detect:

- `BLOCK_CONTAINS_CODE_AFTER_RETURN` when ordinary code follows a guaranteed
  return;
- `BLOCK_CONTAINS_MORE_THAN_ONE_RETURN` when another explicit return appears
  after a guaranteed return, directly or inside a nested block, `if`, `while`
  or `for`.

A return inside a `when` branch does not count as another explicit return.
`return 1 when (n) { else -> { return 2 } }` therefore reports
`BLOCK_CONTAINS_CODE_AFTER_RETURN`, while `return 1 if (c) { return 3 }`
reports `BLOCK_CONTAINS_MORE_THAN_ONE_RETURN`.

For-loop bodies retain a separate nested block from the synthetic increment.
Control-flow checks remain enabled for the original body, including unreachable
code after return. A return inside that body may bypass the synthetic increment;
this follows from its origin marker, not from incomplete nested-block analysis.

## 11. Typeclasses, Instances, and Templates

The semantic analyzer does not currently validate typeclass declarations or
instance declarations directly.

Template and typeclass method rewriting happens in
`parser/src/main/kotlin/org/nnezh/bred/codegenerator/TemplateInstantiator.kt`.
This component:

- collects generic functions as templates;
- checks for duplicate typeclasses, instances, and methods before indexing them;
- recursively checks type argument counts in instance targets and in method
  parameters and results. A typeclass without instances is checked directly
  in its generic scope. For implemented contracts the check runs after
  substitution so the diagnostic identifies the concrete instance;
- requires exactly the declared methods, each with a non-generic signature
  matching the contract after substitution of the instance target;
- collects typeclass method names;
- clones instance methods using mangled names;
- instantiates generic function calls by structurally matching parameter types
  against argument types, including `Array<T>` and scalar `T` in the same call;
- instantiates generic product and sum type declarations when concrete
  constructor calls provide type arguments;
- infers generic mappings through product field chains;
- normalizes inferred concrete types through `ProgramGlobalContext` before
  comparing mappings;
- replaces generic parameter types in generated function arguments, return
  types, local scalar declarations, and local static array declarations;
- rewrites typeclass method calls to mangled instance method calls when an
  instance is available;
- returns `ASTError` on missing constrained instances, missing instance
  methods, or generated name collisions.

These checks run after initial type resolution and before the instantiator
removes the original typeclass and instance declarations.

## 12. Standard Library and Extern Functions

Root compilation implicitly prepends declarations from `stdlib.bred` before
the user program. These declarations are parsed, resolved, instantiated,
checked, lowered, and rendered like user code.

`common.ExternalFunctionSpecs` defines C runtime extern specs as `TypeRef`
values. The active `ProgramGlobalContext` resolves them to semantic signatures
for:

```text
println(String): Unit
stringToInt(String): Int
doubleToString(Double, String, Int): Unit
stringToDouble(String): Double
intToDouble(Int): Double
readInt(): Int
readDouble(): Double
readBoolean(): Boolean
doubleToInt(Double): Int
booleanToString(Boolean, String, Int): Unit
stringEquals(String, String): Boolean
readString(): String
intToString(Int): String
longToString(Long): String
doubleToString(Double): String
random(Int, Int): Int
currentTimeMillis(): Long
```

The list above is the **frontend signature set**. The default root API also
loads [stdlib.bred](../stdlib.bred), which declares `Maybe<T>`, `printInt`,
`printLong` and `printDouble`. The standalone TAC API only supplies externs.

The following inventory compares [ExternalFunctionSpecs](../common/src/main/kotlin/org/nnezh/bred/common/ExternalFunctionSpecs.kt)
with the definitions in [runtime.c](../runtime.c) at `8ba24ae` (G-62).
On 2026-12-13 the eight matching calls were built together in one program.
Each of the other nine signatures was checked in a separate native build
through the root API. These checks cover compilation and linking only.

| Native support | Names and overloads |
|---|---|
| Matching C definitions (8) | `println`, `readInt`, `readString`, `intToString`, `longToString`, `doubleToString(Double)`, `random`, `currentTimeMillis` |
| Missing C symbol, MSVC LNK2019 (8) | `stringToInt`, `stringToDouble`, `intToDouble`, `readDouble`, `readBoolean`, `doubleToInt`, `booleanToString`, `stringEquals` |
| Incompatible C signature, MSVC C2197 (1) | `doubleToString(Double, String, Int): Unit` has no three-argument implementation. |

Use `a == b` to compare strings. Calling `stringEquals(a, b)` directly passes
type checking and generates C, but MSVC reports LNK2019 with the default runtime.
The operators use a separate helper and preserve embedded NUL bytes.

## 13. Known Gaps

The current implementation and tests leave several open items. Actionable
entries are maintained in the [task list](TODO.md).

Important known gaps:

- typeclass calls inside instance method bodies may fail to resolve (G-68);
- value-producing `when` expressions are not implemented; the current
  expression type is `Unit`;
- mixed numeric comparison behavior is still a design decision;
- global initializers cannot call user functions;
- initializer lists outside static array declarations are rejected with a
  diagnostic; empty lists rely on their enclosing declaration's element type;
- Unit-valued `when` expressions may pass analysis but are rejected by lowering
  (G-98); only statement `when` has end-to-end support.


