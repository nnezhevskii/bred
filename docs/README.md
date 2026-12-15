# Документация Bred

Для первого запуска откройте [README](../README.md#build-and-test).
Там же есть [пример программы](../README.md#a-small-program),
[настройка MSVC](../README.md#msvc-setup) и
[результаты запуска восьми примеров](../README.md#examples).

## Руководства

| Документ | Назначение |
|---|---|
| [Корневой README](../README.md) | Установка, CLI, root API, примеры и тесты |
| [Грамматика](grammar.md) | Принимаемый синтаксис и ограничения parser |
| [Типы и pipeline](type_system.md) | TypeRef/TypeSign, контексты, специализация, представление данных |
| [Семантический анализ](semantic_analysis_draft.md) | API, диагностика и [доступность функций runtime](semantic_analysis_draft.md#12-standard-library-and-extern-functions) |
| [Взаимодействие parser/analyzer](PARSER_ANALYZER_INTERACTION.md) | Порядок фаз, принадлежность AST и фактов |
| [AST → TAC](ast_to_3ac_generation.md) | Разрешённые привязки и вызовы, инструкции и lowering |
| [TAC → C](3ac_to_c_generation.md) | C-имена, layout, runtime, проверяемые ограничения |

## Задачи и предложения

[TODO](TODO.md) содержит открытые задачи, их приоритеты и критерии проверки.
[Карточки AST и TAC](AST_TAC_TODO.md) содержат воспроизводимые примеры для
открытых задач, включая передачу копии дерева и изменение контекста после анализа.

| Область | Что проверить |
|---|---|
| Выбор функций | G-87 и G-72. Обычные перегрузки и несколько подходящих конструкторов остаются разными случаями. |
| Стандартная библиотека | G-62 и G-90. Сверить объявленные функции с `runtime.c` и проверить форматирование больших `Double`. |
| Диагностика | G-98, G-61 и G-111. Уточнить стадию отказа для `return when`, вычислений в глобальных инициализаторах и хранения `Unit`. |
| Массивы | G-91. Согласовать представление вложенных массивов в параметрах и локальных объявлениях. |
| API компилятора | G-99, G-101–104 и G-88. Сохранить соответствие дерева, контекста и результатов анализа при объединении общих фаз. |

[Предложения по развитию языка](LANGUAGE_FEATURE_IDEAS.md),
[эскиз строк](stringproposal.txt) и [эскиз сумм](typesum_proposal)
описывают идеи. Синтаксис текущей версии приведён в [грамматике](grammar.md).

## Проверка сборки

Из корня проекта в PowerShell с JDK 25 можно проверить одну
[последовательность TAC](../tac/src/test/kotlin/org/nnezh/lltag/TACInstructionSequenceTest.kt)
для [isPositive.bred](../tac/src/test/resources/isPositive.bred), затем запустить все модули.

```powershell
.\gradlew.bat :tac:test --tests '*TACInstructionSequenceTest.isPositive'
.\gradlew.bat test --continue --rerun-tasks
```

15 декабря 2026 на `9fec7cd` полный прогон с MSVC и локальным кэшем Gradle
(`--offline`) дал **651 из 651**. Ошибок и пропусков нет.

| Набор | Тестов |
|---|---:|
| Lexer | 48 |
| Parser | 125 |
| Analyzer | 186 |
| TAC | 151 |
| C backend | 46 |
| Корневой проект | 95 |

[Корневой Gradle-проект](../build.gradle.kts) включает только тесты из
`src/test/kotlin/org/nnezh/root`. У модулей отдельные отчёты.
Без MSVC нативные тесты пропускаются. Число пропусков видно в
`build/test-results/test/TEST-*.xml` каждого проекта.

- [Массивы](../src/test/kotlin/org/nnezh/root/ArrayExecutionTest.kt) — общее хранилище, пустые массивы и передача ссылок.
- [Продукты и суммы](../src/test/kotlin/org/nnezh/root/ProductFieldExecutionTest.kt) — вложенные значения и пустые структуры.
- [Сравнения](../src/test/kotlin/org/nnezh/root/EqualityExecutionTest.kt) — выбор функции или конструктора, порядок аргументов и побочные эффекты.
- [Обработка TAC](../c-backend/src/test/kotlin/org/nnezh/compiler/StructEqualityTest.kt) — диагностика ошибок в описаниях структур и тегах вариантов.
- [Сборка](../src/test/kotlin/org/nnezh/root/BuildSafetyTest.kt) и [CLI](../src/test/kotlin/org/nnezh/root/CliExecutionTest.kt) — сохранность файлов и коды завершения.

## Совместимость

| Граница | Контракт |
|---|---|
| Lexer → AST | `Token.Literal.IntLiteral.value` имеет тип `Long`. В AST попадает проверенное 32-битное значение. |
| Анализ → TAC | Передавайте `expressionTypes`, `resolvedSymbols` и `resolvedCalls` от одного финального AST и соответствующий контекст. Для имён в TAC используйте `toTacName()`. |
| Вызовы TAC | У `Operand.FunctionCall` по умолчанию вид `FUNCTION`. Конструкторы требуют явного `PRODUCT_CONSTRUCTOR` или `SUM_CONSTRUCTOR`. |
| Имена в C | `bred_fn_<n>` — внутренние имена пользовательских функций. Имена extern сохраняются. Для полей вариантов с подчёркиваниями действует [кодирование имён](ast_to_3ac_generation.md#52-sum-types). |
| CLI | Промежуточный C-файл по умолчанию удаляется. Третий аргумент `true` сохраняет его. Фактический путь выводится в журнале сборки. |

## Работа в репозитории

[Правила проекта](../skills/project_rules.md) ·
[ведение документации](../skills/grammar_documentation_todo_maintenance.md) ·
[тесты](../skills/test_case_generation.md) ·
[ревью](../skills/review_and_change_analysis.md)

Старые аудиты, планы Phoenix и промежуточные ревью доступны в истории Git.
Например, `git show 9fec7cd:docs/DIFF_REVIEW_2026-12-15_FINAL.md` открывает
итоговое ревью, а `git ls-tree -r --name-only 9fec7cd -- docs` показывает
список документов до очистки.
