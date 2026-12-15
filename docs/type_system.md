# bred - Type System and Compiler Pipeline

This document describes the active type model shared by parser, semantic
analysis, template instantiation, TAC, and the C backend.

Source of truth:

- `common/src/main/kotlin/org/nnezh/bred/common/TypeSign.kt`
- `common/src/main/kotlin/org/nnezh/bred/common/ExternalFunctionSpecs.kt`
- `parser/src/main/kotlin/org/nnezh/bred/context/ProgramGlobalContext.kt`
- `parser/src/main/kotlin/org/nnezh/bred/context/ProgramTypeResolver.kt`
- `parser/src/main/kotlin/org/nnezh/bred/codegenerator/TemplateInstantiator.kt`

## 1. TypeRef vs TypeSign

`TypeRef` is parser syntax. It may be constructed outside a context because it
does not represent semantic type identity.

`TypeSign` is the semantic and backend type model. Concrete resolved types must
come from `TypeRegistry` through `ProgramGlobalContext`. Code outside
`common` should not construct concrete type implementations directly.

The common API is:

```kotlin
sealed interface TypeSign {
    val name: String
    val arguments: List<TypeSign>
    val args: List<TypeSign>
    val isPrimitive: Boolean
    val isArray: Boolean
    val isResolved: Boolean
    val elementTypeOrNull: TypeSign?
    fun render(): String
    fun toManglePart(): String
}
```

`args` is a compatibility alias for `arguments`; new code should prefer
`arguments`.

## 2. Registry Ownership

`ProgramGlobalContext` initializes and exposes:

- `intType`;
- `longType`;
- `doubleType`;
- `stringType`;
- `booleanType`;
- `unitType`;
- `arrayOf(type)`;
- `findType(name)`;
- `allTypes()`;
- `resolve(ref, genericScope)`;
- `resolveOrThrow(ref, genericScope)`;
- `productFields(type)`;
- `isMutableProduct(type)`;
- `sumDefinition(type)`;
- `constructorsByName(name)`;
- `externFunctionSignatures`;
- `builtInSignatures` as a compatibility alias.

Primitive names are `Int`, `Long`, `Double`, `String`, `Boolean`, and `Unit`.

User-defined product and sum type names are registered from `ProgramRoot.types`
by `ProgramContextCollector`. Product fields, sum variants, constructors, and
mutability metadata live in `ProgramGlobalContext`. The frontend rebuilds
contexts between phases. The C backend receives the required layouts and call
kinds through TAC and never receives `ProgramGlobalContext` directly.

Generic parameters are scoped. `ProgramGlobalContext.genericScope(...)` creates
generic `TypeSign` values for a function, typeclass, or method scope. Generic
names are not global types.

## 3. Resolution Pipeline

The parser produces AST nodes whose type fields contain `TypeRef` values.
Before semantic analysis, template instantiation, TAC generation, or C
rendering, the AST must pass through `ProgramTypeResolver`.

The normal pipeline is:

```text
source
-> Lexer
-> AbstractSyntaxTreeBuilder
-> parse root-level stdlib.bred
-> merge stdlib ProgramRoot before user ProgramRoot
-> ProgramContextCollector
-> ProgramTypeResolver
-> ProgramContextCollector
-> TemplateInstantiator
-> ProgramContextCollector
-> ProgramTypeResolver
-> SemanticAnalyzer
-> LLTACGenerator
-> CTranspile
```

Template instantiation is skipped for non-template-only parser or analyzer
tests, but `ProgramTypeResolver` still runs before semantic analysis.

The final analyzer and lowering share the context collected immediately before
the final resolver. Lowering receives `expressionTypes`, `resolvedSymbols`, and
`resolvedCalls` from that analysis. The last table stores selected signatures
and call kinds, including nullary constructor references, so the C backend does
not infer constructors from names. These maps belong to the exact final AST
instances; cloning or replacing nodes requires analysis again.

Unknown concrete types are rejected during resolution. Generic names resolve
only when they are present in the current generic scope.

## 4. Arrays

`Array<T>` is a semantic type created with:

```kotlin
context.arrayOf(elementType)
```

Consumers should use:

- `type.isArray`;
- `type.elementTypeOrNull`;
- `type.arguments`;
- `type.render()`;
- `type.toManglePart()`.

Code should not check `type.name == "Array"` or index into raw arguments when
the API exposes a more specific property.

Static array size is not part of `Array<T>` equality. Size belongs to the
declaration/storage layer and is carried by TAC instructions such as `ALLOC`
and `LLTACGlobalStaticArray`.

The native backend passes arrays as pointers, with no length parameter added.
A local fixed-size array has automatic storage. An unsized local binding
such as `val b: Array<Int> = a` shares the storage of `a`. A `var` binding
can change which array it references. These rules do not change the type
of either binding. See [return safety](semantic_analysis_draft.md#85-returning-arrays)
for the lifetime check. Empty arrays retain size zero in TAC and reserve
one unused slot in C. There is no implicit bounds check.

## 5. Product Types

Product declarations create named semantic types plus product metadata:

```bred
type Person(name: String, age: Int)
type Box<T>(value: T)
type mut Counter(value: Int)
```

`ProgramContextCollector` registers all type names before resolving fields.
Product identity is nominal. Two products with different names remain distinct
even if their fields match. `TypeRegistry.declareProductType` stores the fields
separately and retains the type created during name registration. Earlier
references, constructor parameters and cached array types continue to use
that type. Concrete products need one field registration pass after the name
pass, independent of how many later products a field refers to.

The [C backend](3ac_to_c_generation.md#41-struct-definitions) orders definitions
by their by-value dependencies. It rejects cycles and gives empty products
one private byte. These choices do not add fields to the source type.

Resolved product metadata is stored as
`ProductTypeDefinition`, and product constructor metadata is stored as
`ConstructorMeta(kind = PRODUCT)`. Function matching has precedence over
constructor matching. The selected call's kind is recorded in `resolvedCalls`.

Generic product declarations are treated as templates. A concrete use such as
`Box<Int>(1)` is instantiated by `TemplateInstantiator`, which creates a
concrete generated declaration and registers it in the active context. Generated
product names use the usual type mangling, for example `Box_Int` for
`Box<Int>`.

Product fields use full `typeSign` syntax. `TypeRegistry.resolveResolved`
preserves type arguments for resolved named user types, so `Box<Int>` and
`Box<String>` remain distinct semantic types. Specialization rewrites fields
and sum payloads in concrete declarations too. For
`type PersonBox(value: Box<Person>)` the generated field type is `Box_Person`.
See the [product example](grammar.md#41-product-types).

A finite argument such as `Box<Box<Int>>` is specialized from the inside out.
Re-entering a template while expanding its fields fails with
`Recursive type specialization` and the active path. This includes recursive
definitions whose arguments grow on each step. Cycles among concrete layouts
are checked separately by the C backend.

`mut` is product-type mutability. Semantic analysis allows assignment through a
field chain only when the final owner product type was declared with `mut`:

```bred
type mut Counter(value: Int)

fun inc(counter: Counter): Unit {
    counter.value = counter.value + 1
}
```

A `val` binding permits writes to fields of a mutable product. In native code,
products are passed by value, so `inc` above modifies only its parameter copy.
To observe an updated value at the caller, return it from the function.

TAC emits product layouts as `STRUCT_DEF` / `FIELD` metadata. The C backend
renders products as by-value C structs and product constructor calls as compound
literals.

## 6. Sum Types

Sum declarations create one named owner type and a set of variants:

```bred
type MaybeInt = Nothing | Just<Int>
type Maybe<T> = Just<T>(value: T) | Nothing
```

Each variant becomes constructor metadata with
`ConstructorMeta(kind = SUM_VARIANT)`. Named variant fields become constructor
arguments in declaration order. A variant with only type arguments uses
synthetic payload field names `value0`, `value1`, and so on, so `Just<Int>` is a
single-argument constructor with payload field `value0`.

Generic sum types are templates. When a generic variant constructor is used with
explicit type arguments, `TemplateInstantiator` instantiates the owner sum type
and registers concrete sum metadata in the active context. The variant function
name remains the source variant name, while the result type is the concrete sum
owner type.

The active `when` support is statement-oriented:

- for a sum-typed subject, branch conditions written as bare variant names are
  checked against the subject's variants;
- variant patterns such as `Just(payload)` and `Success(code, message)` bind
  payload fields positionally as immutable branch-local variables; binding
  names must be unique and may not redeclare visible variables;
- a sum `when` without `else` must cover all variants exactly once;
- the semantic type of `when` is `Unit`.

TAC lowers sum declarations to by-value tagged structs. The generated struct
has a `tag: Int` field plus flattened payload fields such as `Just_value0`.
When either component contains an underscore, a variant-length prefix
distinguishes names such as `v1_A_b_c` and `v3_A_b_c`.
TAC emits `SUM_VARIANT` and
`SUM_VARIANT_FIELD` metadata so the C backend can render variant constructor
calls as designated compound literals such as:

```c
(MaybeInt){.tag = 1, .Just_value0 = value}
```

For sum `when` payload patterns, TAC first checks the `tag` and then emits
`LOAD_FIELD` instructions from flattened payload fields into the branch-local
binding variables.

The current backend does not use a heap allocation, pointer, or C union model
for sum values.

## 7. Standard Library and Extern Functions

Every root compile implicitly parses root-level `stdlib.bred` and prepends its
AST declarations to the user program before type resolution. Bred stdlib
functions, typeclasses, instances, and globals participate in the same
resolution, template instantiation, semantic analysis, TAC generation, and C
rendering as user declarations.

`ExternalFunctionSpecs` stores C runtime function signatures as specs on
`TypeRef` values. A `ProgramGlobalContext` resolves those specs to
`FunctionSignature` values via `externFunctionSignatures`; `builtInSignatures`
is retained as a compatibility alias.

Semantic analysis and template instantiation use these resolved signatures from
the same context. This avoids separate extern registries drifting apart.
Runtime string conversion externs include `intToString(Int): String`,
`longToString(Long): String`, and `doubleToString(Double): String`.
The default runtime implements only part of the declared extern interface.
See the [signature inventory](semantic_analysis_draft.md#12-standard-library-and-extern-functions)
for the exact set, including the missing `stringEquals` symbol.

## 8. Template Instantiation

`TemplateInstantiator` expects a resolved AST. It infers generic mappings by
structurally matching parameter types against argument types:

- `T` maps directly to the concrete argument type;
- `Array<T>` maps from the argument element type;
- product and sum template owners map from their generated concrete type back to
  the template declaration;
- nested generic containers are traversed by their type arguments;
- product field chains can contribute inference through their resolved field
  type.

Inference uses the same specialization for a field, a local, a declared
function result and an explicit constructor. For example, given `p.a: Box<Int>`
and `get(): Box<Int>`, both `same(p.a, get())` and `same(p.a, Box<Int>(2))`
bind `T` to `Box_Int` in `same<T>(x: T, y: T)`. A `Box<String>` argument
still conflicts with `Box<Int>`. The compiler also specializes constructor
parameter types when matching a call nested inside a generic argument.

Both ordinary and specialized function bodies can use typed globals during
inference. With `val g: Int = 2`, `same(p.a, Box<Int>(g))` binds the same
`T` as the literal above. Global `Int[n]` and `Array<Int>[n]` declarations
both provide `Array<Int>`. Parameters and locals shadow globals. A generated
function cannot see the caller's local variables.

A product call such as `Box<Int>(g)` is rewritten to `Box_Int(g)`. A sum
variant such as `Take<Int>(2)` keeps the name `Take`. In the latter case,
inference checks the name and all positional argument types against declared
and external functions, following the [call resolution rules](semantic_analysis_draft.md#62-calls).
Given `type Pick<T> = Take(value: T) | Skip`, a function `Take(Int): Int`
makes `same(Take<Int>(2), 2)` specialize for `Int`. If the only function
is `Take(String): String`, the same `Take<Int>(2)` constructs a `Pick_Int`.

Before rewriting any function body, the instantiator specializes the parameter
and return types of all non-generic functions. This registers the constructors
needed for implicit calls. With the `Take(String)` function above and
`get(): Pick<Int>`, both `same(Take(2), get())` and `same(get(), Take(2))`
infer `Pick_Int` even if `get` is declared after the caller. A parameter
of type `Pick<Int>` also registers the specialization. This pass only visits
signatures. An implicit call still needs a unique matching constructor.

Generated function names use `TypeSign.toManglePart()`. For example:

```text
findIndex(Array<Int>, Int): Int -> findIndex_Array_Int_Int_Int
```

## 9. TAC and C Backend

TAC operands and instructions use `TypeSign`; the old `base.Type` model is no
longer part of the active compiler.

`LLTACGenerator` receives `expressionTypes`, `resolvedSymbols`, `resolvedCalls`,
and the active `ProgramGlobalContext` for the same final AST. It emits:

- scalar values with their resolved primitive or named `TypeSign`;
- array variables as `Array<T>`;
- array storage sizes in `ALLOC` and `LLTACGlobalStaticArray`, not in the type;
- primitive global constants as `LLTACGlobalScalar`;
- product and sum layouts as struct metadata;
- sum variant metadata used by the C backend to render constructors.

`CTranspile` renders C types from `TypeSign` properties and maps primitives to
C storage types. Arrays use `elementTypeOrNull` for element declarations and
the size stored in TAC.

Current primitive C mappings are:

| bred type | C type |
|-----------|--------|
| `Boolean` | `bool` |
| `Int` | `int` |
| `Long` | `long long` |
| `Double` | `double` |
| `String` | `String` runtime struct |
| `Unit` | `void` |

`Long` constants are emitted as TAC `LongConst` operands and rendered to C with
an `LL` suffix.

## 10. Tests

Coverage exists at these layers:

- parser/context tests check `TypeRef`, `ProgramTypeResolver`, scoped generics,
  user-defined product/sum types, and built-in signature resolution;
- [parser tests](../parser/src/test/kotlin/org/nnezh/bred/ast/ParserTest.kt)
  check inference from arrays, fields and constructors, global scope and
  implicit variants introduced by later function signatures;
- [native equality tests](../src/test/kotlin/org/nnezh/root/EqualityExecutionTest.kt)
  check function precedence, both argument orders and observable side effects;
- analyzer tests check resolved global primitive types and template-generated
  code, product field mutability, sum constructors, and sum `when`
  exhaustiveness/payload binding;
- TAC tests check mangled generic-array functions, `Long` lowering, and that
  internal type class names such as `TypeRef` or `PrimitiveTypeSign` do not
  leak into 3AC output; they also cover product/sum struct metadata and sum
  `when` tag/payload lowering;
- C backend tests check primitive rendering including `Long -> long long` and
  sum constructor compound literals;
- root integration tests compile [the radar fixture](../test-fixtures/deploymentHealthRadar.bred)
  with stdlib. The [interactive demo](../examples/3ac.bred) is a separate CLI input.
