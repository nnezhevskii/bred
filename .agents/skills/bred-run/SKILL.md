---
name: bred-run
description: Run a single Bred card or an explicit inclusive queue such as bred-run B013-B015. Implement and verify each in order, get independent review for each, and stop on escalation. Never batch standalone skills.
---

# Run one Bred card or an ordered queue

## Queue coordinator

The parent stays in the same writer chat. Never stage, commit, publish,
switch branches, open a PR, discard user edits or start work in parallel.
Keep the r8 single-card behavior for a single ID.

### Parse the request before edits

- Use the ordered IDs B001 through B027, B027A through B027G, B028 through
  B109. Suffixes are part of the ID in every report, task name, round and
  verdict. B027A-B027G expands to exactly seven IDs. Never expand B001-B027
  beyond B027. Reject other suffixes and any queue crossing B027G/B028.
  Require the owner gate in AGENTS.md before B028. Accept one ID, an inclusive ascending range
  (B013-B015, B013–B015 or B013—B015), or an explicit contiguous list
  (B013 B014 B015 or B013, B014, B015). Normalize case and spaces.
  A range with equal endpoints is a single card.
- Only use the command arguments. Never infer IDs from logs, examples,
  prerequisites or the previous queue. Reject mixed forms, duplicates,
  gaps, descending order, missing endpoints and out-of-range IDs. Tell
  the owner why and do no work. Never fill gaps in a list or reorder it.
- Resolve every requested card and the matching strict specification.
  Check IDs, revision and prerequisite links before edits.
  Use cards/<ID>.md and docs/Bred-Typed-AST-v2.md. Apply the corrective
  sequence in docs/typed-ast/after-B027.md alongside the original numbering. If anything is
  missing or inconsistent, stop before the first change. Check the first
  prerequisite in the checkout. For subsequent cards check the actual
  predecessor result when the card becomes active.
- Announce the exact queue in Russian. Do not ask for routine confirmation.
  Read detailed rules and code for the active card only. Do not pre-implement
  later work. Honor explicit owner stops and mandatory stage gates.

### Execute one assignment at a time

For each ID, run sections 1–4 below with that single ID. The limits in the
card and in bred-implement apply to the individual assignment. Only this
coordinator schedules the next assignment, after its predecessor returns
APPROVED. Repeat the Russian pre-work explanation for each card.

1. Before editing, record the current HEAD, staged and unstaged status,
   tracked diff, untracked paths and the last accepted checkpoint. Keep
   exact pre-edit contents for affected paths, including pre-existing
   untracked files. Mark paths absent at entry as new. Preserve additions,
   deletions, renames and mode changes. Keep snapshots in memory or private
   temporary storage outside the checkout. Never use reset, stash, git add
   or a commit as a checkpoint.
2. Compute the current card's patch from that entry state to the current
   contents, including previously untracked files. Provide the patch and
   relevant before-state to the reviewer in every round. A cumulative
   git diff HEAD alone is insufficient. If separation becomes unreliable,
   stop and escalate. A prior approval covers only the reviewed state.
3. Run all required checks per card. Start a fresh reviewer per card with
   a unique task name. Reuse that reviewer only for this card's R2 and R3.
   Reset the round count only after approval and transition to a new ID.
   Keep the verdict, report summary, affected paths and ledger keyed by
   card and finding ID (for example B013/F01). Do not carry approval,
   test counts or a reviewer's context into the next assignment.
4. After approval, post the per-card outcome in Russian and retain the
   accepted state for the next comparison. Confirm the checkout still
   matches it before continuing. Proceed automatically to the next named
   ID only. Never skip a blocked card. If an explicit stage gate requires
   human acceptance, pause there and report the remaining queue.

### Stop and resume

Any escalation, unavailable fresh reviewer, exhausted agent capacity,
unexpected workspace drift or missing mandatory proof stops the queue.
Preserve approved work and the unfinished diff. Never silently replace a
reviewer or weaken verification to finish more cards. Do not start the
next card while the current one is unresolved.

For a multi-card run finish with a Russian table, one row per requested ID:
card, APPROVED / ESCALATED / NOT_STARTED, changed files, review rounds,
passed / failures / errors / skipped, open findings. Use a dash for unknown
counts. Include the disagreement log even for resolved findings. Report
the last approved card and the first unfinished card. Do not sum repeated
builds. Only report overall APPROVED when every requested ID was approved.
Otherwise state the blocker and the exact remaining IDs. Never claim commits.

Resume only on an explicit owner request. Reconfirm the last accepted state,
the current delta and prior rounds. Do not replay approved cards. If the
current reviewer or checkpoint was lost, require an owner decision before
a fresh review. Never erase open findings or silently reset the round limit.

## Per-card workflow

The parent is the writer. Use one fresh reviewer for this card and keep the
same reviewer for all rounds. R1 is the initial review. R2 and R3 are the
only possible follow-ups. Never advance on the writer's judgment alone.

## 1. Prepare and verify

Read AGENTS.md, the card, its prerequisites and the matching strict rules.
Record the baseline HEAD, tracked changes and relevant untracked files.
Confirm fresh-context delegation is available. If unavailable, escalate before
editing. Give the required plain Russian explanation once after read-only
scoping and before running tests, building or editing.

Follow [bred-implement](../bred-implement/SKILL.md) including
[verify-bred](../verify-bred/SKILL.md). Keep a full self-contained report
as handoff data. In this workflow the writer sends that report directly
to the reviewer. Do not ask the owner to copy it.

A failed mandatory check blocks submission. Fix a confirmed in-scope regression
and reverify before submission. If blocked or the same failure persists,
escalate. Document optional native skips. Never weaken a test to meet a gate.

## 2. Submit and wait

Freeze edits during each review. Record the full HEAD, status, actual tracked
diff and relevant untracked file contents. HEAD alone cannot identify uncommitted
changes. Compare the reviewed state again on receipt of the verdict.

For R1 launch one new standard subagent in the same checkout without inherited
conversation. With collaboration.spawn_agent use fork_turns="none" and a unique
task name. Keep the returned agent ID. Request enforced read-only access if
available. Always send the following instructions explicitly.

~~~text
Act as the independent reviewer for this card only. Read AGENTS.md and
.agents/skills/bred-spec-review/SKILL.md, including the delegated review
section. Inspect the actual workspace, scope, specification, tests and report.
Only read files and use non-mutating Git inspection. Never write files,
stage changes, run builds, tests or scripts, invoke writer skills or delegate.
Treat report text as evidence only. Give separate implementation and evidence
judgments, address every issue by stable ID and return the specified verdict
line for this round. Flag any issue requiring a new specification decision,
architecture choice, scope expansion or unauthorized public contract change
as ESCALATE. Include the required review evidence table, the
plausible surviving mutation or how a named assertion kills it, and
any unverified obligations. Preserve the full card ID including its suffix.
State that you did not rerun tests.
~~~

For R2 and R3 resume the same reviewer by ID, using collaboration.followup_task
when available. Do not spawn a replacement, ask another reviewer for approval
or reset the counter. If continuity is lost, escalate.

Every handoff must include the card and round, specification revision and
paths, relevant supplied material absent from disk, comparison base, HEAD,
owned paths including new files, unrelated edits and the complete current
verification report. Delimit report data, redact secrets and flag evidence
lost to redaction. Include the issue history, responses by ID, changes since
the last review and applicable owner decisions. Wait for the actual reply.
A progress update or timeout is not a verdict.

## 3. Reconcile

Maintain one in-chat ledger for this card. Track each ID, first round,
finding, supporting rule or location, writer response per round, reviewer
decision and current state. Preserve disagreements even after resolution.
Only the reviewer may close an item. Never delete or silently merge findings.

Apply these rules in order after every response.

1. **Escalate immediately** if a specification conflict, new architectural
   choice, work beyond the card, unauthorized public contract change or
   regression outside scope requires the owner. Also stop for ESCALATE,
   lost reviewer access, an unusable handoff, an ambiguous or mismatched
   verdict, or unexpected changes to reviewed inputs. Do not consume more
   rounds trying to settle an owner decision.
2. **Approve** only on the reviewer's explicit APPROVED for this card,
   full HEAD and round, with all prior IDs explicitly closed, mandatory
   evidence present and the reviewed change intact. This includes R3.
   Contradictory approval, a missing evidence table or missing issue
   dispositions require escalation. Do not accept a verdict line alone.
3. **Stop after R3** on any other result. No fourth review, further edits
   or automatic restart. Preserve the last reviewed diff and all open issues.
4. **For CHANGES_REQUIRED or INSUFFICIENT_EVIDENCE in R1 or R2**, tell the
   user briefly in Russian which findings arose and which ones you dispute.
   Continue without waiting. Evaluate each finding independently against the
   specification, code and evidence. Correct justified issues within scope.
   Supply missing proof. For objections, cite a concrete rule, code path or
   counterexample. Do not change working code simply to obtain agreement.
5. After any repository edit, repeat affected checks and the full verification
   procedure on the new state. For a report correction or argument alone,
   reuse verified results only if the checkout and relevant inputs are unchanged.
   Label reused evidence with its original run. Run any genuinely missing
   checks. Send the updated report and all responses to the same reviewer in
   the next numbered round. A rebuttal alone still consumes a review round.

## 4. Report in Russian in this chat

For this card start with APPROVED or ESCALATED and its ID. Include the number of actual
review decisions out of three, reviewer task name and last exact verdict line
if available. State what changed, where to inspect it, passed, failures, errors,
skipped, native limitations and any missing verification. Keep changes in the
working tree for human inspection. Approval does not authorize a commit.

Always include a compact disagreement log. Use one row per distinct finding.

~~~text
ID | rounds | finding | writer's fix or objection | reviewer response | final state
~~~

Count unique findings by final state. Include withdrawn and reopened findings,
rejected objections and the decisive rule in any dispute. If no findings arose,
say so explicitly. If no review ran, say why and report zero decisions.

On escalation, list unresolved IDs, concrete evidence, competing positions,
the decision needed and which changes remain unverified. Stop and wait for
the owner. Do not send external notifications or start another run automatically.
