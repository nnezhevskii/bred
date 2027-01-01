---
name: bred-implement
description: Implement one Bred Typed AST card B001 through B109 or B027A through B027G in the writer chat, including tests and the final verify-bred report. Use for implementation or revision after review. Exclude read-only reviews.
---

# Implement one card

A request such as `bred-implement B001` assigns exactly one card. Keep the
work in this checkout. Do not commit, publish, or choose another card. A standalone invocation
accepts one ID only. In a range, return to bred-run after the current
assignment. Treat earlier approved, uncommitted changes as the starting
state. Capture the original contents of every file before its first edit
on this card, including files created by an earlier card.

## Establish scope

1. Confirm the repository root and applicable project instructions. If the
   root AGENTS.md is absent from context, read it directly and disclose that
   fallback. Follow its startup rule. Respect any applicable overrides.
2. Open the requested card under `cards/` or use the supplied
   copy. Read `docs/Bred-Typed-AST-v2.md` and applicable follow-ups in
   `docs/typed-ast/after-B027.md`. Resolve stale archive links locally. If the ID or
   contract is missing, locate it in the supplied materials before asking.
   Do not guess the task from its title.
3. Record HEAD and existing changes, including untracked files. Check the
   prerequisite in the actual checkout. If a necessary earlier result is
   missing, document the gap without implementing another card.
4. Identify the observable result, one neighboring behavior to preserve and
   the permitted files or modules. For a test or baseline card leave production
   unchanged. B001 records real baseline results, including failures.

5. Before any edits, builds, reproductions or tests, send the short Russian
   explanation required by the "Explain the card before starting work" section
   of AGENTS.md. Make it specific to the actual card, then proceed without
   waiting for approval. Skip duplication if already sent for this assignment.

## Implement and prove

- Start with the smallest reproducible case. Derive expected results from the
  cited rule. For new APIs add an executable example alongside the code.
  For an existing correct implementation demonstrate it without needless edits.
- Make the smallest complete change, including the wiring and tests required
  by this card. Exercise the actual entry point when the contract requires it.
  Keep both public routes usable at the current stage.
- For reviewer feedback, check each finding against the rule and code.
  Fix confirmed defects. Give evidence for any disagreement.
- Inspect the final diff and new files. Read and execute
  [verify-bred](../verify-bred/SKILL.md) yourself in this session. Follow
  its full procedure even if nested skill invocation is unavailable. Reuse
  equivalent checks already run on the identical final state.
- In bred-run, hold the complete report privately until the coordinator
  receives and validates PHASE_A_COMPLETE. Deliver it only in phase B.
  Follow the combined workflow's revision limits and final summary rules.
  For standalone implementation, return the verification report in the chat. Distinguish pre-existing
  failures, new regressions and missing evidence. If a mandatory check is
  blocked, report the exact blocker and leave acceptance pending.
