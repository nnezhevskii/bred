# bred - Grammar Reference

This document describes the syntax accepted by the current `lexer` and `parser`
modules. Unless marked as complete programs, examples illustrate individual syntax
forms and can depend on surrounding declarations. For executable examples and
their tested stages, see the [example inventory](../README.md#examples).

Source of truth:

- `lexer/src/main/kotlin/org/nnezh/lexer`
- `lexer/src/test/kotlin/org/nnezh/lexer`
- `parser/src/main/kotlin/org/nnezh/bred/ast`
- `parser/src/test/kotlin/org/nnezh/bred/ast/ParserTest.kt`
- `parser/src/main/kotlin/org/nnezh/bred/context`

Semantic checks are documented in [Semantic Analysis](semantic_analysis_draft.md).
The compiler-wide type model and resolution pipeline are documented in
[Type System and Compiler Pipeline](type_system.md).

## 1. Lexical Structure

The lexer is hand-written and returns either the first `LexerError` or a token
list ending with one synthetic `EOF` token.

```ebnf
letter      ::= Char.isLetter ;
digit       ::= Char.isDigit ;
identifier  ::= ( letter | "_" ) { letter | digit | "_" } ;
```

Identifiers are Unicode-aware through Kotlin character predicates. After an
identifier is scanned, exact text is matched against the keyword table.

### 1.1 Keywords

```text
fun val var if else return while for in to true false mut type typeclass instance when
```

Keywords are case-sensitive. Prefixes and longer words are identifiers:
`function`, `valuable`, `typeclasses`, `instanceOf`.

`mut` is consumed only by product type declarations: `type mut Name(...)`.
Semantic analysis uses it to decide whether product fields may be assigned.

### 1.2 Literals

```ebnf
intLiteral     ::= digit { digit } ;
longLiteral    ::= digit { digit } "L" ;
doubleLiteral  ::= digit { digit } "." digit { digit } ;
stringLiteral  ::= '"' { stringChar | escapeSequence } '"' ;
escapeSequence ::= "\" ( "n" | "t" | "r" | '"' | "\" | "0" ) ;
booleanLiteral ::= "true" | "false" ;
```

Unsuffixed integer literals become `IntLiteralExpressionASTNode` and have
semantic type `Int`. The lexer stores their scanned numeric value as Kotlin
`Long` before the parser builds the `Int` literal AST node.
The parser rejects magnitudes outside `0..2147483647`, except for the magnitude
`2147483648` immediately under unary minus, which becomes the literal
`-2147483648`. Array sizes must be in `0..2147483647`; conversion never wraps.

Integer literals with an uppercase `L` suffix, for example `42L`, become
`LongLiteralExpressionASTNode` and have semantic type `Long`. Values outside
the positive Kotlin `Long` range are lexer errors. The sign is a separate
token, so `-9223372036854775808L` also fails when scanning the magnitude.

A dot starts a double literal only when followed by a digit. Therefore `3.`
lexes as `3` and `.`, `.5` lexes as `.` and `5`, and `1..2` lexes as
`1`, `.`, `.`, `2`.

Numbers glued to an identifier or underscore, for example `12abc`, `12Labc`,
or `1_000`, are lexer errors.

String literals decode `\n`, `\t`, `\r`, `\"`, `\\`, and `\0`. Raw newlines,
unknown escapes, EOF inside a string, and a trailing backslash produce lexer
errors.

### 1.3 Operators

```text
+  -  *  /  %  =  ==  !=  <  >  <=  >=  &&  ||  !  ->
```

The lexer recognizes multi-character operators greedily. A lone `&` is a lexer
error with a hint for `&&`. A lone `|` is punctuation.

### 1.4 Punctuation

```text
( ) { } [ ] , : . |
```

`;` is rejected by the lexer. The dot token is used by identifier-rooted product
field access chains. The pipe token separates sum type variants.

### 1.5 Whitespace and Comments

Whitespace satisfying `Char.isWhitespace()` is skipped.

```ebnf
lineComment  ::= "//" { anyCharExceptNewline } ;
blockComment ::= "/*" { anyChar } "*/" ;
```

Comments do not produce tokens. Block comments are not nested.

## 2. Program

```ebnf
program      ::= { topLevelDecl } EOF ;
topLevelDecl ::= functionDecl
               | globalValDecl
               | typeDecl
               | typeclassDecl
               | instanceDecl ;
```

Top-level `var`, statements, assignments, and call statements are rejected.
Top-level declarations are stored in separate `ProgramRoot` lists
(`types`, `functions`, `globalVariables`, `typeClasses`, `instances`); the AST
does not preserve one combined top-level declaration order.

## 3. Types

The parser stores type syntax as `TypeRef(name, args)`. `TypeRef` is not a
semantic type; concrete `TypeSign` instances are created and returned by
`ProgramGlobalContext` / `TypeRegistry` during the resolution phase. Unknown
concrete type names are rejected during resolution, while generic names are
valid only in the generic scope that declares them.

```ebnf
typeSign ::= identifier [ "<" typeSign { "," typeSign } ">" ] ;
```

Examples:

```bred
Int
String
List<Int>
Pair<A, B>
Codec<List<Int>>
```

Empty type argument lists are invalid: `Box<>`. Trailing commas are invalid:
`Pair<A,>`.

Primitive names initialized by `ProgramGlobalContext` and used by tests and
built-ins are `Int`, `Long`, `Double`, `String`, `Boolean`, and `Unit`.

## 4. User-Defined Types

```ebnf
typeDecl ::= productTypeDecl | sumTypeDecl ;
```

Type declarations are represented as `DeclareTypeASTNode` values in
`ProgramRoot.types`.

### 4.1 Product Types

```ebnf
typeParams      ::= "<" identifier { "," identifier } ">" ;
productTypeDecl ::= "type" [ "mut" ] identifier [ typeParams ]
                    "(" [ productField { "," productField } ] ")" ;
productField    ::= identifier ":" typeSign ;
```

Examples:

```bred
type Address(city: String)
type Person(name: String, age: Int, address: Address)
type Box<T>(value: T)
type mut Counter(value: Int)
type Empty()
```

The optional `mut` keyword is stored as
`DeclareProductTypeASTNode.isMutable`. Semantic analysis allows product field
assignment only when the owner product type was declared with `mut`; the
mutability of the root variable binding does not control field assignment.

Field types accept the full `typeSign` grammar. Given the earlier `Person`
declaration, a field can use a specialization of a generic product.

```bred
type Box<T>(value: T)
type PersonBox(value: Box<Person>)
```

The compiler specializes `Box<Person>` before the final resolution pass.
For a local `person: Person`, construct the wrapper with
`PersonBox(Box<Person>(person))`.

The parser rejects duplicate field names inside one product type declaration.
Trailing commas are invalid. Product and sum type parameters are plain
identifiers. The constraints allowed in function generic parameters are
rejected here. Empty products such as `type Empty()` have a zero-argument
constructor and no accessible fields.

Products can refer to later declarations. For example, `type A(b: B)` may
precede `type B(n: Int)`. The C backend orders definitions by their fields,
including sum payloads. A by-value cycle such as `type Node(next: Node)`
has no finite layout and fails during C generation. Recursive generic
expansion such as `Node<T>(next: Node<T>)` fails during specialization.

Product type names are registered by `ProgramContextCollector`. Constructor
calls use normal call syntax. An ordinary function with a matching signature
takes precedence over a constructor. When a product constructor is selected,
its argument types must match the declared field types in order. Construct
products and sums inside functions because global initializers are restricted.

```bred
fun city(): String {
    val person: Person = Person("Nika", 7, Address("Berlin"))
    return person.address.city
}
```

Product field access is part of the expression grammar. Product field
assignment is part of the assignment grammar. The current compiler parses,
analyzes, lowers, and renders nested field chains whose root is an identifier,
for example `person.address.city`.

### 4.2 Sum Types

```ebnf
sumTypeDecl     ::= "type" identifier [ typeParams ] "=" sumVariant
                    { "|" sumVariant } ;
sumVariant      ::= identifier [ variantTypeArguments ] [ variantFields ] ;
variantTypeArguments ::= "<" typeSign { "," typeSign } ">" ;
variantFields   ::= "(" [ variantField { "," variantField } ] ")" ;
variantField    ::= identifier ":" typeSign ;
```

Examples:

```bred
type MaybeInt = Nothing | Just<Int>
type Maybe<T> = Just<T>(value: T) | Nothing
type Response = Success(value: Int) | Fail(reason: String, code: Int)
```

`type mut Name = ...` is rejected; `mut` is product-only. The parser rejects
duplicate variant names within one sum type and duplicate named fields within
one variant. Empty generic argument lists, trailing commas, missing field
colons, and dangling `|` tokens are invalid.

Each variant is registered as a constructor. Named variant fields become
constructor arguments in declaration order. A variant with type arguments and no
named field list is treated as a positional payload constructor with synthetic
field names `value0`, `value1`, and so on:

```bred
fun choose(flag: Boolean): MaybeInt {
    if (flag) { return Just(1) }
    return Nothing
}
```

For bare nullary variants, a visible variable takes precedence. If multiple
sums expose the same nullary name, unqualified selection can fail (G-72).

Generic sums can be specialized by an explicit call such as `Just<T>(value)`
inside a generic function. A concrete type in a function signature also
registers its constructors. An implicit call such as `Just(2)` can use a
unique matching constructor from a later declaration. See
[template instantiation](type_system.md#8-template-instantiation) and
[ambiguous calls](semantic_analysis_draft.md#62-calls).

## 5. Functions

```ebnf
functionDecl  ::= "fun" identifier [ genericParams ] functionParams [ returnType ] block ;
genericParams ::= "<" genericParam { "," genericParam } ">" ;
genericParam  ::= identifier [ ":" identifier { "+" identifier } ] ;
functionParams ::= "(" [ functionParam { "," functionParam } ] ")" ;
functionParam ::= identifier ":" typeSign [ "[]" ] ;
returnType    ::= ":" typeSign ;
```

If `returnType` is omitted and the next token is `{`, the parser assigns
`Unit`.

Examples:

```bred
fun main(): Unit { }
fun main() { }
fun id(value: Int): Int { return value }
fun first(values: Int[]): Int { return values[0] }
fun prettyPrint<A: Printable>(a: A) { println(toPrettyPrinter(a)) }
fun sortAndPrint<A: Ordered + Printable>(a: A) { prettyPrint(a) }
fun pair<A: Printable, B>(a: A, b: B): Pair<A, B> { return makePair(a, b) }
```

The first two declarations show alternative spellings of a single main.
The last three assume declarations for their constraints and helper functions.

Parameter arrays can use `Type[]` and are represented as a parsed element
`TypeRef` plus `FunctionArgument.isArray = true`; later phases use
`ProgramGlobalContext.arrayOf(elementType)` for the actual `Array<T>` type.
The type spelling `Array<Int>` also works as a parameter. Sized parameter
arrays such as `Int[3]` are not supported.

Trailing commas in generic parameter lists and function parameter lists are
invalid.

### 5.1 Synthetic Return

After parsing a function body, if the top-level block has no
`ReturnFunctionStatementAstNode`, the parser appends:

```text
ReturnFunctionStatementAstNode(expression = null, explicit = false)
```

This happens regardless of the declared return type. The semantic analyzer
ignores this synthetic return when checking flow. A non-Unit function still
needs a guaranteed explicit return: for example, both branches of a top-level
if/else returning values satisfy the check. Returns only inside loops do not.
Nested returns do not suppress the parser's synthetic return insertion.

## 6. Typeclasses and Instances

```ebnf
typeclassDecl ::= "typeclass" identifier "<" identifier ">"
                  "{" { typeclassMethod } "}" ;

typeclassMethod ::= "fun" identifier functionParams [ ":" typeSign ] ;

instanceDecl ::= "instance" typeSign "{" { functionDecl } "}" ;
```

Typeclass declarations require exactly one unconstrained generic parameter.
Typeclass methods declare signatures without bodies. An omitted method result
always means the built-in `Unit`. In `typeclass C<Unit>`, an explicit `: Unit`
refers to the type parameter. Similarly, in `typeclass C<Array>`, the parameter
`values: Array[]` denotes an array whose element type is the type parameter.

An instance header must be a type sign with exactly one type argument. The
outer type name is the typeclass name and the single argument is the target
type.

Examples:

```bred
typeclass Printable<A> {
    fun toPrettyPrinter(a: A): String
}

instance Printable<Int> {
    fun toPrettyPrinter(a: Int): String {
        return intToString(a)
    }
}

instance Codec<List<Int>> {
    fun encode(values: List<Int>): String {
        return stringify(values)
    }
}
```

Invalid forms:

```bred
typeclass Printable { fun print(a: Int) }
typeclass Printable<A> { fun print(a: A) { println(a) } }
instance Printable { }
instance Printable<Int, String> { }
```

## 7. Variables and Arrays

```ebnf
globalValDecl ::= valDecl ;

valDecl        ::= scalarValDecl | staticArrayValDecl ;
varDecl        ::= scalarVarDecl ;

scalarValDecl  ::= "val" identifier ":" typeSign "=" expression ;
scalarVarDecl  ::= "var" identifier ":" typeSign "=" expression ;

staticArrayValDecl ::= "val" identifier ":" typeSign "[" intLiteral "]"
                       [ "=" arrayInitList ] ;

arrayInitList  ::= "[" [ expression { "," expression } ] "]" ;
```

Only `val` enters the sized-array declaration branch of
`VariableInitializationParser`. It rejects `var xs: Int[3]`.

Examples:

```bred
val answer: Int = 42
val uninitialized: Int[3]
val values: Int[3] = [1, 2, 3]
val explicitArray: Array<Int>[3]

fun main(): Unit {
    val n: Int = 1
    val wide: Long = 1L
    var total: Int = 0
}
```

`Array<T>[n]` is accepted as the explicit array type form used by generic
helpers. `T[n]` is the compact element-type form. Both denote a static array
binding whose value type in semantic analysis is `Array<T>`. The same forms are
accepted for top-level immutable globals, for example `val values: Int[3]`.

Array sizes in declarations must be integer literals. `val xs: Int[n]` and
`val xs: Int[]` are invalid. Array initializers reject scalar right-hand sides,
trailing commas, and consecutive commas. `Int[0] = []` declares an empty
array with no valid index. Direct access and access through immutable aliases
to a known empty array are rejected. Lists are parsed as expressions, but semantic analysis only
accepts them as direct initializers of sized arrays.

Local declarations without a size such as `val b: Array<Int> = a` bind a
reference to existing storage. Writing `b[0]` also changes `a[0]`. Using
`var` permits rebinding the reference to another array. Array returns must
pass the [lifetime check](semantic_analysis_draft.md#85-returning-arrays).

Global static arrays are emitted as C global storage. The current TAC/C lowering
supports absent initializers and lists of primitive literals with unary `-` or
`!`. Global scalar `val` declarations support the same constant forms and emit
explicit global storage. Other initializer forms produce a lowering diagnostic;
richer compile-time expressions are tracked in [G-61](AST_TAC_TODO.md#g-61).

## 8. Blocks and Statements

```ebnf
block     ::= "{" { statement } "}" ;
callStmt  ::= identifier callSuffix ;

statement ::= valDecl
            | varDecl
            | assignment
            | callStmt
            | returnStmt
            | ifStmt
            | whenStmt
            | whileStmt
            | forStmt ;
```

Statements have no semicolon separator. Newlines are not statement
terminators.

Statement dispatch is based on the first token:

| First token | Route |
|-------------|-------|
| `val`, `var` | variable declaration |
| `return` | return statement |
| `if` | if statement |
| `when` | when statement |
| `while` | while statement |
| `for` | for statement |
| `identifier` followed by `(` | call statement |
| `identifier` otherwise | assignment |

The rule for `callStmt` describes supported calls. The dispatcher requires an
identifier followed by `(`. A standalone `pass<Int>(7)` takes the assignment
route and fails, even though explicit type arguments work in expressions.
The call parser delegates to the expression parser, so a call followed by
arithmetic such as `f() + 1` can parse as a statement and fail later during
TAC generation (G-14). Indirect calls such as `(f)()` and literal-starting
statements are rejected.

### 8.1 Assignment

```ebnf
assignment  ::= lvalue "=" expression ;
lvalue      ::= identifier | arrayAccess | fieldAccess ;
arrayAccess ::= identifier "[" expression "]" ;
fieldAccess ::= identifier "." identifier { "." identifier } ;
```

The assignment parser first parses the left side as an expression and then
requires it to be either `VariableExpressionASTNode` or
`ArrayElementAccessASTNode` or `FieldAccessChainExpressionASTNode`.

The semantic analyzer checks field assignment type compatibility. It rejects
assignment to a product field unless the final owner product type in the field
chain was declared with `mut`. The root variable may still be declared with
`val`; binding mutability controls rebinding, not field writes.

### 8.2 Return

```ebnf
returnStmt ::= "return" [ "Unit" | expression ] ;
```

`return Unit` is represented as `expression = null, explicit = true`. A bare
`return` immediately before `}` is also represented as explicit Unit. Bare
`return` at EOF is invalid.

`Unit` is not a keyword; this rule is a parser special case for an identifier
whose lexeme is `Unit`.

### 8.3 If

```ebnf
ifStmt ::= "if" "(" expression ")" block [ "else" block ] ;
```

`else if` is invalid because `else` must be followed by a block.

### 8.4 When

```ebnf
whenStmt   ::= whenExpr ;
whenExpr   ::= "when" "(" expression ")" "{"
               whenBranch { whenBranch }
               "}" ;
whenBranch ::= ( expression | "else" ) "->" block ;
```

Examples:

```bred
when (value) {
    Nothing -> { println("empty") }
    Just(payload) -> { println(intToString(payload)) }
}

when (status) {
    0 -> { println("ok") }
    else -> { println("error") }
}
```

At least one branch is required. Branch bodies are blocks; a bare expression or
call after `->` is invalid. `else` must be the last branch and may appear only
once.

For sum-typed subjects, bare variant names such as `Nothing` and `Just` are
validated against the subject sum type. A branch may also use a variant pattern
written with call syntax, for example `Just(payload)` or
`Success(code, message)`. Pattern names bind payload fields positionally as
immutable branch-local variables; the number of names must match the variant
payload field count. Pattern names must be unique and currently may not
redeclare another visible variable. A bare variant branch still matches the
variant while ignoring its payload. A sum `when` without `else` must cover every
variant exactly once.

For non-sum subjects, each branch condition is an expression whose semantic
type must equal the subject type.

### 8.5 While

```ebnf
whileStmt ::= "while" "(" expression ")" block ;
```

### 8.6 For

```ebnf
forStmt ::= "for" "(" identifier "in" expression "to" expression ")" block ;
```

The parser stores `for` as a desugared block:

```bred
{
    var i: Int = <initial>
    val $_right_borderi: Int = <final>
    while (i < $_right_borderi) {
        { <original body> }
        i = i + 1
    }
}
```

Both bounds are evaluated once, in declaration order. The right boundary is exclusive. For example, `for (i in 0 to size)` visits
indexes `0` through `size - 1`.

The internal right-border name is `$_right_border` plus the counter name; `$`
cannot occur in a source identifier. The original body remains a nested
`BlockAstNode`, so a declaration shadowing `i` cannot capture the increment.
The braces and `$` above describe internal AST structure, not extra source
syntax. TAC names come from resolved symbol IDs via `toTacName()`; conversion
to portable C storage names happens at the backend boundary. The increment is
marked `AssignmentOrigin.FOR_INCREMENT`, so flow checks can recognize returning
blocks while excluding only this synthetic step from unreachable-source errors.
Both the counter and boundary declarations have type `Int`.

## 9. Expressions

```ebnf
expression     ::= logicalOr ;
logicalOr      ::= logicalAnd { "||" logicalAnd } ;
logicalAnd     ::= equality { "&&" equality } ;
equality       ::= comparison { ( "==" | "!=" ) comparison } ;
comparison     ::= additive { ( "<" | ">" | "<=" | ">=" ) additive } ;
additive       ::= multiplicative { ( "+" | "-" ) multiplicative } ;
multiplicative ::= unary { ( "*" | "/" | "%" ) unary } ;
unary          ::= ( "-" | "!" ) unary | primary ;
primary        ::= intLiteral
                 | longLiteral
                 | doubleLiteral
                 | stringLiteral
                 | booleanLiteral
                 | whenExpr
                 | identifier [ genericCallSuffix | callSuffix | arrayAccessSuffix | fieldAccessSuffix ]
                 | arrayInitList
                 | "(" expression ")" ;

genericCallSuffix  ::= "<" typeSign { "," typeSign } ">"
                       "(" [ expression { "," expression } ] ")" ;
callSuffix        ::= "(" [ expression { "," expression } ] ")" ;
arrayAccessSuffix ::= "[" expression "]" ;
fieldAccessSuffix ::= "." identifier { "." identifier } ;
```

All binary operators are left-associative. Unary operators are
right-associative and bind tighter than multiplicative operators.

| Precedence | Operators |
|------------|-----------|
| 1 | `\|\|` |
| 2 | `&&` |
| 3 | `==`, `!=` |
| 4 | `<`, `>`, `<=`, `>=` |
| 5 | `+`, `-` |
| 6 | `*`, `/`, `%` |
| 7 | unary `-`, `!` |
| 8 | primary, calls, array access, field access |

Function call, explicit generic call, array access, and field access suffixes
attach only to identifier primaries. Explicit generic calls are used by generic
functions and by generic product/sum constructors, for example `id<Int>(1)` or
`Box<Int>(1)`. Array access may not be called directly: `arr[0](1)` is invalid.
Field access may not be applied to arbitrary expressions:
`makePerson().age`, `(person).age`, `people[0].age`, and `person.names[0]` are
not part of the current grammar. Indirect calls such as `(f)()` are not part of
the grammar.

Equality and inequality require the same operand type. Products compare
their fields, including nested values. For sums, the variant must match and
only that variant's payload participates. Two values of the same empty
product are equal. String equality uses the complete UTF-8 byte sequence.
Arrays compare by storage identity. See [operator rules](semantic_analysis_draft.md#72-binary-operators).

Function call arguments reject trailing commas. Array initialization lists
permit `[]` but reject `[1,]` and `[1,, 2]`.

`when` is accepted in expression position but currently has semantic type
`Unit`. TAC lowering supports statement form only. Even `return when (...)`
in a Unit function may pass analysis and fail at the TAC stage (G-98).

## 10. Known Restrictions

- No semicolon syntax.
- No top-level `var`.
- No top-level statements.
- No `else if` syntax.
- No general member/method access beyond identifier-rooted product field
  chains.
- No value-producing `when` expression lowering; the active `when` type is
  `Unit`.
- No indirect calls or first-class function syntax.
- No parser-level semantic validation of type names. Type syntax is accepted
  as `TypeRef`; unknown concrete names are rejected later by
  `ProgramTypeResolver`.
- No mutable static array declaration syntax.
- The C backend rejects `Unit` in product fields and sum payloads, including
  fields that become `Unit` during specialization. Functions may return `Unit`.
- Sum values are lowered as by-value tagged structs with flattened payload
  fields, not as union/pointer runtime values.
- Recursive by-value layouts are rejected. Assigning array references into
  nested array slots is also unsupported.



