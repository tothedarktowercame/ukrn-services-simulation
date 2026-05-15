# Tech note — v3 runner: the AIF apparatus

**Status:** Engineering scoping document drafted alongside the v12 working paper. The work it scopes is complete; the implementation lives in `notebooks/ukrn_v3_*.clj` and the test harness under `test/notebooks/ukrn_v3_*_test.clj`. Retained as a public artifact to document the architectural decisions the implementation reflects, the validation properties it satisfies, and the design questions that were settled during its development.

**Related documents:** [`docs/architecture.md`](architecture.md) (current implementation tour), [`docs/aif-completeness.md`](aif-completeness.md) (R1–R12 contract the implementation satisfies), [`docs/feeding-new-data.md`](feeding-new-data.md) (how to extend the model).

---

## 1. Why this work was done

The working paper describes the simulation as *"an empirically grounded Bayesian model of ongoing training delivery at national scale"*. An earlier version of the simulation pipeline contained an AIF-style capability-scheduling agent that scored Expected Free Energy and sampled actions via softmax. That was genuine AIF policy selection — but the pipeline did not maintain or update Bayesian posterior beliefs over institution states. The action-selection half of AIF was present; the belief-maintenance half was not.

This scoping document specified the work to close that gap: to bring the simulation in line with a full AIF implementation that maintains explicit beliefs, updates them via predictive coding, scores candidate actions against a predictive forward model, and emits a per-tick decision trace. The R1–R12 criteria the implementation is measured against are documented in [`aif-completeness.md`](aif-completeness.md).

---

## 2. Architecture decisions

The implementation reflects ten architecture decisions taken before code was written. Each is recorded here in final-state form.

### D1 — Belief state structure

Per-institution Gaussian belief over (D, A) with diagonal covariance:

```clojure
{:mean-D <real> :mean-A <real> :var-D <real> :var-A <real>}
```

Stored as a vector of belief maps indexed parallel to the institution-state vector. Initialised at the deterministic tick-0 coordinates with a wide default variance.

### D2 — Observation model

Noisy observation of (D, A) post-step with fixed sensor variance σ² ≈ 0.02 per coordinate. Belief variance shrinks toward sensor variance, not zero. The implementation also supports a *noiseless sanity mode* (σ² = 0) for regression testing — it verifies the apparatus behaves like a deterministic-observation case.

### D3 — Belief update rule

Predictive-coding update with prediction error, precision weighting, and a one-pass micro-step:

```
ε   = o − predicted(μ_pre)
Π·ε = ε / sensor_variance
μ_post = μ_pre + α · τ · Π·ε
```

Variational free energy is reported per tick: `F = ½ · mean(Π · ε²)`. Belief update fires for institutions in `:active` and `:paused` engagement states; only `:truncated` institutions freeze their beliefs (the agent stops observing them).

### D4 — Predictive forward model

The simulation's deterministic kernel is extracted into a pure function shared between two callers: the live step (the actual simulation run) and the agent's predictive forward model (used to score candidate actions). This *shared kernel pattern* is the architectural guarantee that the agent's predictions cannot drift from the simulation's actual behaviour — there is no parallel forward-model implementation to keep in sync.

### D5 — Hierarchical composition

Three-level conflict resolution structure:

1. **Population setup-budget** — the cost of bringing UKRN-S capabilities online per tick. Bands compete for this.
2. **Per-band agents** — each band selects a (capability-to-promote, facet-to-emphasize) candidate.
3. **Per-institution engagement-budget projection** — institutions truncate via `:budget-exhaust` when their own per-institution budget runs out.

The AIF agent's pragmatic EFE term must factor per-institution budget feasibility into its candidate scoring.

### D6 — Trace schema

Per-tick decision trace exported as a separate CSV alongside the trajectory output. Columns: tick, band, candidate id, capability promoted, facet emphasised, risk term, ambiguity term, budget-feasibility term, pattern-EFE term, total EFE, chosen flag, τ, F. Sufficient detail for an external reader to reconstruct what the agent did and why.

### D7 — Reusability

The implementation is UKRN-S-specific (no general-engine refactor). Architectural patterns the work surfaced are documented as named patterns in the architectural-pattern register the project maintains.

### D8 — Phasing

AIF apparatus first; (D, A, P) third-axis extension deferred to a possible follow-on release once the recipient-level evaluation wave produces data to anchor the P axis.

### D9 — Trace emission cadence

Trace emitted every tick for every (seed, config) combination the panel runner produces. The default headline panel run produces five trace files (one per scenario) of approximately 16,000 rows each (10 seeds × 20 ticks × bands × candidates).

### D10 — Multi-band promotion conflict and budget resolution

Earlier versions of the simulation contained a latent overshoot: each band's agent computed feasibility against the population's current capability state and budget independently, with the per-tick spend reset to zero per agent. Selected promotions across bands were applied as a union, so combined cost could exceed the per-tick setup budget. The v3 implementation resolves this with a sequential per-band scheduler that decrements the shared setup budget as each band's promotion is committed.

---

## 3. EFE term specification

Expected Free Energy decomposes into four terms, all computed against the *predictive* (D, A) distribution rather than the current state:

- **Risk term** — predicted distance from the design's preference state, including variance contribution. Rewrite covers both D and A axes (earlier version covered D only). Penalises both bias (predicted mean far from preference) and uncertainty (high predictive variance about whether we'll hit preference).
- **Ambiguity term** — predictive entropy of the next-state distribution under each candidate action. Favours information-gaining actions.
- **Budget-feasibility term** — penalises actions that would predictively cause institutions to truncate engagement via `:budget-exhaust`. The pragmatic floor under R5b.
- **Pattern-EFE term** — favours actions whose downstream pattern-firings are consistent with the predicted state.

The pattern-EFE term is built as a **dual R-1 / R-3 implementation**. R-1 is capability-gated (counts how many patterns fire under the candidate's resulting capability state). R-3 is a compound formulation defined over (D, A)-region semantics. The validation harness compares the two empirically on focus-group profile recovery, headline outcome, EFE-discrimination, and trajectory-class diagnostics. Both formulations are retained in the implementation so the comparison can be re-run as priors change.

The full G composition:

```
G(a) = λ_p · risk(a) + λ_e · ambiguity(a) + λ_b · budget_feasibility(a) + λ_pe · pattern_efe(a)
```

with action selection via softmax-with-abstain: if no candidate's EFE is meaningfully better than the no-promotion baseline, the agent declines to act rather than gambling.

---

## 4. Validation harness — eleven named properties

| ID | Property | Acceptance criterion |
|---|---|---|
| V1 | Variance shrinks under informative observations | `mean(var-D, var-A)` decreases monotonically (within Δ) over a 20-tick run for an institution with stable observations |
| V2 | Variance is bounded below by sensor variance | `var-D, var-A ≥ σ²_sensor − ε` for all institutions, all ticks |
| V3 | Prediction error decreases on average | `mean(|ε|)` over institutions and ticks decreases between halves of a run |
| V4 | Risk term reduces toward zero | The risk term for the *chosen* action falls over the simulation horizon under non-mismatch conditions |
| V5 | Ambiguity term is meaningful | Across candidates, ambiguity values span a non-trivial range (not all equal) |
| V6 | Focus-group profile recovery is preserved or improved | At least 9 of 10 empirical FG profiles land in the geometric cell matching their qualitative tag (matches the v2 baseline) |
| V7 | Lesion contrasts are qualitatively preserved | Evaluator lesion produces materially worse outcomes than baseline; RA lesion produces intermediate outcomes |
| V8 | Headline outcome stays in range | Multiplied count in [4, 8] of 16 across seeds (matches the v11 paper's quantitative claim) |
| V9 | Per-tick setup-budget conservation | Sum of committed promotion costs per tick ≤ setup-budget; no overshoots |
| V10 | Sensor-noise sensitivity | Trajectories degrade gracefully as σ²_sensor increases — no discontinuous behaviour |
| V11 | Per-institution budget feasibility | The agent's pragmatic EFE penalises actions that would predictively cause `:budget-exhaust` for any institution; observable in the trace |

All eleven are exercised by the test harness under `test/notebooks/`. The full run produces ~3,280 assertions over ~55 tests; 0 failures, 0 errors on a clean checkout.

---

## 5. Implementation status

The work is complete. Implementation files in the public repository:

| File | Role |
|---|---|
| `notebooks/ukrn_v3_belief.clj` | Belief state schema, predictive-coding update |
| `notebooks/ukrn_v3_kernel.clj` | Shared deterministic kernel |
| `notebooks/ukrn_v3_forward.clj` | Predictive forward model (calls the shared kernel) |
| `notebooks/ukrn_v3_efe.clj` | EFE term decomposition, softmax action selection with abstain |
| `notebooks/ukrn_v3_trace.clj` | Per-tick decision trace emission |

Test files:

| File | Coverage |
|---|---|
| `test/notebooks/ukrn_v3_belief_state_test.clj` | V1, V2 + schema invariants |
| `test/notebooks/ukrn_v3_belief_update_test.clj` | V3, status-gating semantics |
| `test/notebooks/ukrn_v3_kernel_test.clj` | Kernel determinism, pure-function laws |
| `test/notebooks/ukrn_v3_forward_test.clj` | Forward model = live kernel |
| `test/notebooks/ukrn_v3_efe_test.clj` | V4, V5 + term bounds |
| `test/notebooks/ukrn_v3_pattern_efe_test.clj` | R-1 vs R-3 dual build comparison |
| `test/notebooks/ukrn_v3_conflict_resolution_test.clj` | V9 + three-level conflict resolution |
| `test/notebooks/ukrn_v3_trace_test.clj` | Trace schema + per-tick consistency |
| `test/notebooks/ukrn_v3_integration_test.clj` | V6, V7, V8 + bit-equivalence regression |
| `test/notebooks/ukrn_v2_verification_test.clj` | Scenario invariants across the full pipeline |

The regression fixture at `test/fixtures/ho08_v11_headline_trajectory_v3_baseline.csv` guards against accidental drift in the live path. Any deliberate change to the headline trajectory output must be confirmed by regenerating that fixture via `scripts/regenerate_v3_baseline.clj`.

---

## 6. What this work explicitly does not do

- **Live operation (R10).** The simulation is a batch surface. The AIF apparatus runs to completion under stated priors and emits trace data and figures. There is no continuously running operator-facing loop. This is a deployment choice, not a completeness gap.
- **Dual-loop hyperparameter inference (R12).** Hyperparameters (preference priors, learning rates, EFE weights) are set by configuration. A second AIF loop treating them as hidden state would be a natural future extension; it is out of scope here.
- **Full hierarchical multi-agent composition (R11).** The three-level conflict resolution is a partial step in this direction. A fully hierarchical AIF composition (multiple agents with separate belief states acting on shared population state) is reserved for future extension.

---

## 7. Reading guide

For a reader picking up the simulation to understand what the AIF apparatus does:

1. Start with [`docs/architecture.md`](architecture.md) for the simulation's structural tour.
2. Read [`docs/aif-completeness.md`](aif-completeness.md) for the R1–R12 contract and what this implementation satisfies.
3. Use this document for the architectural decisions and validation properties the implementation reflects.
4. Read [`docs/feeding-new-data.md`](feeding-new-data.md) when you need to extend the model.

The source files in `notebooks/ukrn_v3_*.clj` carry per-namespace docstrings that summarise the same content at the code-comment level. The test files name each validation property at the test level so the V-ids in §4 above are searchable in the test source.
