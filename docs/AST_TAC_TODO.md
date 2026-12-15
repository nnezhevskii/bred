# Открытые задачи на границе AST, анализа и TAC

Здесь собраны примеры и критерии приёмки для восьми задач из [общей очереди](TODO.md).
[Порядок фаз](PARSER_ANALYZER_INTERACTION.md) объясняет, какое дерево и какой контекст
нужно передать в анализатор и генератор TAC.

## Сценарии

- Диагностика до генерации TAC — [G-98, возврат when](#g-98) и [G-61, глобальный инициализатор](#g-61).
- Согласованность данных — [G-99, копия дерева](#g-99) и [G-102, потеря метаданных](#g-102).
- Передача результатов анализа — [G-101, образцы when](#g-101) и [G-103, предупреждения](#g-103).
- Поддержка компилятора — [G-88, общий порядок фаз](#g-88) и [G-104, позиции в исходнике](#g-104).

## Как воспроизводить

Bred-примеры передаются строкой в существующий `TACCompilerImpl.compile`. Он выполняет подготовку, анализ и lowering без неявного подключения stdlib. Печать TAC не проверяет сборку C. Для просмотра инструкций достаточно такого Kotlin-кода с подставленным Bred-фрагментом:

```kotlin
import org.nnezh.org.nnezh.compiler.TACCompilerImpl
import org.nnezh.org.nnezh.ICGenerator.PrettyPrinter

val source = """
    type Flag = Off | On
    fun f(Off: Int): Int { return Off }
""".trimIndent()

val instructions = TACCompilerImpl().compile(source)
println(PrettyPrinter().format(instructions).joinToString("\n"))
```

Для G-99 и G-102 нужно остановиться после анализа. Следующий помощник использует существующие API и возвращает дерево, контекст и факты того же pipeline. Его можно поместить в будущий тест со стандартными зависимостями модуля tac.

```kotlin
import arrow.core.getOrElse
import org.nnezh.SemanticAnalyzer
import org.nnezh.SemanticAnalysisResult
import org.nnezh.bred.ast.AbstractSyntaxTreeBuilder
import org.nnezh.bred.ast.ProgramRoot
import org.nnezh.bred.ast.cloneSubtree
import org.nnezh.bred.codegenerator.TemplateInstantiator
import org.nnezh.bred.context.ProgramContextCollector
import org.nnezh.bred.context.ProgramGlobalContext
import org.nnezh.bred.context.ProgramTypeResolver
import org.nnezh.lexer.Lexer
import org.nnezh.org.nnezh.ICGenerator.LLTACGenerator

fun prepareExample(source: String):
    Triple<ProgramRoot, ProgramGlobalContext, SemanticAnalysisResult> {
    val tokens = Lexer(source).tokenize()
        .getOrElse { error("Lexer: $it") }
    val parsed = AbstractSyntaxTreeBuilder().build(tokens)
        .getOrElse { error("Parser: $it") } as ProgramRoot
    val initialContext = ProgramContextCollector().collect(parsed)
    val resolved = ProgramTypeResolver(initialContext).resolve(parsed)
        .getOrElse { error("Resolution: $it") }
    val context = ProgramContextCollector().collect(resolved)
    val instantiated = TemplateInstantiator(context).instantiate(resolved)
        .getOrElse { error("Instantiation: $it") }
    val finalContext = ProgramContextCollector().collect(instantiated)
    val finalRoot = ProgramTypeResolver(finalContext).resolve(instantiated)
        .getOrElse { error("Final resolution: $it") }
    val analysis = SemanticAnalyzer(finalContext).analyzeWithResult(finalRoot)
        .getOrElse { error("Semantic analysis: $it") }
    return Triple(finalRoot, finalContext, analysis)
}
```

<a id="g-98"></a>

## G-98 · P2 · Согласовать допуск Unit-when в позиции выражения

**Основание.** Воспроизведённый поздний отказ. Связан с G-71.

**Пример.**

```bred
fun f(n: Int): Unit {
    return when (n) {
        0 -> { println("zero") }
        else -> { println("other") }
    }
}
```

**Что происходит.** Analyzer принимает Unit-результат. Lowering бросает when expression TAC lowering is not supported yet. Руководства явно описывают этот поздний отказ; изменение поведения остаётся открытым.

**Критерий готовности.** Выбрать и закрепить поведение: поддержать эффектный when с пустым возвратом либо дать предметную диагностику позиции до генерации инструкций. Statement-when должен продолжить работать. Это самостоятельная задача относительно when со значением Int.

**Граница ответственности.** analyzer или проверка готовности → tac.

[When-анализ](../analyzer/src/main/java/org/nnezh/SemanticAnalyzer.kt) · [When lowering](../tac/src/main/kotlin/org/nnezh/ICGenerator/LLTACExpressionSubgenerator.kt)

<a id="g-61"></a>

## G-61 · P2 · Проверять допустимую форму глобального initializer до emission

**Основание.** Воспроизведённый поздний отказ, уточнение существующей G-61.

**Пример.**

```bred
val nums: Int[1] = [1 + 2]
fun f(): Int { return nums[0] }
```

**Что происходит сейчас.** Литералы и unary -/! поддержаны; прежний пример [-1] проходит и закреплён регрессией. Выражение [1 + 2] типизируется, но остаётся неподдержанным глобальным вычислением и отклоняется lowering. Осталась ранняя диагностика либо расширение константных операций.

**Критерий готовности.** Либо поддержать выбранные константные операции, либо диагностировать ограничение до emission. Сохранить проверки [-1], [1] и добавить/сохранить [1 + 2] и инициализатор с вызовом: каждое выражение должно получить явно предусмотренное поведение.

**Граница ответственности.** анализ initializer → tac.

[Преобразование глобальных значений](../tac/src/main/kotlin/org/nnezh/ICGenerator/LLTACGenerator.kt)

<a id="g-99"></a>

## G-99 · P2 · Связать финальный AST, context и analysis одной версией программы

**Основание.** Воспроизведённая незащищённость прямого API. Штатный pipeline использует согласованное дерево.

**Пример.**

```kotlin
val (root, context, analysis) = prepareExample(
    "fun f(x: Int): Int { return x + 1 }"
)
val copied = cloneSubtree(root)
check(copied == root)
check(copied !== root)
LLTACGenerator(
    typeTable = analysis.expressionTypes,
    resolvedSymbols = analysis.resolvedSymbols,
    resolvedCalls = analysis.resolvedCalls,
    globalContext = context
).build(copied)
```

**Что происходит.** Прямой вызов проверен 13.12.2026. Исходное дерево даёт `GET_PARAM`, `ASSIGN`, `ADD_i32` и `RET`. Копия равна исходнику по `==`, но её узлов нет в старых identity-таблицах. В `LLTACGenerator.visit` обращение `resolvedSymbols[it]!!` для параметра x бросает `NullPointerException` ещё до генерации инструкции сложения.

**Критерий готовности.** Передавать проверенную программу единым результатом подготовки, обозначить владение и запретить незаметную замену её частей. Копирование после анализа должно инвалидировать факты либо требовать повторного анализа. Контроль — исходное дерево работает, копия со старой analysis получает предметную ошибку принадлежности.

**Граница ответственности.** оркестратор, analyzer → tac.

[Вход lowering](../tac/src/main/kotlin/org/nnezh/ICGenerator/LLTACGenerator.kt) · [Клонировщик](../parser/src/main/kotlin/org/nnezh/bred/ast/AstCloner.kt)

<a id="g-101"></a>

## G-101 · P2 · Передавать проверенные образцы when вместо повторного распознавания

**Основание.** Архитектурная задача по чтению кода. Пример ниже сейчас работает и служит проверкой сохранения поведения.

**Пример.**

```bred
type S = A(n: Int) | B
fun f(s: S) {
    when (s) {
        A(n) -> { println(intToString(n)) }
        B -> { println("B") }
    }
}
```

**Что происходит.** Analyzer выбирает вариант и проверяет payload, затем lowering снова интерпретирует FunctionCall/Variable как образец и связывает поля по именам.

**Критерий готовности.** Сохранить выбранный вариант и привязки в фактах анализа. Lowering использует их для тега, LOAD_FIELD и переходов. В результате этого примера отсутствует исполняемый CALL A; отрицательные проверки арности и повторного имени остаются в analyzer.

**Граница ответственности.** analyzer → tac.

[sumBranchPattern в analyzer](../analyzer/src/main/java/org/nnezh/SemanticAnalyzer.kt) · [sumBranchPattern в lowering](../tac/src/main/kotlin/org/nnezh/ICGenerator/LLTACGenerator.kt)

<a id="g-102"></a>

## G-102 · P2 · Обнаруживать несогласованные metadata до построения IR

**Основание.** Потеря метаданных воспроизведена с изменённым контекстом через прямой API.

**Пример.**

```kotlin
val (root, context, analysis) = prepareExample(
    "type S = A | B fun f(s: S) {}"
)
context.sumTypes.clear() // Имитация устаревшего контекста
LLTACGenerator(
    typeTable = analysis.expressionTypes,
    resolvedSymbols = analysis.resolvedSymbols,
    resolvedCalls = analysis.resolvedCalls,
    globalContext = context
).build(root)
```

**Проверено 13.12.2026.** До изменения контекста TAC содержит `STRUCT_DEF S`, поле `tag` и обе инструкции `SUM_VARIANT`. После очистки `sumTypes` остаются только `func f`, `GET_PARAM param_s_19:S` и `RET Unit`. Генератор не сообщает, что тип S лишился определения. Здесь контекст намеренно изменён после анализа. Штатный pipeline его так не меняет.

**Критерий готовности.** Перед lowering проверять согласованность конкретных объявлений и их metadata, закрыть произвольную мутацию контекста проверенной программы. Диагностика называет отсутствующий тип. Явно различать оставшееся compile-time объявление и потерянное определение исполняемого типа.

**Граница ответственности.** проверка готовности программы, tac.

[Пропуски metadata](../tac/src/main/kotlin/org/nnezh/ICGenerator/LLTACGenerator.kt) · [Изменяемый context](../parser/src/main/kotlin/org/nnezh/bred/context/ProgramGlobalContext.kt)

<a id="g-103"></a>

## G-103 · P2 · Доставлять предупреждения analysis до вызывающего API

**Основание.** Наблюдаемое отсутствие канала по чтению двух API. Пример ниже — сценарий приёмочной проверки.

**Пример.**

```bred
fun f(x: Int) {
    if (true) { val x: Int = 1 }
}
```

**Что происходит.** Analyzer умеет выдать VARIABLE_OVERSHADOW. В примере получено одно предупреждение. Root compiler и TACCompiler используют `expressionTypes`, `resolvedSymbols`, `resolvedCalls` и возвращают успешный результат без предупреждений анализа. Вызывающий код не получает полный диагностический результат.

**Критерий готовности.** Определить канал warnings в структурированном результате компиляции и в CLI. Для примера успешная компиляция сохраняется, предупреждение о внутреннем x доступно клиенту. Старый API при необходимости остаётся адаптером. Проверить, что warning не теряется и не дублируется между фазами.

**Граница ответственности.** analyzer → оркестраторы и CLI.

[Корневой API](../src/main/kotlin/org/nnezh/BredCompilationFactory.kt) · [TAC API](../tac/src/main/kotlin/org/nnezh/compiler/TACCompiler.kt)

<a id="g-88"></a>

## G-88 · P3 · Объединить повторяющийся порядок подготовки AST

**Основание.** Архитектурная задача, существующая G-88.

**Пример.**

```bred
fun id<T>(x: T): T { return x }
fun f(): Int { return id(7) }
```

**Что происходит.** Root compiler, TACCompiler и тестовый помощник независимо повторяют сбор контекста, resolve, instantiate и окончательный анализ. Пример — положительный контроль при выделении общего прохода.

**Критерий готовности.** Выделить подготовку собранного ProgramRoot до единого проверенного результата. Проверить эту программу через TACCompiler и root API со stdlib, а также одинаковую стадию диагностики неизвестного типа. Различия загрузки файлов, stdlib и публичных форм ошибок сохранить явно.

**Граница ответственности.** оркестрация frontend.

[Root](../src/main/kotlin/org/nnezh/BredCompilationFactory.kt) · [TAC](../tac/src/main/kotlin/org/nnezh/compiler/TACCompiler.kt) · [TestSupport](../analyzer/src/test/kotlin/org/nnezh/SemanticAnalyzerTestSupport.kt)

<a id="g-104"></a>

## G-104 · P3 · Сохранять позиции и происхождение узлов до диагностики lowering

**Основание.** Архитектурная задача по модели AST. Поздний отказ у примера воспроизведён.

**Пример.**

```bred
val nums: Int[1] = [1 + 2]
fun f(): Int { return nums[0] }
```

**Что происходит сейчас.** Пример с -1 уже работает; неподдержанное вычисление 1 + 2 получает диагностику lowering. Есть позиции параметров и AssignmentOrigin.FOR_INCREMENT, но нет общего source span и ссылки синтетического узла на исходный for. Особенно трудно указать исходное объявление после преобразования и специализации.

**Критерий готовности.** Начать со span глобального initializer и источника синтетической границы for. Диагностика примера указывает файл и диапазон 1 + 2. Сообщение о проблеме синтетического узла ведёт к исходному for. Сохранять происхождение при clone/resolve/instantiate.

**Граница ответственности.** parser → преобразования AST → tac diagnostics.

[AST](../parser/src/main/kotlin/org/nnezh/bred/ast/ASTNode.kt) · [Lowering diagnostics](../tac/src/main/kotlin/org/nnezh/ICGenerator/LLTACGenerationException.kt)
