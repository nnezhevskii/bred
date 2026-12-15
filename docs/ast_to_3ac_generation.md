# AST to 3AC Generation

This document describes the active lowering layer implemented by
`LLTACGenerator` and `LLTACExpressionSubgenerator`. It covers the pipeline
stage that turns the resolved, instantiated, semantically checked Bred AST into
low-level three-address code (`LLTACElement`).

The next layer, 3AC to C, is documented separately in
[3AC to C Generation](3ac_to_c_generation.md).

## 1. Scope and Inputs

3AC generation runs after:

1. parsing into `ProgramRoot`;
2. context collection;
3. type resolution through `ProgramTypeResolver`;
4. context recollection and template/typeclass instantiation through `TemplateInstantiator`;
5. context recollection and a final `ProgramTypeResolver` pass;
6. semantic analysis through `SemanticAnalyzer.analyzeWithResult`, sharing the
   context from step 5. There is no collector after the final resolver.

The generator requires:

- a resolved AST;
- `ProgramGlobalContext`, with concrete type, constructor, product, sum, and
  extern/function metadata;
- `expressionTypes`, the identity-based semantic type table produced by
  semantic analysis;
- `resolvedSymbols`, the identity-based binding table for the same AST;
- `resolvedCalls`, the identity-based table of selected call signatures and
  target kinds, including bare nullary constructor expressions.

The generator does not redo semantic validation. It assumes semantic analysis
has already rejected bad lvalues, wrong branch coverage, unknown fields,
wrong constructor arguments. General expression `when` is still rejected by
lowering, including Unit-valued expression positions; statement `when` works.

## 2. Core 3AC Structures

Every generated item implements `LLTACElement`:

| Element | Meaning |
|---------|---------|
| `LLTACFunc(name, type)` | Function boundary and return type. Printed as `func name`. |
| `LLTACLabel(name)` | Control-flow target. |
| `LLTACInstruction(opcode, destination, arg1, arg2, location)` | Ordinary 3AC instruction; optional source location is used by checked Int addition. |
| `LLTACRetInstruction(value)` | Return instruction. `value == null` means `Unit`. |
| `LLTACGlobalStaticArray(name, type, size, initialValues)` | Top-level static array declaration. |
| `LLTACGlobalScalar(name, type, initialValue)` | Top-level primitive constant storage. |

`Operand` variants:

| Operand | Role |
|---------|------|
| `Variable(name, type)` | Left and right value. Used for locals, params, fields by name, arrays, and owner paths such as `person.address`. |
| `IntConst`, `LongConst`, `DoubleConst`, `BoolConst`, `StringConst` | Literal right values. |
| `TypeConst(type)` | Metadata operand for struct and sum definitions. |
| `FunctionCall(name, type, kind)` | Selected `FUNCTION`, `PRODUCT_CONSTRUCTOR`, or `SUM_CONSTRUCTOR` target for `CALL`. |
| `Label(label)` | Jump target. |

Temporary names come from `TACNameEmitter`:

- variables: `var1`, `var2`, ...;
- labels: `lbl1`, `lbl2`, ....

The emitter is shared across the whole `LLTACGenerator` instance. Numbering is
therefore deterministic for one traversal but intentionally not scoped per
function.

User storage names come from explicit `SymbolId.toTacName()`, independently of
diagnostic `toString()`: `param_<name>_<id>`, `local_<name>_<id>`, and
`global_<name>_<id>`. These namespaces are distinct from temporaries, including
when the source contains `var3` or a later local declaration named `var4`.
TAC preserves source spelling; portable C identifiers are allocated by the
C backend, without changing field names or call targets.

## 3. Global Traversal Order

`ProgramRoot` lowers in this order:

1. type declarations;
2. global variables;
3. functions.

This order matters for the C backend:

- struct metadata appears before function bodies;
- global static arrays appear before function prototypes;
- function definitions appear after type/global metadata.

The TAC list keeps source order within the type declarations. The
[C backend](3ac_to_c_generation.md#41-struct-definitions) orders their
definitions using the by-value field dependencies. It also checks for cycles.
An empty product has no `FIELD` instruction.

Typeclasses and instances are not visited by the root traversal. The active
pipeline expects `TemplateInstantiator` to clone needed instance methods into
ordinary functions and remove runtime relevance from raw typeclass constructs.

## 4. Function and Local State

For every `FunctionDeclAstNode`:

1. `localVariableTypes` is cleared.
2. `LLTACFunc(functionName, resultType)` is emitted.
3. Each argument is put into `localVariableTypes` using its resolved TAC name.
4. Each argument emits `GET_PARAM name:type`.
5. The function body is lowered. Calls use analyzer-selected `resolvedCalls`.

Current function name mangling inside `LLTACGenerator` is identity:
`mangleFunctionName(function) = function.name`. Generic and instance method
names are expected to have already been rewritten by `TemplateInstantiator`.

`localVariableTypes` is used only by field-access lowering. It tracks function
arguments, scalar locals, local arrays, and temporary branch bindings for sum
payload patterns.

## 5. Type Declarations

### 5.1 Product Types

`DeclareProductTypeASTNode` lowers to:

```text
STRUCT_DEF ProductType
FIELD field1:Type1
FIELD field2:Type2
STRUCT_DEF_END
```

Fields are read from `globalContext.productFields(type)`, not directly from the
AST node. This is important for resolved/instantiated generic products.

Edge cases:

- mutability is not represented in 3AC; it is semantic-only;
- product constructor calls use `CALL` with an explicit `PRODUCT_CONSTRUCTOR`
  target kind selected during semantic analysis.

### 5.2 Sum Types

`DeclareSumTypeASTNode` lowers to struct metadata plus sum variant metadata.

For:

```bred
type Response = Success(value: Int, message: String) | Failure
```

3AC shape:

```text
STRUCT_DEF Response
FIELD tag:Int
FIELD Success_value:Int
FIELD Success_message:String
STRUCT_DEF_END
SUM_VARIANT Response Success:Response 0:Int
SUM_VARIANT_FIELD Response Success:Response Success_value:Int
SUM_VARIANT_FIELD Response Success:Response Success_message:String
SUM_VARIANT Response Failure:Response 1:Int
```

Rules:

- every sum struct has `tag:Int`;
- payload fields are flattened into the owner struct;
- when neither name contains an underscore, the field is `<Variant>_<field>`;
- if either name contains an underscore, prefix that spelling with
  `v<variant length>_`. The length is Kotlin `String.length` for the
  original variant identifier. For example, `A(b_c: Int)` uses `v1_A_b_c`
  and `A_b(c: Int)` uses `v3_A_b_c`. The struct declaration, variant
  metadata and payload loads use the same spelling;
- type-argument payloads use synthetic field names from context, such as
  `value0`, so `Just<Int>` becomes `Just_value0`;
- variant tags are declaration indexes.

If `globalContext.sumDefinition(type)` is absent, the generator emits nothing
for that declaration. In the [G-102 direct API check](AST_TAC_TODO.md#g-102),
clearing `sumTypes` after analysis removed every layout instruction for S
while `GET_PARAM` continued to use S. Keep the final context intact through
lowering. Re-analyze after cloning the AST ([G-99](AST_TAC_TODO.md#g-99)).

## 6. Global Variables

Top-level arrays and primitive scalar constants lower to explicit storage:

```text
global global_limit_18:Int = 7:Int
global global_a_19:Array<Int>[1] [-1:Int]
```

Rules:

- `DeclareGlobalVariableASTNode.size != null` emits `LLTACGlobalStaticArray`;
- element type is the declared type normalized to `Array<T>`;
- a sized array can omit its initializer or use an array literal. The numeric
  symbol suffixes above are illustrative and depend on declarations in scope.
- initializer elements may be literal `Boolean`, `Double`, `Int`, `Long`, or
  `String`;
- unary numeric `-` and Boolean `!` are evaluated for scalar/array constants;
- integer overflow in that evaluation is diagnosed;
- other global initializer expressions throw a TAC generation error;
- scalar globals emit `LLTACGlobalScalar` and use the same symbol ID at reads.

## 7. Statements

### 7.1 Block

`BlockAstNode` lowers by concatenating every statement's 3AC.

There is no explicit block/scope marker in 3AC. Local names must already be
distinct across source scopes. `SymbolId.toTacName()` supplies that identity;
the C backend separately handles identifier spelling.

### 7.2 Scalar Local Declaration

`ScalarVariableInitializationASTNode(name, type, expression, isMutable)`:

Here `name` means the resolved symbol's TAC name, not the source spelling.

1. records `name -> type` in `localVariableTypes`;
2. lowers the initializer with preferred destination `name`;
3. if the initializer final variable differs from `name`, emits
   `ASSIGN name:type final:type`.

Mutability is not represented in 3AC.

### 7.3 Local Static Array Declaration

`ArrayDeclarationASTNode`:

```text
ALLOC name:Array<T> T size
```

Then, if the initializer is an array literal, for each element:

```text
ASSIGN indexTmp:Int i:Int
<element expression into valueTmp>
STORE array:Array<T> indexTmp:Int valueTmp:T
```

Rules and edge cases:

- a sized declaration with zero elements emits `ALLOC` of size zero and no stores.
  The backend chooses the physical storage size.
- a local unsized alias uses a regular assignment or call result and shares
  the source array's storage. The analyzer rejects [unsafe returns](semantic_analysis_draft.md#85-returning-arrays)
  before lowering.
- array initializer expressions are only lowered in declaration context;
- `ArrayInitializationExpressionASTNode` used as a standalone expression is a
  TAC generation error;
- array size/type checks are semantic-phase responsibilities.

### 7.4 Assignment

Assignment dispatches by lvalue kind.

#### Variable lvalue

`x = expr` lowers `expr` with preferred destination `x`. If expression lowering
returns another final variable, emits an extra `ASSIGN x final`.

#### Array element lvalue

`arr[index] = expr` lowers:

```text
<index expression into indexTmp:Int>
<rhs expression into valueTmp:T>
STORE arr:Array<T> indexTmp:Int valueTmp:T
```

The array type is reconstructed as `Array<rhsType>`.

#### Product field lvalue

`person.address.city = expr` lowers:

```text
<rhs expression into tmp>
STORE_FIELD person.address:Address city:String tmp:String
```

The owner path and field type are computed from `localVariableTypes` and
`globalContext.productFields`.

Unsupported lvalue kinds throw `unexpected lvalue for TAC generation`.

### 7.5 Call Statement

`CallFunctionStatementAstNode(expression)` uses the analyzed result type
(`expression.tacType()`) for the call target. It passes `variable = null` to
discard the result, so `readInt()` as a statement emits `CALL readInt:Int 0:Int`.

The statement parser routes an identifier followed by `(` to the expression
parser. A larger expression such as `f() + 1` can therefore reach this point.
Binary lowering requires a destination and rejects this case (G-14).

### 7.6 If Statement

`if (condition) thenBlock else elseBlock` lowers:

```text
<condition into condTmp:Boolean>
JMP_IF_NOT elseLabel condTmp:Boolean
<then block>
JMP endLabel        ; only when else exists
elseLabel:
<else block>        ; only when else exists
endLabel:           ; or elseLabel when there is no else
```

No phi/join values exist; this is statement-level control flow only.

### 7.7 While Statement

`while (condition) body` lowers:

```text
beginLabel:
<condition into condTmp:Boolean>
JMP_IF_NOT endLabel condTmp:Boolean
<body>
JMP beginLabel
endLabel:
```

### 7.8 For Statement

`ForStatementAstNode` already contains desugared block content from parsing.
The generator simply visits `desugaredContent`.

The active desugaring is documented in the [grammar](grammar.md); the generator does
not know original `for` bounds. The user body is a nested `BlockAstNode` and
the following assignment carries `AssignmentOrigin.FOR_INCREMENT`. Cloning,
resolution, and specialization preserve that origin. Flow analysis recognizes
returning blocks and exempts only the synthetic step from unreachable-source
checks; a source assignment after returning branches still produces an error.

### 7.9 Return Statement

`return` lowers to:

```text
RET Unit
```

`return expr` lowers:

```text
<expr into tmp>
RET tmp:Type
```

For `return g()` with Unit result, lowering emits CALL without destination followed by RET Unit; no void temporary is materialized.

The explicit/synthetic flag is not represented in 3AC. Control-flow checks have
already happened in semantic analysis.

### 7.10 When Statement

Only statement-form `when` is lowered. `WhenExpressionASTNode` in expression
position is rejected by the expression subgenerator.

The subject is lowered once:

```text
<subject into subjectTmp:SubjectType>
```

Then every branch is emitted in source order.

#### Sum-typed branch

For a branch matching a sum variant:

```bred
Just(value) -> { body }
```

lowering shape:

```text
LOAD_FIELD actualTag:Int subjectTmp:Maybe_Int tag:Int
ASSIGN expectedTag:Int <variantTag>:Int
EQ cond:Boolean actualTag:Int expectedTag:Int
JMP_IF_NOT nextLabel cond:Boolean
LOAD_FIELD value:T subjectTmp:Maybe_Int Just_value:T
<body>
JMP endLabel
nextLabel:
```

Bare variant branches such as `Just ->` are the same tag check without payload
loads. Payload binding is positional and follows the flattened sum field names.

The generator temporarily records payload binding names in `localVariableTypes`
while lowering the branch body, then restores previous entries. This supports
field access on payload-bound product values during that branch.

Semantic analysis enforces:

- known variants;
- no duplicate variants;
- exhaustiveness unless `else` exists;
- payload arity;
- simple variable names;
- no binding name duplicates/redeclarations.

#### Non-sum branch

For non-sum subjects, or non-pattern conditions:

```text
<condition into branchValue>
EQ cond:Boolean subjectTmp:SubjectType branchValue:SubjectType
JMP_IF_NOT nextLabel cond:Boolean
<body>
JMP endLabel
nextLabel:
```

#### Else branch

`else -> body` lowers to:

```text
<body>
JMP endLabel
```

The final `endLabel` is emitted after all branches.

Completeness note: if semantic analysis failed to enforce sum exhaustiveness,
3AC would still emit a fallthrough path to the end label without executing any
branch. Exhaustiveness is intentionally a semantic-layer invariant, not a TAC
layer invariant.

## 8. Expressions

Expression lowering returns:

```kotlin
LLTACExpressionSubgeneratorResult(
    instructions: List<LLTACElement>,
    finalVariable: String?,
    finalType: TypeSign,
)
```

Most expression forms need a destination variable. Variables and call
statements may have no destination.

### 8.1 Literals

`Int`, `Long`, `Double`, `Boolean`, and `String` literals lower to `ASSIGN`:

```text
ASSIGN dest:Int 1:Int
ASSIGN dest:Long 1:Long
ASSIGN dest:String text:String
```

Long assignment uses `Operand.LongConst` when destination type is `Long`;
otherwise integer-looking values use `Operand.IntConst`.

### 8.2 Variable Expression

For an ordinary variable:

```text
; no instruction
finalVariable = variableName
```

For a visible zero-argument constructor, such as a nullary sum variant:

```text
CALL dest:OwnerType Constructor:OwnerType[SUM_CONSTRUCTOR] 0:Int
```

The analyzer prefers an existing variable binding. Lowering reads the
constructor fact from `resolvedCalls` if present and otherwise gets the
variable's symbol from `resolvedSymbols`. Product nullary constructors use
`PRODUCT_CONSTRUCTOR` instead. Neither path re-resolves the source name.

### 8.3 Binary Expression

Both operands are lowered in source order. An existing variable can be used
directly. Computed operands normally use temporaries.

| Bred operator | 3AC opcode |
|---------------|------------|
| `+` | `ADD_i32` for Int/Int; `ADD` for Long, Double, or String |
| `-` | `SUB` |
| `*` | `MUL` |
| `/` | `DIV` |
| `%` | `MOD` |
| `==` | `EQ` |
| `!=` | `NEQ` |
| `<` | `LT` |
| `>` | `GT` |
| `<=` | `LE` |
| `>=` | `GE` |
| `&&` | `AND` |
| `\|\|` | `OR` |

Shape:

```text
<left into leftTmp>
<right into rightTmp>
OP dest:ResultType leftTmp:LeftType rightTmp:RightType
```

`ADD_i32` carries the operator position for the runtime overflow diagnostic.
Other arithmetic opcodes do not imply overflow checks.

No short-circuit lowering exists for `&&` or `||`; both operands are lowered
before `AND`/`OR`.

### 8.4 Unary Expression

| Bred operator | 3AC opcode |
|---------------|------------|
| `!` | `NOT` |
| unary `-` | `NEG` |

Shape:

```text
<operand into tmp>
NOT dest:Boolean tmp:Boolean
NEG dest:T tmp:T
```

### 8.5 Function and Constructor Call

Arguments are lowered left-to-right into temporaries, then emitted as `PARAM`
instructions in the same order, followed by `CALL`.

```text
<arg1 into tmp1>
<arg2 into tmp2>
PARAM tmp1:T1
PARAM tmp2:T2
CALL dest:Result functionName:Result 2:Int
```

The selected signature and target kind come from `resolvedCalls[expression]`.
TAC records the signature name, actual return type, and kind independently of
the optional destination. Missing call facts are a lowering error. A function
sharing a constructor's name remains a `FUNCTION`, including discarded calls.
Constructor operands include `[PRODUCT_CONSTRUCTOR]` or `[SUM_CONSTRUCTOR]` in
their textual representation; ordinary function operands retain `name:Type`.

Calls in statement position have an empty destination and retain their return type.

```text
CALL println:Unit 1:Int
CALL readInt:Int 0:Int
```

### 8.6 Array Element Access

`arr[index]` lowers:

```text
<index into indexTmp:Int>
LOAD dest:T arr:Array<T> indexTmp:Int
```

The result destination is currently a fresh temporary, not the preferred
destination passed into expression lowering. Assignment/return callers use the
returned final variable.

### 8.7 Product Field Access

`person.address.city` lowers:

```text
LOAD_FIELD dest:String person.address:Address city:String
```

The generator resolves each intermediate field through product metadata:

1. root type comes from `localVariableTypes`;
2. every intermediate field must itself be a product type;
3. final field type becomes result type.

Missing local root, missing product metadata, or missing fields are TAC
generation errors. In the normal pipeline, semantic analysis should have
already rejected these cases.

### 8.8 Array Initializer Expression

`ArrayInitializationExpressionASTNode` is not a general expression in 3AC.
It must be consumed by an `ArrayDeclarationASTNode`. Direct expression lowering
throws:

```text
array initializer should be lowered by ArrayDeclarationASTNode
```

### 8.9 When Expression

Value-producing `when` is not supported by this layer. Expression lowering for
`WhenExpressionASTNode` throws:

```text
when expression TAC lowering is not supported yet
```

Statement-form `WhenStatementAstNode` is supported as described above.

## 9. Complete AST Coverage Matrix

| AST node | 3AC behavior |
|----------|--------------|
| `ProgramRoot` | Visits types, globals, functions in order. |
| `DeclareProductTypeASTNode` | Emits struct definition metadata. |
| `DeclareSumTypeASTNode` | Emits tagged struct metadata plus sum variant metadata. |
| `SumTypeVariantASTNode` | Not visited directly; consumed through sum definition metadata. |
| `SumTypeVariantFieldASTNode` | Not visited directly; consumed through sum definition metadata. |
| `FunctionDeclAstNode` | Emits function boundary, params, body. |
| `FunctionArgument` | Emits `GET_PARAM` when part of function declaration. |
| `BlockAstNode` | Concatenates statement lowering. |
| `ScalarVariableInitializationASTNode` | Emits initializer and optional assign. |
| `ArrayDeclarationASTNode` | Emits `ALLOC` and initializer stores. |
| `DeclareGlobalVariableASTNode` | Emits global static arrays or primitive scalar constants. |
| `AssignmentStatementAstNode` | Dispatches to variable, array element, or field store. |
| `CallFunctionStatementAstNode` | Emits a `CALL` with the expression's result type and an empty destination. |
| `ReturnFunctionStatementAstNode` | Emits `RET`. |
| `IfStatementAstNode` | Emits conditional jumps and labels. |
| `WhileStatementAstNode` | Emits loop labels and jumps. |
| `ForStatementAstNode` | Visits parser-desugared block. |
| `WhenStatementAstNode` | Emits statement pattern matching / equality dispatch. |
| `WhenBranchAstNode` | Not visited directly; consumed by `WhenStatementAstNode`. |
| `TypeClassDeclAstNode` | Ignored by root traversal. Expected to be handled by template instantiation. |
| `TypeClassMethodDeclAstNode` | Ignored directly. |
| `InstanceDeclAstNode` | Ignored directly. Instantiated methods should already be ordinary functions. |
| `EmptyNode` | No-op. |
| `IntLiteralExpressionASTNode` | `ASSIGN` literal. |
| `LongLiteralExpressionASTNode` | `ASSIGN` literal. |
| `DoubleLiteralExpressionASTNode` | `ASSIGN` literal. |
| `BooleanLiteralExpressionASTNode` | `ASSIGN` literal. |
| `StringLiteralExpressionASTNode` | `ASSIGN` literal. |
| `VariableExpressionASTNode` | No instruction, or zero-arg constructor `CALL`. |
| `FunctionCallExpressionASTNode` | Argument lowering, `PARAM`, `CALL`. |
| `BinaryExpressionASTNode` | Operand lowering plus binary opcode. |
| `UnaryExpressionASTNode` | Operand lowering plus unary opcode. |
| `ArrayElementAccessASTNode` | Index lowering plus `LOAD`. Also accepted as assignment lvalue. |
| `FieldAccessChainExpressionASTNode` | `LOAD_FIELD`. Also accepted as assignment lvalue via `STORE_FIELD`. |
| `ArrayInitializationExpressionASTNode` | Only supported inside array declarations/global arrays. Direct expression lowering errors. |
| `WhenExpressionASTNode` | Statement-only. Direct expression lowering errors. |

## 10. Edge Cases and Invariants

- The layer is intentionally not exhaustive over invalid programs; semantic
  analysis owns validity.
- `when` exhaustiveness is not rechecked here.
- There are no phi nodes or SSA semantics; variables are mutable names.
- 3AC has no lexical block markers. C locals are function-scoped later.
- Sum payload binding names are temporarily inserted into `localVariableTypes`
  only while lowering that branch.
- Product/sum values are represented as by-value structs, not pointers.
- Static array sizes are storage-layer details, not part of `TypeSign`.
- Local and global static arrays are supported; arrays of arrays are not
  intentionally supported by the backend.
- Typeclass and instance declarations should not need direct lowering after
  template instantiation.
- `mangleFunctionName` is identity in this layer; if a new feature introduces
  runtime overloads after instantiation, it must ensure names are already
  unique before 3AC generation.

## 11. Test Coverage Pointers

Primary coverage lives in:

- `tac/src/test/kotlin/org/nnezh/lltag/LLTAGCompileExpectationsTest.kt`
  for direct expectations around failures, arrays, products, sums, `when`,
  generics, and TAC shape;
- `tac/src/test/kotlin/org/nnezh/lltag/TACInstructionSequenceTest.kt` for typed
  instruction sequences derived from the programs in `tac/src/test/resources`;
- `tac/src/test/resources/deploymentHealthRadar.bred` for a standalone TAC fixture
  covering product fields, generic products/sums, and sum payload patterns.

