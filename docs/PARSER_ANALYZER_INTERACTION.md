# Как parser и analyzer работают вместе

Подробные правила описаны в руководствах по [типам](type_system.md),
[семантике](semantic_analysis_draft.md) и [генерации TAC](ast_to_3ac_generation.md).

## Порядок фаз

Root API сначала разбирает пользовательский файл и `stdlib.bred`, затем
объединяет их AST (stdlib впереди). `TACCompilerImpl.compile(String)` и TAC CLI
принимают только переданный исходник без неявного stdlib; extern-сигнатуры есть
в контексте обоих путей.

```text
R0 = parsed/merged ProgramRoot with TypeRef
C0 = collect(R0)
R1 = resolve(R0, C0)
C1 = collect(R1)
R2 = instantiate(R1, C1)
C2 = collect(R2)
R3 = resolve(R2, C2)
F  = analyzeWithResult(R3, C2)
IR = lower(R3, C2, F.expressionTypes, F.resolvedSymbols, F.resolvedCalls)
```

После последнего resolve нет нового collector. C2 собран по результату
специализации R2 и уже содержит объявления конкретных типов и их metadata.
Resolver разрешает типы узлов через C2; analyzer и lowering используют этот
же контекст. Нельзя подставить вместо R3 его равную копию: таблицы фактов
сравнивают ключи по идентичности экземпляров AST.

При переходе от R1 к R2 [специализатор](../parser/src/main/kotlin/org/nnezh/bred/codegenerator/TemplateInstantiator.kt)
сначала регистрирует типы параметров и результатов всех обычных функций.
Затем он обрабатывает тела. Поэтому `Take(2)` может использовать конструктор
из возвращаемого типа `get(): Pick<Int>`, даже если `get` объявлена ниже.
При совпадении имён [сначала проверяется сигнатура функции](semantic_analysis_draft.md#62-calls).
Глобальные объявления видны в обычных и сгенерированных функциях.
Параметры и локальные объявления могут их перекрывать.

Обычный analyzer test helper без специализации использует сокращённый путь:
parse → collect → resolve → collect → analyze. Его helper
`analyzeAfterTemplateInstantiation` повторяет полный путь выше.

Источники: [root compiler](../src/main/kotlin/org/nnezh/BredCompilationFactory.kt),
[TAC compiler](../tac/src/main/kotlin/org/nnezh/compiler/TACCompiler.kt),
[resolver](../parser/src/main/kotlin/org/nnezh/bred/context/ProgramTypeResolver.kt),
[test support](../analyzer/src/test/kotlin/org/nnezh/SemanticAnalyzerTestSupport.kt).

## Что передаётся между стадиями

| Стадия | Результат и ответственность |
|---|---|
| Parser | Синтаксические AST/TypeRef, позиции доступных токенов, нормализация for и synthetic return |
| Resolver/context | Контекстные TypeSign, metadata продуктов, сумм и конструкторов |
| TemplateInstantiator | Конкретные generic-типы/функции и instance-методы; уникальность генерируемых имён |
| Analyzer | Диагностика, expressionTypes, resolvedSymbols, resolvedCalls, resolvedVariants |
| TAC | Имена хранения из toTacName, выбранные виды вызова и типы результатов, явные глобальные константы |
| C backend | CVariableNames, отображение функций, structs и вызовы runtime |

`resolvedCalls` содержит сигнатуру и FUNCTION/PRODUCT_CONSTRUCTOR/SUM_CONSTRUCTOR.
Наличие destination не определяет вид вызова. Параметр с именем варианта суммы
остаётся параметром; функция с именем конструктора остаётся функцией, если
анализатор выбрал её сигнатуру.

`resolvedVariants` содержит вариант, выбранный по типу subject для каждого
паттерна варианта в when. Символы его привязок лежат в `resolvedSymbols`.
Сейчас эту таблицу читает только новый frontend, старый TAC её не использует.

Правила операторов общие: `OperatorTypeRules` вызывается специализатором и
через `TypeValidator` анализатором. Сравнение в generic-аргументе имеет Boolean,
а не тип левого операнда.

## For и возвраты

Parser помещает исходное тело for во вложенный блок, затем добавляет присваивание
с `AssignmentOrigin.FOR_INCREMENT`. Служебная граница использует недоступный
в исходном идентификаторе знак `$`. Clone/resolve/instantiate сохраняют origin.

Flow-анализ распознаёт возвращающие блоки и обе возвращающие ветви if/else.
Только synthetic return и помеченный инкремент исключаются из проверки
недостижимых исходных инструкций. Возврат только внутри цикла не доказывает
возврат всей non-Unit функции.

## Сохраняющиеся ограничения

- Отдельного неизменяемого объекта проверенной программы пока нет (G-99).
- Оркестрация фаз повторяется в root API, TAC API и test helpers (G-88).
- Root/TAC API не доставляют warnings успешного анализа вызывающему коду (G-103).
- Образцы when ещё распознаются повторно при lowering (G-101).
- Выражение `when` с результатом `Unit` отклоняется только на стадии TAC (G-98).
- Обычные перегрузки блокируются коллизией имени в специализаторе (G-87).
  Явный вид цели вызова не решает эту задачу.
- Main проверяется в C backend, а не в semantic analysis.

[Полная очередь](TODO.md) · [Примеры работы с API](AST_TAC_TODO.md#как-воспроизводить).
