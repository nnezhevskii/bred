---
name: bred-run
description: >-
  Run a single Bred card or an explicit inclusive queue such as bred-run B013-B015. Implement and verify each in order, get independent review for each, and stop on escalation. Never batch standalone skills.
disable-model-invocation: true
---
Read and execute the canonical procedure at .agents/skills/bred-run/SKILL.md
from the repository root. Follow CLAUDE.md and AGENTS.md. If the canonical
file is missing, report that and stop. Treat the following as the user's
arguments for this workflow.

$ARGUMENTS
