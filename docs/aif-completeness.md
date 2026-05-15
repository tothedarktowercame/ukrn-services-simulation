# AIF completeness contract

*The eleven properties an Active Inference implementation must satisfy to honestly carry the label, and which of them this simulation implements.*

Active Inference (AIF) is a Bayesian framework for perception and action. The framework's vocabulary — belief, free energy, expected free energy, precision — is evocative enough that it can be borrowed by code which implements only a fraction of the apparatus. The criteria below specify, property by property, what an AIF implementation must do to earn the description honestly. Each criterion is **operationally checkable**: you can verify it from the code rather than from the prose around it.

This document serves two purposes:

1. **Specification** — a clear contract any AIF implementation can be measured against.
2. **Assessment** — a summary of how this simulation satisfies (or doesn't satisfy) each criterion, with pointers into the source.

The first eight criteria (R1–R8) plus the validation harness (R9) are required for an honest AIF claim within the scope of *batch simulation under stated priors*. R10–R12 are optional and depend on deployment context — R10 (live operation) is not applicable to this simulation by design, and R11–R12 are reserved for future extension.

---

## The criteria

### R1 — Explicit belief state

The implementation maintains a belief distribution `μ` over hidden state, carried across ticks, with **mean and precision (variance) both explicitly represented**. A point estimate alone is not enough; the precision is what makes the framework Bayesian rather than a tracking filter.

**Operational check:** Find the persistent belief data structure. Verify it has at least two fields per state dimension — one for mean, one for variance. Verify it is updated tick-over-tick rather than recomputed from scratch.

**This implementation:** `{:mean-D :mean-A :var-D :var-A}` per institution; carried tick-over-tick in `notebooks/ukrn_v3_belief.clj`. See `initial-belief-state` in `notebooks/ukrn_v2_substrate.clj:310`.

### R2 — Observation channel schema

The agent's interface to the world is a fixed, normalised observation shape — a vector or map of bounded channels. The schema is named; observations from different ticks have the same shape and the same channel semantics.

**Operational check:** Find the observation type. Verify the channel set is documented and stable, observations are normalised to a fixed range (typically [0,1]), and all subsequent AIF machinery is keyed off the schema.

**This implementation:** Two observation channels per institution: `(D, A)` in [0,1]. Schema enforced by Malli in `ukrn_v2_contracts.clj`.

### R3 — Predictive-coding belief update

This is the core of AIF. Four sub-properties must all be present:

- **R3a. Prediction error**: `ε = o − predicted(μ)` per observation channel, where `predicted(μ)` is computed from the current belief.
- **R3b. Precision weighting**: `weighted-ε = Π · ε`, where Π is per-channel precision. High-precision channels contribute more strongly; low-precision channels are discounted.
- **R3c. Variational free energy**: `F = ½ · mean(Π · ε²)` (Gaussian approximation). This is the quantity the agent is minimising and is reported on each tick.
- **R3d. Belief update step**: `μ ← μ + α · τ · weighted-ε`, applied across one or more micro-steps per tick.

**Operational check:** Find the belief-update function. Verify all four sub-properties are computed by name; free energy is reported per tick.

**This implementation:** `update-mu` in `notebooks/ukrn_v3_belief.clj`. Predictive-coding update with status gating: belief updates for institutions in `:active` or `:paused` engagement status (the agent continues to observe paused institutions); only `:truncated` institutions freeze their beliefs.

### R4 — Predictive forward model

A pure function `predict :: (state, action) → next-state-distribution` that the agent uses to *score candidate actions before taking them*. Without this, the agent can score actions only against current state, and the EFE collapses to a heuristic.

**Operational check:** Find the function that produces predicted next-state. Verify it is pure (no side effects, no mutation of the live state) and returns a distribution (mean + variance), not just a point estimate. Verify it is called by the policy layer to score candidates.

**This implementation:** The **shared kernel pattern**. `notebooks/ukrn_v3_kernel.clj` is the pure deterministic kernel called both by the live step *and* by the predictive forward model in `notebooks/ukrn_v3_forward.clj`. One implementation, two callers — the agent's predictions cannot drift from the simulation's actual behaviour because both run through the same code.

### R5 — EFE with at least two principled terms

Expected Free Energy decomposes into at minimum:

- **R5a. Pragmatic** (goal-directed): predicted distance from preference prior, including variance contribution. Penalises both bias (predicted mean far from preference) and uncertainty (high predictive variance about whether we'll hit preference).
- **R5b. Epistemic** (uncertainty-reducing): predictive entropy of the observation distribution under each action. Favours information-gaining actions.

Additional domain-specific terms (effort cost, budget feasibility, pattern firings) are encouraged but must compose with R5a + R5b, not replace them.

**Operational check:** Find the EFE computation. Verify both pragmatic and epistemic terms are present and computed against the predictive forward model from R4.

**This implementation:** `G(a) = risk + ambiguity + budget-feasibility + pattern-EFE` in `notebooks/ukrn_v3_efe.clj`. Risk is the belief-aware pragmatic term (penalises predicted distance from the design's preference state, weighted by predictive variance). Ambiguity is predictive entropy over the next-state distribution. Budget-feasibility penalises actions that would predictively cause institutions to truncate engagement. Pattern-EFE favours actions whose downstream pattern-firings are consistent with the predicted state — built as a dual R-1 (capability-gated) and R-3 (compound formulation) construction so the contribution of each can be measured separately.

### R6 — Softmax action selection with abstain

`P(a) ∝ exp(−G(a) / τ)`, sampled or argmax. **Abstain semantics**: when the agent's predictive distribution is too uncertain to discriminate among candidates, the agent declines to act rather than gambling.

**Operational check:** Find the action-selection function. Verify softmax with temperature τ; verify an abstain (no-op, hold) branch exists and fires under high uncertainty.

**This implementation:** `select-action` in `notebooks/ukrn_v3_efe.clj`. Softmax over candidate EFEs with adaptive τ. Abstain fires when no candidate's EFE is meaningfully better than the no-promotion baseline — implemented as `baseline-competitive?` and `baseline-abstention-allowed?` predicates.

### R7 — Adaptive precision

Precision Π itself updates over time, based on prediction-error history. Channels with persistent high error lose precision; channels with persistent low error gain precision.

**Operational check:** Find where Π is updated. Verify it is updated tick-over-tick, not held constant. Verify the update is a function of recent prediction errors.

**This implementation:** Per-institution variance `var-D` and `var-A` are updated in the predictive-coding step of `notebooks/ukrn_v3_belief.clj` proportionally to the precision-weighted prediction error. Channels (institutions) with persistent low error accrue precision; channels with persistent high error lose it.

### R8 — Per-tick trace

Each tick emits a record containing: `μ_pre` (belief before update), `o` (observation), `ε` (prediction errors), `μ_post` (belief after update), candidates considered, per-term EFE values, chosen action, τ, F. Sufficient detail that an external observer can reconstruct what the agent did and why.

**Operational check:** Find the trace surface. Verify the record schema includes the named fields. Verify the trace is written for every tick.

**This implementation:** Per-tick decision trace emitted via `notebooks/ukrn_v3_trace.clj`, written alongside the trajectory CSVs by `scripts/run_v11_panels.clj`.

### R9 — Named validation properties

Operationally testable properties that the implementation is expected to satisfy. At minimum:

- **V-shrink**: belief variance decreases under informative observations.
- **F-decrease**: free energy decreases on average over a run.
- **EFE-stress**: pragmatic term increases as predicted state diverges from preference; epistemic term increases for unfamiliar regions of observation space.
- **Abstain-fires**: under high uncertainty, the agent abstains.

**Operational check:** Find the validation harness. Verify each property is named with a quantitative acceptance criterion.

**This implementation:** The properties are checked in the test harness — see `test/notebooks/ukrn_v3_belief_update_test.clj`, `test/notebooks/ukrn_v3_efe_test.clj`, and `test/notebooks/ukrn_v3_integration_test.clj`. The bit-equivalence regression test (`v3-headline-trajectories-remain-bit-equivalent-to-baseline`) guards against accidental drift in the live path.

---

## Optional criteria

### R10 — Live operation

The AIF loop runs on a recurring schedule without operator intervention; trace is persisted to a queryable store. Distinguishes a *live* AIF surface from a *batch* AIF simulation.

**This implementation:** Not applicable. This is a batch simulation, by design. The simulation runs to completion against stated priors and emits trace data and figures; there is no continuously running operator-facing surface.

### R11 — Hierarchical / multi-agent composition

When multiple AIF agents act on shared state, a coordination layer ensures their actions compose coherently (resource conservation, no-conflict invariants).

**This implementation:** Partial. The simulation has a three-level conflict-resolution structure (population setup-budget × per-band agents × per-institution engagement-budget projection) in `notebooks/ukrn_v3_efe.clj`. A fully hierarchical AIF composition (multiple agents with separate belief states acting on shared population state) is reserved for future extension.

### R12 — Dual-loop / hyperparameter inference

A second AIF loop runs on a slower cadence and treats the inner loop's hyperparameters (preference priors, learning rates, EFE weights) as hidden state to be inferred.

**This implementation:** Out of scope. Hyperparameters are set by configuration in `assumptions-v3.edn` and the substrate constants. A dual-loop extension would be a natural v4 development.

---

## Summary

| Criterion | Status | Where to look |
|---|---|---|
| R1 — Explicit belief state | Satisfied | `ukrn_v3_belief.clj`, `initial-belief-state` |
| R2 — Observation channel schema | Satisfied | `ukrn_v2_contracts.clj` |
| R3 — Predictive-coding belief update | Satisfied | `ukrn_v3_belief.clj`, `update-mu` |
| R4 — Predictive forward model | Satisfied (shared kernel) | `ukrn_v3_kernel.clj`, `ukrn_v3_forward.clj` |
| R5 — Principled EFE terms | Satisfied (risk + ambiguity + domain) | `ukrn_v3_efe.clj` |
| R6 — Softmax + abstain | Satisfied | `ukrn_v3_efe.clj`, `select-action` |
| R7 — Adaptive precision | Satisfied | `ukrn_v3_belief.clj` |
| R8 — Per-tick trace | Satisfied | `ukrn_v3_trace.clj` |
| R9 — Named validation properties | Satisfied | `test/notebooks/ukrn_v3_*_test.clj` |
| R10 — Live operation | N/A by design | (batch simulation) |
| R11 — Hierarchical composition | Partial | three-level conflict resolution; future work |
| R12 — Dual-loop hyperparameter inference | Out of scope | future work |

The honest claim this repository makes is: *the implementation satisfies R1–R9 within its batch-simulation scope; R10 is N/A by design; R11 is partial and R12 is out of scope.* The vocabulary "AIF implementation" is used with the contract above in view.
