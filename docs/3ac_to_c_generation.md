# 3AC to C Generation

This document describes the active C backend implemented by `CTranspile`.
It covers the layer that turns `LLTACElement` instructions into C source lines.

The previous layer, AST to 3AC, is documented separately in
[AST to 3AC Generation](ast_to_3ac_generation.md).

## 1. Scope and Inputs

`CTranspile.compile(instructions)` accepts a list of low-level 3AC elements.
It assumes those elements were produced by `LLTACGenerator` from a resolved,
instantiated, semantically checked AST.

The backend renders TAC and checks selected invariants, including operand
shapes, metadata delimiters, adjacent PARAM instructions, sum arity and the
signature of an existing main. Other invalid inputs can still produce C that
fails to compile. Semantic correctness, branch coverage and mutability belong
to earlier stages.

The returned value is a list of C source lines without `runtime.c` prepended.
The root executable builder prepends runtime support later.

### Current function and global emission

User-defined functions other than main receive allocated `bred_fn_<n>` C names;
prototypes, definitions, and calls use one map. The allocator avoids identifiers
already present in TAC, including globals, types, and extern calls. Extern
symbols keep their ABI names. Older examples below use illustrative function
names rather than allocated spellings.

Before rendering, `CVariableNames` maps storage roots to portable C identifiers.
It reserves existing names, avoids keywords and collisions from escaping, and
uses the same mapping for globals, parameters, locals, paths, and returns.
Field names and call targets retain their separate roles. TAC names are supplied
by `SymbolId.toTacName()`; diagnostic `SymbolId.toString()` is not a codegen API.

Bred main accepts no parameters and returns Int or Unit. Other signatures fail
before C output is returned. Its C entry point calls init_runtime; a Unit return
emits `return 0;`, while an Int return preserves the value.

`LLTACGlobalScalar` is emitted before prototypes using its typed constant
initializer and is skipped during function-body traversal. Empty IR does not
emit a closing brace. An unterminated STRUCT_DEF is a diagnostic.

String comparison operators call `bred_compare_string` and compare the result
with zero. Ordering is lexicographic on UTF-8 bytes, with shorter prefixes first.
Equality and comparison include embedded NUL bytes.

## 2. Output Phases

`compile` first normalizes storage names and allocates function names, then
emits C in four phases:

1. collect, order and render struct definitions and required equality helpers;
2. collect and render global static arrays and scalar constants;
3. collect and render function prototypes;
4. stream through TAC to render function bodies, labels, returns, and
   statements.

The ordering is intentional:

```text
typedef struct ...
static equality helpers for compared structs...
global arrays and scalar constants...
function prototypes...
function bodies...
```

At the end, the compiler appends one closing brace for the last function body.
Between functions, `parseFunction` emits the previous function's closing brace.

## 3. C Type Mapping

Two type renderers exist because array types mean different things in
declarations and arguments.

### 3.1 Scalar/storage rendering

Used for local scalar declarations, struct fields, global array elements, and
compound literals.

| `TypeSign` | C |
|------------|---|
| `Boolean` | `bool` |
| `Double` | `double` |
| `Long` | `long long` |
| `Int` | `int` |
| `String` | `String` |
| `Unit` | `void` |
| resolved non-primitive user type | `type.toManglePart()` |
| `Array<T>` | error as scalar declaration |

### 3.2 Argument rendering

Used for function prototypes and function definitions.

| `TypeSign` | C |
|------------|---|
| primitive/user scalar | same as storage rendering |
| `Array<T>` | `<T-as-argument>*` |

Example:

```text
Array<Int> -> int*
Array<Long> -> long long*
```

## 4. Metadata Collection

### 4.1 Struct Definitions

The backend scans for:

```text
STRUCT_DEF Type
FIELD field1:T1
FIELD field2:T2
STRUCT_DEF_END
```

and renders:

```c
typedef struct Type { T1 field1; T2 field2; } Type;
```

Rules:

- a `STRUCT_DEF` must be followed only by `FIELD` instructions and then
  `STRUCT_DEF_END`;
- unexpected instructions inside a struct definition throw
  `CTranspileException`;
- struct metadata instructions themselves produce no lines during the later
  streaming pass.

`orderStructDefinitions` visits definitions in TAC order. Before emitting each
definition, it visits the declared types of its by-value fields in field order.
The same traversal covers product fields and sum payloads. Shared dependencies
are emitted once. The order of fields, constructor arguments and variant tags
stays unchanged. For example, `type A(b: B) type B(n: Int)` generates

```c
typedef struct B { int n; } B;
typedef struct A { B b; } A;
```

Revisiting a definition on the active path raises `CTranspileException` with
the cycle, for example `Cyclic by-value layout: A -> B -> A`. This check
runs before MSVC, including for unused declarations in TAC. Duplicate
definitions with the same C type name also fail. An absent field definition
reports the owner, field and required type, for example
`Missing by-value layout for Holder.b -> Box`.

Every struct field name must be unique. A repeated name in hand-written TAC
produces `Duplicate C field` even if no comparison uses the struct. Product
fields and sum payloads cannot store `Unit`. For example, a field `v: T`
in `Box<Unit>` fails with `Unit cannot be stored in by-value field Box_Unit.v`.
Functions may still return `Unit`.

An empty product uses `unsigned char bred_empty;` in C. The field only
exists in the generated representation. Its constructor emits `(Empty){0}`
for a product named `Empty`. A payload-free sum variant still initializes its tag.

### 4.2 Sum Definitions

The backend separately scans all `SUM_VARIANT` and `SUM_VARIANT_FIELD`
instructions into `SumDefinition` metadata:

```text
SUM_VARIANT Owner Variant:Owner tag:Int
SUM_VARIANT_FIELD Owner Variant:Owner FlattenedField:T
```

Each variant must be declared once before its payload metadata.
Tags must fit a signed 32-bit integer before conversion from the TAC literal.
Sparse values are valid. The backend uses the supplied field names for
construction and comparison, including the [encoded names](ast_to_3ac_generation.md#52-sum-types)
used when a variant or field contains an underscore.
The backend uses these records for equality and for `CALL` targets explicitly marked `SUM_CONSTRUCTOR`.
The target return type identifies the sum owner and its name identifies the
variant. The destination is optional and does not participate in selection.

Example:

```text
CALL response:Response Success:Response[SUM_CONSTRUCTOR] 2:Int
```

with metadata renders:

```c
response = (Response){.tag = 0, .Success_value = code, .Success_message = message};
```

The backend checks sum constructor argument counts against metadata before
pairing fields with argument names. Field order and argument types are supplied
by the semantically checked frontend.

### 4.3 Global Static Arrays

Every `LLTACGlobalStaticArray` renders before prototypes:

```c
int values[3] = {1, 2, 3};
int otherValues[2];
```

Rules:

- element type is `array.type.elementTypeOrNull`;
- `initialValues == null` means no initializer;
- empty initializer list also renders no initializer;
- a nonempty initializer must match the logical array size;
- string elements render as runtime `String` aggregate values:
  `{"escaped", sizeof("escaped") - 1}`;
- non-string elements render through `RightValue.asRightValue()`.

Malformed global array type, for example a non-array type, throws
`CTranspileException`.

### 4.4 Function Prototypes

The backend scans every `LLTACFunc`, then immediately following `GET_PARAM`
instructions, and emits a prototype:

```text
func sum
GET_PARAM a:Int
GET_PARAM b:Int
```

renders:

```c
int bred_fn_0(int a,int b);
```

`main` is special:

```c
int main(int size, char** arg);
```

The Bred signature must have no parameters and return Int or Unit. After this
check, the runtime-facing C entry point uses `(int size, char** arg)`.

## 5. Function Body Emission

`LLTACFunc` starts a new function body.

For non-main functions:

```c
<returnType> name(<params>) {
```

For `main`:

```c
int main(int size, char** arg) {
init_runtime();
```

`GET_PARAM` instructions are consumed while opening the function and do not
emit body lines.

### 5.1 Local Declaration Scan

Before rendering body instructions, `parseFunction` scans from the current TAC
position until the next `LLTACFunc` and emits local declarations.

It collects:

- scalar destination variables from most instructions;
- local static arrays from `ALLOC`;
- no declarations for `PARAM`, struct/sum metadata, or `STORE_FIELD`;
- no scalar declaration from `STORE`;
- one pointer declaration per array-valued result or local alias, including
  array-valued `CALL` destinations.

Examples:

```text
ALLOC arr:Array<Int> Int 3
ASSIGN i:Int 0:Int
LOAD read:Int arr:Array<Int> i:Int
```

renders declarations:

```c
int arr[3];
int i, read;
```

All C locals are function-scoped. There is no block-scope declaration model in
the backend.

## 6. Element Mapping

### 6.1 `LLTACFunc`

Starts a function body and emits local declarations as described above.

### 6.2 `LLTACLabel`

```text
lbl1
```

renders:

```c
lbl1:
```

### 6.3 `LLTACRetInstruction`

```text
RET Unit
RET value:Int
```

renders:

```c
return;
return value;
```

In `main`, `RET Unit` renders `return 0;`. Other Unit functions use `return;`.

### 6.4 `LLTACGlobalStaticArray`

Rendered in the global array phase and skipped during streaming.

## 7. Opcode Mapping

### 7.1 `ASSIGN`

Shape:

```text
ASSIGN destination:T value:T
```

Non-string destination:

```c
destination = value;
```

String literal assigned to a string destination:

```c
destination = create_string("escaped", sizeof("escaped") - 1);
```

An existing String variable is copied with `destination = source;`.
String escaping handles backslash, quote, newline, carriage return, tab, and
NUL (`\000`, always three digits). MSVC uses `/utf-8`; `sizeof(literal) - 1`
counts UTF-8 bytes including embedded NUL. Global String aggregates use the
same byte-length expression. Runtime println writes the stored byte length.

Constants:

- `LongConst(7)` renders as `7LL`;
- `BoolConst(true)` renders as `true`;
- `DoubleConst` uses Kotlin `toString()`;
- `StringConst` is raw until escaped by string assignment/global initializer.

### 7.2 `GET_PARAM`

Consumed while opening the function. Emits no body line.

If encountered during ordinary instruction streaming, it is a no-op.

### 7.3 `PARAM`

No direct output. It is consumed indirectly by the following `CALL`.

The `CALL` renderer looks backward from the call instruction and expects the
last `amountOfArgs` instructions to be `PARAM` instructions with variable
destinations.

### 7.4 Binary Operations

These opcodes share `generateSimpleOperation`:

| Opcode | C |
|--------|---|
| `ADD` | `left=arg1+arg2;` (String uses `concat`) |
| `ADD_i32` | `left=checked_add_i32(arg1, arg2, "position");` |
| `SUB` | `left=arg1-arg2;` |
| `MUL` | `left=arg1*arg2;` |
| `DIV` | `left=arg1/arg2;` |
| `MOD` | `left=arg1%arg2;` |
| `EQ` | `==` for scalar values and array addresses, `bred_compare_string` for strings, a generated helper for structs |
| `NEQ` | `!=` for scalar values and array addresses, nonzero string comparison, negated equality helper for structs |
| `LT` | `left=arg1<arg2;`; String: `left=bred_compare_string(arg1,arg2)<0;` |
| `GT` | `left=arg1>arg2;`; String: `left=bred_compare_string(arg1,arg2)>0;` |
| `LE` | `left=arg1<=arg2;`; String: `left=bred_compare_string(arg1,arg2)<=0;` |
| `GE` | `left=arg1>=arg2;`; String: `left=bred_compare_string(arg1,arg2)>=0;` |
| `AND` | `left=arg1&&arg2;` |
| `OR` | `left=arg1\|\|arg2;` |

Int addition is emitted as `ADD_i32`, carrying the source operator position.
The runtime helper computes in a wider integer type, reports overflow on stderr,
and exits with code 1. This check does not extend to other arithmetic opcodes;
direct TAC clients using plain `ADD` do not receive it automatically.

String special case:

```text
ADD line:String a:String b:String
```

renders:

```c
line=concat(a,b);
```

All six String comparisons use `bred_compare_string` and compare its result
with zero using the corresponding operator. The comparator compares UTF-8 bytes
lexicographically, including embedded NUL; a matching shorter prefix sorts first.

#### Product and sum equality

The backend generates one static Boolean helper per compared type and per
transitive field dependency. It emits dependencies first and reuses them
across calls. Helper names avoid existing storage, type and function names.
Operands have already been evaluated in TAC. The generated call takes their
addresses, so nested comparisons do not repeat calls or copy whole records.

Products compare all fields with the corresponding type's equality rule.
An empty product always compares equal to another value of that type. No
padding or private storage participates. A sum first compares the tags and
then switches on the common tag. Only that variant's fields are read.
An unknown tag returns false. Inconsistent payload metadata or duplicate
tags in a compared sum fail generation.

For example, the same helper can handle both comparisons below.

```c
same=bred_eq_0(&x,&y);
different=!bred_eq_0(&x,&y);
```

### 7.5 `CALL`

Shape:

```text
PARAM a:T1
PARAM b:T2
CALL dest:Result functionName:Result 2:Int
```

The backend recovers call arguments from preceding `PARAM` instructions in
source order.

#### Ordinary call with destination

```c
dest = functionName(a,b);
```

#### Ordinary call without destination

```c
functionName(a,b);
```

#### Product constructor call

The analyzer-selected target carries `kind = PRODUCT_CONSTRUCTOR`:

```text
CALL person:Person Person:Person[PRODUCT_CONSTRUCTOR] 2:Int
```

renders:

```c
person = (Person){name,age};
```

Product constructor fields are positional. The declared layout must exist,
belong to a product and match the call arity. A `PRODUCT_CONSTRUCTOR` targeting
a registered sum fails even if the argument count matches its physical layout.
A zero-argument product constructor
initializes the private byte described in [struct definitions](#41-struct-definitions).

#### Sum constructor call

The analyzer-selected target carries `kind = SUM_CONSTRUCTOR`. Its return type
and name must match the collected sum metadata:

```text
CALL present:MaybeInt Just:MaybeInt[SUM_CONSTRUCTOR] 1:Int
CALL absent:MaybeInt Nothing:MaybeInt[SUM_CONSTRUCTOR] 0:Int
```

renders:

```c
present = (MaybeInt){.tag = 1, .Just_value0 = value};
absent = (MaybeInt){.tag = 0};
```

Sum payload fields are designated by flattened field names from
`SUM_VARIANT_FIELD`.

### 7.6 `NOT` and `NEG`

```text
NOT dest:Boolean arg:Boolean
NEG dest:T arg:T
```

render:

```c
dest=!arg;
dest=-arg;
```

### 7.7 `JMP_IF_NOT` and `JMP`

```text
JMP_IF_NOT lbl cond:Boolean
JMP lbl
```

render:

```c
if (!cond)goto lbl;
goto lbl;
```

Labels themselves render as `lbl:`.

### 7.8 `ALLOC`

No body statement is emitted. `ALLOC` contributes only a local static array
declaration during the function-body pre-scan:

```text
ALLOC values:Array<Int> Int 3
```

renders:

```c
int values[3];
```

An `ALLOC` with an array-valued element type fails when the backend renders
that element as scalar C storage. See section 9.6 for the signature case.

### 7.9 `LOAD` and `STORE`

`LOAD` (`LLTAC_LDX`):

```text
LOAD dest:T array:Array<T> index:Int
```

renders:

```c
dest=array[index];
```

`STORE` (`LLTAC_STX`):

```text
STORE array:Array<T> index:Int source:T
```

renders:

```c
array[index]=source;
```

### 7.10 `LOAD_FIELD` and `STORE_FIELD`

`LOAD_FIELD`:

```text
LOAD_FIELD dest:T owner:Owner field:T
```

renders:

```c
dest = owner.field;
```

`owner` may be a dotted owner path stored in the operand name, for example
`person.address`.

`STORE_FIELD`:

```text
STORE_FIELD owner:Owner field:T source:T
```

renders:

```c
owner.field = source;
```

The backend does not distinguish product fields from flattened sum payload
fields here. Both are ordinary struct field accesses.

### 7.11 Struct and Sum Metadata Opcodes

These opcodes produce no body lines during streaming:

- `STRUCT_DEF`;
- `STRUCT_DEF_END`;
- `FIELD`;
- `SUM_VARIANT`;
- `SUM_VARIANT_FIELD`.

They are consumed by earlier collection passes.

## 8. Complete Opcode Coverage Matrix

| 3AC element/opcode | C backend behavior |
|--------------------|--------------------|
| `LLTACFunc` | Opens function body, emits locals, handles special `main`. |
| `LLTACLabel` | Emits `<label>:`. |
| `LLTACRetInstruction` | Emits `return;` or `return value;`. An empty return in `main` emits `return 0;`. |
| `LLTACGlobalStaticArray` | Renders before prototypes, skipped in stream. |
| `LLTACGlobalScalar` | Renders constant storage before prototypes, skipped in stream. |
| `GET_PARAM` | Used for prototypes/function params; no body line. |
| `ALLOC` | Local static array declaration only; no body line. |
| `PARAM` | No body line; consumed by following `CALL`. |
| `ASSIGN` | Scalar assignment or runtime string creation. |
| `ADD` | Numeric `+` or string `concat`. |
| `ADD_i32` | Checked Int addition through `checked_add_i32`, with source position. |
| `SUB` | `-`. |
| `MUL` | `*`. |
| `DIV` | `/`. |
| `MOD` | `%`. |
| `EQ` | Scalar equality, array address equality, `bred_compare_string(a,b) == 0` for strings or a [generated helper](#product-and-sum-equality) for structs. |
| `NEQ` | The inverse of `EQ`, including negation of the struct helper. |
| `LT` | `<`; String compares `bred_compare_string(a,b) < 0`. |
| `GT` | `>`; String compares `bred_compare_string(a,b) > 0`. |
| `LE` | `<=`; String compares `bred_compare_string(a,b) <= 0`. |
| `GE` | `>=`; String compares `bred_compare_string(a,b) >= 0`. |
| `AND` | `&&` on operands already evaluated in TAC. |
| `OR` | `\|\|` on operands already evaluated in TAC. |
| `CALL` | Ordinary call, product compound literal, or sum designated compound literal. |
| `RET` opcode inside `LLTACInstruction` | No-op; active return representation is `LLTACRetInstruction`. |
| `NOT` | `!`. |
| `NEG` | unary `-`. |
| `JMP_IF_NOT` | `if (!cond)goto label;`. |
| `JMP` | `goto label;`. |
| `LOAD` | `dest=array[index];`. |
| `STORE` | `array[index]=source;`. |
| `LOAD_FIELD` | `dest = owner.field;`. |
| `STORE_FIELD` | `owner.field = source;`. |
| `STRUCT_DEF` | Metadata only. |
| `STRUCT_DEF_END` | Metadata only. |
| `FIELD` | Metadata only. |
| `SUM_VARIANT` | Metadata only. |
| `SUM_VARIANT_FIELD` | Metadata only. |

## 9. Edge Cases and Invariants

### 9.1 Malformed TAC

Operand shape helpers throw `CTranspileException` with the expected role:

- `expectLeftValue`;
- `expectRightValue`;
- `expectFunctionCall`;
- `expectTypeConst`;
- `expectIntConst`;
- `expectLabel`;
- `expectVariable`.

`parseInstruction` wraps failures with:

- instruction index;
- opcode;
- full instruction text;
- underlying message.

Malformed struct definitions are also rejected during the struct collection
phase.

### 9.2 Constructor Recognition

`Operand.FunctionCall.kind` carries the analyzer's selection through TAC:

1. `SUM_CONSTRUCTOR`: use the target return type and name to find sum metadata.
2. `PRODUCT_CONSTRUCTOR`: render a compound literal of the target return type.
3. `FUNCTION`: render an ordinary call through the C function-name map.

A function whose name matches a product or sum variant remains a function.
The backend never infers the kind from names or return types. Direct TAC clients
must set constructor kinds explicitly; the API default is `FUNCTION`.

The destination is optional and does not determine the target kind. Discarding
a constructor result still evaluates each argument once. Sum constructor arity
is checked against metadata; product field typing is trusted from the frontend.
CALL requires the declared number of immediately preceding PARAM instructions.

### 9.3 Local Declaration Completeness

The backend declares local variables by scanning destinations before rendering.
This works for current 3AC because every local scalar that needs storage appears
as an instruction destination.

Important details:

- variables used only as function parameters are declared in the function
  signature, not as locals;
- branch payload bindings appear as `LOAD_FIELD` destinations and are therefore
  declared as C locals;
- `PARAM` destinations are skipped so argument temporaries are not redeclared
  just because they are passed;
- `STORE_FIELD` destinations are skipped because they are owners, not newly
  assigned variables;
- `ALLOC` declares storage. Array references have separate pointer declarations.

### 9.4 Strings

Runtime `String` is expected to be supplied by `runtime.c`.

The backend emits:

- string literal assignment as `create_string(...)`;
- string concatenation as `concat(a,b)`;
- global string array elements as `{ "text", sizeof("text") - 1 }`;
- comparisons as a call to `bred_compare_string` followed by a comparison with zero.

Escaping is handled consistently for string assignment and global string
initializers. The runtime represents String with a data pointer and byte length.
String creation and concatenation use a 16 MiB pool. Copying an existing String
copies that pair. The `readString()` input path has separate limits. It uses
`fgets` with a 1024-byte buffer, strips one trailing newline and takes its length
from `strlen`. A long line may require multiple reads, and input stops at the
first NUL for length purposes. EOF returns an empty string.

### 9.5 Main Function

C `main` is always:

```c
int main(int size, char** arg)
```

The body starts with:

```c
init_runtime();
```

`RET Unit` in main emits `return 0;`. Other Unit functions emit `return;`.
The backend diagnoses an incompatible main signature, but a translation unit
without main can still be generated. Building it as an executable fails at link time.

### 9.6 Arrays

Local fixed-size arrays use automatic C storage (no `static` keyword).

- declared from `ALLOC`;
- accessed through `LOAD`/`STORE`;
- no runtime allocation line is emitted.

Global static arrays:

- rendered before prototypes;
- may have literal initializer values;
- empty initializer lists render the same as no initializer.

Array arguments:

- rendered as pointers in function signatures. Length is not passed implicitly.
- Array results also use pointer syntax. The [analyzer](semantic_analysis_draft.md#85-returning-arrays)
  rejects unsafe returns before lowering. The C renderer assumes
  validated input when invoked directly.
- A local binding such as `val b: Array<Int> = a` declares an `int*` and
  assigns the address of the original storage. Rebinding a mutable reference
  does not copy any elements.

For both local and global arrays, logical size zero reserves one unused C
element. This preserves a distinct address for each empty array
without requiring a zero-length C declaration. The backend checks the original
`ALLOC` size against `0..Int.MAX_VALUE` before narrowing it. There are no valid indices
into an empty array. The analyzer [rejects access to known empty arrays](semantic_analysis_draft.md#84-array-access).
The backend does not insert runtime bounds checks.

Nested array parameters and storage follow different rendering paths (G-91).
`Array<Array<Int>>` can appear as `int**` in a signature. A local declaration
`val a: Array<Array<Int>>[2]` fails C generation with
`Cannot render static array type as scalar C declaration: Array<Int>`. A successfully rendered
signature alone does not establish support for nested array storage.

### 9.7 Sum Values

Sum values are by-value tagged structs:

```c
typedef struct MaybeInt { int tag; int Just_value0; } MaybeInt;
```

There is no C `union`, heap allocation, or pointer model. Every payload field
for every variant exists in the same struct.

`when` lowering is already just ordinary TAC:

- `LOAD_FIELD` for `tag`;
- compare with expected tag;
- `JMP_IF_NOT`;
- optional `LOAD_FIELD` for payload bindings.

The C backend therefore has no special `when` construct. Source patterns
are already lowered to tests and jumps.

### 9.8 Completeness Boundaries

The renderer dispatches every current `LLTACOperation`. Successful rendering
alone does not prove that the generated translation unit builds or links.

Open or intentionally limited areas:

- no local storage for arrays of arrays (G-91).
- no block-scoped locals;
- no value-producing `when` representation;
- ordinary calls rely on the frontend and on matching extern definitions.
  The [extern inventory](semantic_analysis_draft.md#12-standard-library-and-extern-functions)
  records native compiler and linker failures for missing or incompatible definitions.
- recursive by-value layouts are rejected. There is no implicit pointer or box.
- Unit is usable for effect-only returns. Storing a Unit result is still
  unsupported (G-111).
- scalar top-level globals support literal and supported unary initializers;
  arbitrary computed initializers are rejected during AST -> 3AC lowering.

## 10. Test Coverage Pointers

Primary coverage lives in:

- [StructEqualityTest](../c-backend/src/test/kotlin/org/nnezh/compiler/StructEqualityTest.kt)
  for structural equality, constructor kinds, sum tags and invalid metadata;
- [EqualityExecutionTest](../src/test/kotlin/org/nnezh/root/EqualityExecutionTest.kt)
  for generated comparisons, specialization and observable call counts with MSVC;
- `c-backend/src/test/kotlin/org/nnezh/compiler/CTranspileTest.kt` for direct
  opcode-to-C rendering, prototypes, arrays, strings, `Long`, products, sums,
  and malformed TAC diagnostics;
- `src/test/kotlin/org/nnezh/root/BredCompilationFactoryTest.kt` for root
  frontend-to-C integration, stdlib injection, global arrays, product/sum code,
  and [the deployment health radar fixture](../test-fixtures/deploymentHealthRadar.bred).
  The separate [CLI demo](../examples/3ac.bred) uses Maybe and reads an Int.
- `deploymentHealthRadar` in `TACInstructionSequenceTest` for checks that
  sum payload binding reaches ordinary `LOAD_FIELD` instructions before C
  rendering.

