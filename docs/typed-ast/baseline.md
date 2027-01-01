# B001 · Исходная сборка Bred

Измерение 31 декабря 2026 г. до изменения кода. HEAD совпадает с базой
`8c903bbd022995ac28a3141c5307daee304a5634`. [Спецификация 2.2](../Bred-Typed-AST-v2.md),
§§ 12–14, этап 0. Здесь проверены существующие фасады. Свойства TypedProgram
из V01 этим измерением не проверяются.

Windows 11 10.0 amd64, Azul JDK 25.0.3+9-LTS (launcher и daemon), Gradle 9.2.1,
Visual Studio 18 Community с MSVC. Из корня на PowerShell:

~~~powershell
$env:JAVA_HOME = 'C:\Users\Nikita\.jdks\azul-25.0.3'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
git rev-parse HEAD
.\gradlew.bat --version
.\gradlew.bat projects
.\gradlew.bat :test --tests "*BredCompilationFactoryTest" --rerun-tasks
.\gradlew.bat :tac:test --tests "*TACInstructionSequenceTest*" --rerun-tasks
.\gradlew.bat test --continue --rerun-tasks
.\gradlew.bat :tac:dependencies --configuration compileClasspath
.\gradlew.bat build --continue --rerun-tasks
~~~

Первый вызов `--version` в песочнице завершился с кодом 1 до старта сборки.
Wrapper не смог открыть `gradle-9.2.1-bin.zip.lck` в пользовательском кэше.
С доступом к кэшу все команды завершились с кодом 0. Падений тестов
для отдельного перезапуска нет.

## Отчёты

Корень `bred` и все шесть подпроектов из `projects` представлены в обоих
полных запусках. Для каждого проекта сверены свежие
`build/test-results/test/TEST-*.xml` с задачей Gradle и числом элементов
`testcase`. HTML лежит в `build/reports/tests/test/index.html` каждого
проекта с тестами. Следующий запуск перезаписывает эти отчёты.

| Задача | Статус в обоих запусках | XML за запуск | test, прошло / всего | build, прошло / всего |
|---|---|---:|---:|---:|
| :test | выполнена | 9 | 105/105 | 105/105 |
| :analyzer:test | выполнена | 5 | 186/186 | 186/186 |
| :c-backend:test | выполнена | 2 | 46/46 | 46/46 |
| :common:test | NO-SOURCE, нет src/test | 0 | — | — |
| :lexer:test | выполнена | 2 | 48/48 | 48/48 |
| :parser:test | выполнена | 5 | 135/135 | 135/135 |
| :tac:test | выполнена | 4 | 151/151 | 151/151 |
| **За запуск** | **BUILD SUCCESSFUL** | **27** | **671/671** | **671/671** |

Исходные интервалы (UTC+01:00) — `test` 17:13:09–17:14:52, `build` 17:14:52–17:16:35.
В каждом модуле с XML ноль failures, errors и skipped. Корневой фильтр
ограничен `src/test/kotlin/org/nnezh/root`. Отдельные прогоны ниже
не прибавляются к итогам.

## Контрольные наблюдения

- `org.nnezh.lltag.TACInstructionSequenceTest` прошёл 83/83.
  В `global static array emits global declaration and can be read`
  вызов `TACCompilerImpl().compile` даёт глобальный массив [1, 2],
  загрузку по индексу 0 и присваивание first. Соседний тест
  `global static array without initializer emits global declaration`
  проверяет объявление без инициализатора.
- `org.nnezh.root.BredCompilationFactoryTest` прошёл 29/29.
  В `deployment health radar example emits sum payload extraction c code`
  фабрика `BredToCCompilerFactory` генерирует C со структурами Health и Alert.
  В `bred compiler returns readable semantic errors on the left`
  неверный тип инициализатора даёт TYPE_CHECKER_INCOMPATIBLE_TYPES.
- В полном прогоне `org.nnezh.root.ArrayExecutionTest`,
  `equality of empty arrays uses storage identity`, проверяет запуск
  программы через MSVC и CExecutableBuilder. Вывод — строки 1, 2, 3,
  код выхода 0.

## B005 · Расхождения с целевым поведением

База B001 — `8c903bb`, измерения после B004 — `d1dc8ece3ccc8ecb4b84126f93edc9314b0813b7`.
Между ними рабочий код не менялся. Ниже сопоставлены наблюдения на HEAD
и требования [§10 редакции 2.2](../Bred-Typed-AST-v2.md#10-изменения-поведения-и-совместимость).
Дефекты приведены для воспроизведения. Прохождение старых тестов не означает
выполнение V11 и V17 новой модели.

Запускать из корня в окружении B001. Для отдельных измерений использован
временный JUnit-тест в пакете `org.nnezh.root`. По умолчанию записать пример
в UTF-8-файл и вызвать `BredToCCompilerFactory().create().compile(path)`.
К объявлениям без точки входа добавить `fun main() {}`, инструкции поместить
в `fun main() { … }`. «Получен C» означает Right со строками C.
Автономный вход — `TACCompilerImpl().compile(source)` без stdlib.
F обозначает проверку исходника, M — проверку модели, L — генерацию LLTAC,
N — запуск через MSVC по образцу `NativeProgramTestSupport.assertOutput`.
Ссылки на методы ведут к существующим проверкам соответствующей части примера.

### S1 · Имена типов

`type Int(x: Int)` уже падает при регистрации типа с `Compilation failed: Primitive type 'Int' cannot be redeclared as user type`.
По отдельности `fun id<Int>(x: Int): Int { return x }` и
`typeclass C<Int> { fun f(x: Int): Int }` проходят до C.
Цель F — `TYPE_RESOLUTION / RESERVED_TYPE_NAME` для Int, Long, Double,
Boolean, String, Unit и Array на месте имени типа или параметра типа.
Обычные имена переменных не затрагивать. Контроль с другим регистром
`type int(x: Int)` и вариант typeclass с T вместо Int дают C.
Подстановку проверяет [programAReusesTheIntSpecialization][id].

### S2 · Порядок чисел

В `val b: Boolean = 1 < 2.0` заменить оператор по очереди на `<`, `<=`,
`>`, `>=`, затем повторить с `1.0` и `2`. Все восемь проходят до C.
Требуется отказ F для разных числовых типов в обоих порядках. С `1` и `2`
все четыре дают C. Смешанные `==` и `+` (для суммы объявить b как Int)
уже дают `TYPE_CHECKER_INCOMPATIBLE_TYPES` в анализаторе в обоих порядках.
См. [mixed int and double arithmetic is rejected without promotion][mixed].

### S3 · Логика и эффекты (V11)

~~~bred
fun hit(): Boolean { printInt(9) return true }
fun show(x: Boolean) { if (x) { printInt(1) } else { printInt(0) } }
fun main() {
    show(false && hit()) show(true && hit())
    show(true || hit()) show(false || hit())
    show(false && (true || hit()))
}
~~~

N, код 0. Строки вывода, сгруппированные по вызовам show,
`9 0 | 9 1 | 9 1 | 9 1 | 9 0`. L вычисляет обе стороны. Требуются
переходы с пропуском правой части и вывод `0 | 9 1 | 1 | 9 1 | 0`.
Число вызовов hit для первых четырёх — 0, 1, 0, 1. Второй и четвёртый
уже верны. В `val b: Boolean = false && 1` анализатор по-прежнему должен
отказать и уже даёт `TYPE_CHECKER_INCOMPATIBLE_TYPES`.
См. [logical operators require boolean operands][bool].

Четыре старых снимка TACInstructionSequenceTest требуют точных инструкций
[arrayBubble][bubble] (OR), [whileGuardedAccum][guard] (AND),
[binarySearch][search] (OR), [complexShock][shock] (AND и OR).
При переходе на короткое замыкание сверить последовательности и эффекты отдельно.

### S4 · Выбор цели вызова

`fun readInt(x: Int): Int { return x } fun main() { readInt(7) readInt() }`
даёт автономно два CALL readInt с арностями 1 и 0. Уже в L потеряно
различие целей. В C получены `bred_fn_3(var8)` и `bred_fn_3()` при одном
параметре определения. Этот C не запускался. По L03 внешняя цель сохраняет
readInt, пользовательская получает свободное внутреннее имя, совпадение
имён при разных ключах допустимо. Без пользовательской функции
`fun main() { printInt(readInt()) }` даёт внешний `readInt()` в C.
См. [readInt terminates at EOF][eof] и [extern function signatures are resolved from context registry][extern].

### S5 · Диагностика

`val x: Int = 1 if (true) { val x: Int = 2 }` даёт C без предупреждения
в результате фасада, хотя анализатор распознаёт `VARIABLE_OVERSHADOW`
([shadowing outer variable is reported as warning][shadow]).
Без вложенного объявления также получен C. Для `val x: Int = missing`
получена строка `UNKNOWN_VARIABLE` в Left, автономный путь при ошибке
анализа бросает исключение ([reportsUnknownVariable][unknown],
[unknownVariableReturnsDiagnosticWithoutC][left]).
Цель F — сохранить стадию, код, сообщение, происхождение и порядок всех
ошибок и предупреждений, в том числе предупреждений при отказе.
При Failure и InternalError не запускать L.

### S6 · Цикл по значению

`type A(x: A)` проходит L, CTranspile сообщает `Cyclic by-value layout: A -> A`.
Цель F после специализации — `TYPE_RESOLUTION / CYCLIC_VALUE_LAYOUT`.
`type A(x: Int)` даёт C. См. [recursive by-value layouts report their cycle before native compilation][cycle].
Сохранить ранний отказ для [recursive type specialization returns a diagnostic before TAC][rec].

### S7 · Хранение Unit (V17)

`fun effect() {} fun main() { val u: Unit = effect() }` и вариант с `var`
проходят анализ. Автономно оба падают в `LLTACGenerator.visit:257`
с NullPointerException, корневой фасад выдаёт `TAC generation failed: java.lang.NullPointerException`.
`type A(x: Unit)` отклоняет только CTranspile (`Unit cannot be stored in by-value field A.x`).
По отдельности `fun take(x: Unit) {}` и локальный `val a: Unit[0] = []` дают C.
Цель — разрешить в F и M, вернуть в L соответственно `UNIT_STORAGE`,
`UNIT_FIELD`, `UNIT_PARAMETER`, `UNIT_ARRAY` на соответствующем объявлении.
Контроль — отдельный `effect()` вместо объявления даёт C, как и пустой
массив Int. См. [Unit fields fail before native compilation even without equality][field]
и [Unit return performs its call once][unit].

### S8 · Вход UTF-16

Передать напрямую из Kotlin, минуя файловую перекодировку:

~~~kotlin
for (s in listOf("\uD800", "\uDC00", "\uD83D\uDE00\u0000")) {
    TACCompilerImpl().compile("fun main() { val s: String = \"$s\" }")
}
~~~

Все три дошли до LLTAC (по три элемента). Для первых двух требуется
`LEXER / UNPAIRED_SURROGATE` на одной кодовой единице до токенизации
всего входа, включая комментарии и stdlib. M также проверяет декодированную
строку. Пара с NUL должна сохраниться. См. [local and global UTF-8 strings preserve bytes including embedded NUL][nul].

### S9 · Позиция шага for

В точности одна строка `fun main() { for (i in 0 to 1) { i = 2147483647 } }`.
N завершился с кодом 1 и `Integer overflow at 1:26` (to).
По D03 шаг получает синтетический диапазон всего for, для checked_add_i32
нужна позиция `1:14` при том же отказе. Обычный плюс сохраняет координату
оператора — [overflow in addition reports the operator position and exits with failure][overflow]
проверяет 2:25. Успешный цикл проверяет [shadowing loop counter terminates and preserves iteration count][loop]. Контроль `val b: Int = 1 + 2` даёт C с checked_add_i32.

### S10 · Глобальные значения (V17)

Для `val n: Int = 1 + 2` L сообщает `unsupported global Int initializer expression`,
для `val n: Int = -(-2147483648)` и `val a: Int[1] = [-(-2147483648)]` —
`Int overflow in global initializer`. Стадия сохраняется. Требуются
`GLOBAL_INITIALIZER` на ADD и `GLOBAL_INITIALIZER_OVERFLOW` на внешнем NEGATE
соответственно. `val n: Int = -2147483648` даёт C.
См. [global static array emits global declaration and can be read][global].

Для `val n: Int = x val x: Int = 1` F сообщает UNKNOWN_VARIABLE.
При обратном порядке L отвергает чтение x, как и внешний вызов
в `val n: Int = readInt()`. Для `val n: Int = f() fun f(): Int { return 1 }`
и `val n: Unit = printInt(1)` F сообщает FUNCTION_NOT_FOUND.
Сохранить эту видимость по M03 — доступны предыдущие глобалы и extern,
обычные функции, включая библиотечные, пока недоступны.

### S11 · Повторы и коллизии

Запускать независимо, с пустым main. Цель F — выявить повторы до перезаписи.

| Вход | На HEAD | Требуется |
|---|---|---|
| `type A() type A(x: Int)` | CTranspile, Duplicate C struct definition: A | REDEFINE_TYPE |
| `fun f<T>() {} fun f<U>() {}` | Получен C | REDEFINE_FUNCTION |
| `type Box<T>(x: T) type Box_Int(y: Int) fun use(b: Box<Int>) {}` | CTranspile, Duplicate C struct definition: Box_Int | SPECIALIZATION_NAME_COLLISION при специализации |
| Добавить к ExternalFunctionSpecs.specs ещё раз первый элемент println через провайдер S12 | Получен C | ENVIRONMENT / DUPLICATE_EXTERN_SIGNATURE |

Контроль — штатный профиль даёт C. В `ExternalFunctionSpecs.signatures { it }`
для doubleToString наблюдались по порядку (Double, String, Int) → Unit
и (Double) → String. Сохранить обе перегрузки. См. [проверку реестра extern][extern]
и [повторное использование специализации][id].

### S12 · Тип, запрошенный только профилем

Для `fun main() {}` использовать фабрику с таким провайдером Kotlin:

~~~kotlin
val i = TypeRef("Int")
val t = TypeRef("Maybe", listOf(i))
val extra = ExternalFunctionSpecs.ExternalFunctionSpec("take", listOf(t), i)
val provider = StandardLibraryProvider(externFunctions = ExternalFunctionSpecs.specs + extra)
BredToCCompilerFactory(standardLibraryProvider = provider).create().compile(path)
~~~

При разрешении профиля получено `Compilation failed: Unknown type 'Maybe'`
как для указанного t, так и для `TypeRef("Maybe")`. Для `TypeRef("Ghost")`
получено Unknown type 'Ghost'. По F07 первый случай должен запросить одно
конкретное определение Maybe<Int> даже без употреблений в программе.
Остальные должны дать ENVIRONMENT с External(providerId) и соответственно
EXTERNAL_TYPE_ARITY_MISMATCH и UNKNOWN_EXTERNAL_TYPE. С `t = i` получен C.
Без добавки явное `fun use(m: Maybe<Int>) {}` даёт структуру Maybe_Int
([programBDefinesMaybeAndCallsExtractFromMain][maybe]).

### G-14 · Граница инструкции (E07)

Добавить перед main `fun f(): Int { return 1 } fun pass<T>(x: T): T { return x }`.
Проверять отдельно в теле main. Для `f() + 1` проходит парсер и получает в L
`binary expression TAC destination is required`, `pass<Int>(7)` отклоняется
парсером с `Expected assignable expression`. Контроли `f()` и `pass(7)`
дают C. Сохранить отказ, не расширять синтаксис и не подменять диагностику
внутренней ошибкой. См. [G-14](../TODO.md).

[id]: ../../tac/src/test/kotlin/org/nnezh/lltag/BredAutonomousSmokeTest.kt#L13
[unknown]: ../../tac/src/test/kotlin/org/nnezh/lltag/BredAutonomousSmokeTest.kt#L60
[mixed]: ../../analyzer/src/test/kotlin/org/nnezh/SemanticAnalyzerTest.kt#L1103
[bool]: ../../analyzer/src/test/kotlin/org/nnezh/SemanticAnalyzerTest.kt#L1155
[shadow]: ../../analyzer/src/test/kotlin/org/nnezh/SemanticAnalyzerTest.kt#L290
[bubble]: ../../tac/src/test/kotlin/org/nnezh/lltag/TACInstructionSequenceTest.kt#L277
[guard]: ../../tac/src/test/kotlin/org/nnezh/lltag/TACInstructionSequenceTest.kt#L642
[search]: ../../tac/src/test/kotlin/org/nnezh/lltag/TACInstructionSequenceTest.kt#L697
[shock]: ../../tac/src/test/kotlin/org/nnezh/lltag/TACInstructionSequenceTest.kt#L732
[global]: ../../tac/src/test/kotlin/org/nnezh/lltag/TACInstructionSequenceTest.kt#L30
[extern]: ../../parser/src/test/kotlin/org/nnezh/bred/context/ProgramGlobalContextTest.kt#L177
[left]: ../../src/test/kotlin/org/nnezh/root/BredRootSmokeTest.kt#L78
[maybe]: ../../src/test/kotlin/org/nnezh/root/BredRootSmokeTest.kt#L31
[cycle]: ../../src/test/kotlin/org/nnezh/root/BredCompilationFactoryTest.kt#L175
[rec]: ../../src/test/kotlin/org/nnezh/root/BredCompilationFactoryTest.kt#L146
[field]: ../../src/test/kotlin/org/nnezh/root/BredCompilationFactoryTest.kt#L126
[unit]: ../../src/test/kotlin/org/nnezh/root/CompilerRegressionExecutionTest.kt#L179
[nul]: ../../src/test/kotlin/org/nnezh/root/CompilerRegressionExecutionTest.kt#L214
[eof]: ../../src/test/kotlin/org/nnezh/root/CompilerRegressionExecutionTest.kt#L248
[loop]: ../../src/test/kotlin/org/nnezh/root/CompilerRegressionExecutionTest.kt#L137
[overflow]: ../../src/test/kotlin/org/nnezh/root/IntegerExecutionTest.kt#L12
