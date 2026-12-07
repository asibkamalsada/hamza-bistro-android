---
name: grill-me
description: Interview the user about a plan or feature, one question at a time, until every decision is settled, then record the outcome in the glossary and ADRs. Use when the user says "grill me", asks to stress-test or think through a plan, or before building anything that touches money, the till, the database or both repositories.
---

# Grill me

Walk down every branch of the plan with the user until you both understand
it the same way. You ask; they decide.

## How

1. **Get the plan.** If it is not stated, ask for it in one or two
   sentences. Then read what you need: `docs/glossary.md` (in the web
   repository), the ADRs in `docs/adr/` of this repository and the web one,
   and the code the plan touches.
2. **Ask one question at a time.** Each question:
   - is about one decision, the one that most of the remaining ones depend on;
   - gives your recommended answer and why, in a sentence;
   - offers the realistic alternatives (use AskUserQuestion when there are
     two to four clear options).
   Wait for the answer before the next question.
3. **Do not ask what the code or docs can answer.** Look it up and state it
   ("`order_storno()` already refuses a sale older than …, so …").
4. **Push back.** When an answer conflicts with an ADR, the glossary, the law
   as the docs describe it, or an earlier answer, say so and ask which one
   wins.
5. **Cover, where they apply:** who uses it and when; what goes wrong
   (offline tablet, two devices at once, the till unreachable, a refund);
   money, VAT and the TSE; data kept and for how long; the order of
   migrations and of the web and app pull requests; what staging must show
   before live; what the owner must decide or ask the Steuerberater.
6. **Stop** when no open question would change what gets built, or the
   user says so.

## At the end

- Summarise the decisions as a short list, with the open questions and who
  must answer them (owner, [StB]).
- Propose, and write on the user's yes:
  - glossary entries for new or sharpened terms (web `docs/glossary.md`);
  - an ADR for each hard-to-reverse or surprising decision (next number in
    `docs/adr/`, from `0000-template.md`), or a superseding one;
  - a TODO.md entry (web) or an issue for what is deferred.
- Do not start building until the user says so.
