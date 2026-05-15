# Contributing

Thanks for your interest in the UKRN Services Simulation. This document describes how to file issues, propose changes, and extend the model.

## Filing issues

Open a GitHub issue for:

- **Bugs** — the simulation produced output that contradicts a documented property, the test harness has a failure on a clean clone, or the figures don't regenerate against the released CSVs.
- **Questions about the model** — what an assumption represents, why a particular projection function was chosen, where a piece of data comes from. Please reference the relevant document or source file.
- **Reproducibility issues** — you couldn't get the test harness or figure pipeline to run on a documented platform. Include OS, JDK version, Clojure CLI version, and the failing command's output.

For substantive scientific or design-level questions about the underlying working paper, please contact the maintainer rather than filing them as code issues.

## Proposing changes

Two classes of change have different review processes.

### Data updates (configuration changes)

Quarterly T1 throughput refreshes, T3 NPT rescores, new institutions, and similar **configuration changes** can be proposed as pull requests against `assumptions-v3.edn`. The PR should include:

1. The data change itself.
2. A note in the PR description about provenance — where the new numbers came from and (for NPT rescores) the qualitative rationale.
3. A confirmation that the full test harness passes locally (`scripts/test_with_progress.clj`).
4. A note on whether the regression baseline `test/fixtures/ho08_v11_headline_trajectory_v3_baseline.csv` should be regenerated. If yes, the PR should also include the regenerated fixture and a short rationale.

See [`docs/feeding-new-data.md`](docs/feeding-new-data.md) for the structure of each data type.

### Model extensions (code changes)

New EFE terms, new observation channels, new dynamics, a third (D, A, P) axis, hierarchical-agent composition — these are **model extensions**, not configuration changes. The conventional workflow:

1. **Scope a tech note first.** Write a short note describing the change, the engineering surfaces it touches, the design decisions it forces, and a rough decomposition into handoffs.
2. **Discuss before implementing.** Open an issue with the tech note attached. The model's design rests on a set of theoretical commitments (R1–R9 of the AIF completeness contract; the shared kernel pattern; the budget-and-engagement separation) that extensions need to be checked against.
3. **Decompose into handoffs.** Each handoff has explicit acceptance criteria, a test strategy, and a validation pass.
4. **Full harness at signoff.** The full test harness (`scripts/test_with_progress.clj`) is the source of truth at signoff. Faster runners (`scripts/test_complement.clj`, `scripts/test_three_failures.clj`) are for inner-loop iteration only.

The handoff/validate adversarial loop is documented in `handoffs/v3_runner/README.md` if you want to see how prior extension work was structured.

The Researcher-Advisor role described in the working paper is the one conventionally positioned to lead this work. If your contribution fits that pattern (pattern induction, verification harness, simulation maintenance), say so in the issue — it helps reviewers understand the context.

## Code conventions

- **Clojure source** lives in `notebooks/` and follows the namespace structure described in `docs/architecture.md`.
- **Schemas** are Malli-typed in `notebooks/ukrn_v2_contracts.clj`. New state shapes should have a Malli schema before they have call sites.
- **Pure kernel.** The deterministic kernel (`notebooks/ukrn_v3_kernel.clj`) must remain pure — same input, same output, no I/O, no randomness. Randomness lives in seed-controlled draws in the runner, not in the kernel.
- **Shared between live and forward.** Any change to the kernel must be made in one place and propagates correctly to both the live step and the predictive forward model. The `v3-headline-trajectories-remain-bit-equivalent-to-baseline` test guards against unintended drift.
- **Tests live alongside namespaces.** A new namespace `notebooks/ukrn_v3_foo.clj` is expected to have a test file `test/notebooks/ukrn_v3_foo_test.clj`.

## Running the test harness

```bash
# Full harness (~16 min on a typical laptop; canonical signoff runner).
clojure -Sdeps '{:paths ["test" "." "src" "resources" "scripts"]}' \
        -M -m scripts.test-with-progress

# Faster inner-loop runner; skips three well-trodden slow tests.
clojure -Sdeps '{:paths ["test" "." "src" "resources" "scripts"]}' \
        -M -m scripts.test-complement
```

Expected output from the full harness: ~55 tests, ~3280 assertions, 0 failures, 0 errors.

## Code of conduct

This is a small open-source project; please be civil and constructive. Issue and PR discussions should be focused on the work. Substantive scientific disagreement is welcome and expected; ad hominem is not.

## Licensing of contributions

By contributing, you agree that your contributions will be licensed under the project's [Apache License 2.0](LICENSE).

## Maintainer

Joseph Corneli, Oxford Brookes University.
