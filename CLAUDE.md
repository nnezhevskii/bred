@AGENTS.md

# Bred in Claude Code

The shared instructions apply here too, including sections headed "Codex".
Use the canonical .agents/skills/<name>/SKILL.md procedures from the repository
root. Resolve their links relative to the canonical files. The .claude/skills
entries only forward the request. Never call the same wrapper recursively.

Only bred-run delegates. Use Claude Code's Agent tool with the custom
bred-reviewer subagent in the shared checkout. For each new card start
one fresh, isolated conversation without inheriting the writer's transcript.
Never fork the current conversation or use a separate worktree. Retain the
returned agent ID. Where the common procedure mentions collaboration.spawn_agent
or collaboration.followup_task, use Agent and SendMessage respectively.
Deliver phase A alone, wait for the full preliminary assessment, then send
phase B to the same ID. Await its actual verdict. Continue R2 and R3 on that
ID only. Never assume a message receipt means approval. Escalate if tools,
isolation, shared files, the audit trail or reviewer continuity are unavailable.

Each invocation starts from the actual checkout. Check the requested first
card's predecessor in code. Never require prior chat history for a new batch
or assume completion from a card number. Do not resume a partial review from
another client. Keep the existing rules for owner approval and Git commits.
