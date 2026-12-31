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
