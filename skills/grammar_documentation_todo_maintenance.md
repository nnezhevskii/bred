# Skill: Grammar Documentation and TODO Maintenance

The project contains formal language documentation in:

`docs/grammar.md`

This file must stay synchronized with the intended language behavior.

When language syntax changes:

* update `docs/grammar.md`;
* add new grammar rules;
* remove obsolete rules;
* update examples;
* update operator precedence / associativity tables if needed;
* document restrictions and invalid forms.

Documentation rules:

* Use strict formal language.
* Prefer EBNF or EBNF-like grammar.
* Do not write marketing-style documentation.
* Do not invent syntax.
* Mark inferred behavior explicitly.
* If something is unclear, add it to `docs/TODO.md` and ask the user.

The project also contains:

`docs/TODO.md`

TODO maintenance rules:

* Preserve the G-ID numbering format already used in `docs/TODO.md`.
* Use the next available G-ID recorded in `docs/TODO.md` and increment it when adding a task. Never reuse an ID.
* Keep only open tasks. Remove closed or obsolete rows and their detailed cards. Update references to describe current behavior or link to a guide. Git retains prior versions.
* Update existing TODO items instead of duplicating them.
* Keep TODO items specific and actionable.

Use these priority sections in `docs/TODO.md` when they have open items.

* **P0 · Риск потери файлов** — file loss and overwrite risks
* **P1 · Неверный результат, зависание или сбой сборки** — correctness and execution failures
* **P2 · Ограничения компилятора, диагностика и надёжность проверок** — compiler contracts and diagnostics
* **P3 · Расширения языка, документация и поддержка кода** — extensions and maintenance

When adding a TODO, include:

* G-ID number;
* short title;
* current state;
* expected action.

When inconsistencies are found between `docs/grammar.md`, implementation, and tests:

1. Do not silently resolve them.
2. Add or update TODO.
3. Report the conflict to the user.
4. Ask whether to update documentation, tests, or implementation.
