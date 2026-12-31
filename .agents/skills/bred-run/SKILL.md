---
name: bred-run
description: Run one complete Bred card on explicit request. Implement, verify and reconcile findings with one independent reviewer for at most three rounds. Report all disagreements and escalate unresolved decisions. Exclude standalone commands.
---

# One card, at most three independent review decisions

The parent is the writer. Use one fresh reviewer for this card and keep the
same reviewer for all rounds. R1 is the initial review. R2 and R3 are the
only possible follow-ups. Never stage, commit, publish or start another card.
Keep the working changes available to the owner. Never discard unrelated work.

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
as ESCALATE. State that you did not rerun tests.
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

Maintain one in-chat ledger throughout this run. Track each ID, first round,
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
   Contradictory approval or missing issue dispositions require escalation.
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

Start with APPROVED or ESCALATED and the card ID. Include the number of actual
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
