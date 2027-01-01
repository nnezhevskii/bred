# A-02 · Потеря привязки p.x между специализациями

**Вердикт — подтверждено.** На ревизии `597d89b36ab5b51d8c51fb945230b0a0db95e531`
первое чтение ссылается на параметр второй специализации. Контроль с одной
специализацией проходит. Изменения B027A–C затрагивают только изолированный
модуль модели. Код подготовки и анализа тот же, что на `5062b4f`.

## Вход и результаты

~~~bred
type P(x: Int)
fun read<T>(p: P, t: T): Int { return p.x }
fun f(p: P): Int {
    return read(p, 1) + read(p, 2.0) + read(p, 3)
}
~~~

В контроле строка возврата в f заменена на `return read(p, 1) + read(p, 3)`,
в обратном порядке на `return read(p, 2.0) + read(p, 1) + read(p, 3)`.
В таблице I означает `read_P_Int_Int`, D означает `read_P_Double_Int`.
Цель каждого вызова из resolvedCalls сопоставлена с единственным объявлением
R3 по имени, аргументам и результату. Оба вызова с Int во всех трёх запусках
выбирают один экземпляр объявления (`sameInt=true`).

| Вход | Цели ожидались | Получены | Тело | Ожидался свой Param(p) | Получен для p.x | Тип p.x |
|---|---|---|---|---|---|---|
| Контроль | I I | I I | I | 21 | 21 | Int |
| Прямой | I D I | I D I | I | 22 | **24** | Int |
| Прямой | I D I | I D I | D | 24 | 24 | Int |
| Обратный | D I I | D I I | D | 22 | **24** | Int |
| Обратный | D I I | D I I | I | 24 | 24 | Int |

Номера взяты из одного прогона и сравниваются только внутри соответствующей
программы. Ожидание задаёт resolvedSymbols для первого параметра конкретного
объявления. В обоих порядках ожидались разные экземпляры тела, параметра и
доступа. Получено `sameBody=false sameP=false sameAccess=true`. Вывод типов
успешен даже у чтения с чужим Param.

[TemplateInstantiator](../../parser/src/main/kotlin/org/nnezh/bred/codegenerator/TemplateInstantiator.kt#L272)
возвращает исходный узел доступа, а [ProgramTypeResolver](../../parser/src/main/kotlin/org/nnezh/bred/context/ProgramTypeResolver.kt#L162)
сохраняет его. В [SemanticAnalyzer](../../analyzer/src/main/java/org/nnezh/SemanticAnalyzer.kt#L832)
области используют общую IdentityHashMap. При привязке корня доступа
(строка 964) запись по тому же ключу заменяет предыдущую (строка 846).
По [A02–A03](../Bred-Typed-AST-v2.md) факты проверены на самом R3 с его C2.
После анализа дерево не копировалось. Разделение узлов до анализа и постоянная
регрессия отложены до [B036](after-B027.md).

## Повторение

Из корня на Windows с Azul JDK 25.0.3 и Gradle 9.2.1 поместить код ниже во
временный файл `analyzer/src/test/kotlin/org/nnezh/A02ProbeTest.kt`.
Используется [parseProgram](../../analyzer/src/test/kotlin/org/nnezh/SemanticAnalyzerTestSupport.kt)
из того же тестового набора.

~~~powershell
.\gradlew.bat :analyzer:test --tests org.nnezh.A02ProbeTest --rerun-tasks
~~~

Проверить system-out в `analyzer/build/test-results/test/TEST-org.nnezh.A02ProbeTest.xml`.
Прогон 2027-01-01 09:30:30 UTC завершился с кодом 0, один тест прошёл.
Тест выводит сравнения и не требует наличия дефекта. После наблюдения
удалить только созданную пробу перед штатным прогоном.

~~~kotlin
package org.nnezh

import arrow.core.getOrElse
import org.junit.jupiter.api.Test
import org.nnezh.bred.ast.*
import org.nnezh.bred.codegenerator.TemplateInstantiator
import org.nnezh.bred.context.ProgramContextCollector
import org.nnezh.bred.context.ProgramTypeResolver

class A02ProbeTest {
    @Test
    fun inspect() {
        for (args in listOf(listOf("1", "3"), listOf("1", "2.0", "3"), listOf("2.0", "1", "3"))) {
            val source = """
                type P(x: Int)
                fun read<T>(p: P, t: T): Int { return p.x }
                fun f(p: P): Int {
                    return ${args.joinToString(" + ") { "read(p, $it)" }}
                }
            """.trimIndent()
            val r0 = parseProgram(source)
            val c0 = ProgramContextCollector().collect(r0)
            val r1 = ProgramTypeResolver(c0).resolve(r0).getOrElse { error("R1 $it") }
            val c1 = ProgramContextCollector().collect(r1)
            val r2 = TemplateInstantiator(c1).instantiate(r1).getOrElse { error("R2 $it") }
            val c2 = ProgramContextCollector().collect(r2)
            val r3 = ProgramTypeResolver(c2).resolve(r2).getOrElse { error("R3 $it") }
            val facts = SemanticAnalyzer(c2).analyzeWithResult(r3).getOrElse { error("F $it") }
            fun FunctionDeclAstNode.resultNode() =
                (body.statements.single() as ReturnFunctionStatementAstNode).expression!!
            fun calls(e: ExpressionASTNode): List<FunctionCallExpressionASTNode> = when (e) {
                is BinaryExpressionASTNode -> calls(e.left) + calls(e.right)
                else -> listOf(e as FunctionCallExpressionASTNode)
            }
            val reads = r3.functions.filter { it.name != "f" }
            val targets = calls(r3.functions.single { it.name == "f" }.resultNode()).map {
                val sig = facts.resolvedCalls.getValue(it).signature
                reads.single { fn -> fn.name == sig.name && fn.arguments.map { a -> a.type } == sig.args &&
                    fn.result == sig.resultType }
            }
            check(targets.size == args.size)
            val ints = targets.filterIndexed { i, _ -> args[i] != "2.0" }
            println("args=$args targets=${targets.map { it.name }} sameInt=${ints.first() === ints.last()}")
            for (fn in reads) {
                val access = fn.resultNode() as FieldAccessChainExpressionASTNode
                check(access.root == "p" && access.next?.root == "x")
                val own = facts.resolvedSymbols.getValue(fn.arguments.first())
                val actual = facts.resolvedSymbols.getValue(access)
                println("${fn.name} T=${fn.arguments.last().type} type=${facts.expressionTypes[access]} " +
                    "own=$own actual=$actual ok=${own == actual}")
            }
            if (reads.size == 2) {
                val (a, b) = reads
                println("sameBody=${a.body === b.body} sameP=${a.arguments.first() === b.arguments.first()} " +
                    "sameAccess=${a.resultNode() === b.resultNode()}")
            }
        }
    }
}
~~~
