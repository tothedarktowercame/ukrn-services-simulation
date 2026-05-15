# Architecture

*A brief tour of the simulation's structure for readers who want to know what's where without reading the full codebase.*

The simulation has two layers and three classes of namespace.

## Two layers

**1. The deterministic dynamics core (the kernel).** For each tick, given the current population state and the actions UKRN-S takes, the kernel computes the next population state — NPT factor updates, T1 throughput accumulation, mode classification, budget debits, belief updates. The kernel is a pure function: same input, same output. No randomness, no side effects.

**2. The Active Inference agent.** For each tick, the agent observes the population's current state, maintains beliefs about per-institution `(D, A)` coordinates with explicit uncertainty, and scores candidate capability roll-outs via Expected Free Energy (EFE). The agent's roll-out choice is then fed back into the kernel as the action for the next tick.

The same kernel function is called from two places: the *live step* (the actual simulation run) and the *predictive forward model* (what the agent uses to score candidate actions before choosing one). One implementation, two callers. This is the **shared kernel pattern**, and it matters because it means the agent's predictions never drift from what the simulation actually does — there is no separate forward-model implementation to keep in sync.

## Three classes of namespace

```
notebooks/
├── ukrn_v2_*.clj    Substrate, dynamics, engagement, runner — the v2 base
│                    that v3 builds on without replacing.
│
├── ukrn_v3_*.clj    AIF apparatus — belief state, kernel, forward model,
│                    EFE terms, trace emission.
│
└── ukrn_working_paper.clj, ukrn_wp_supplement.clj
                     Top-level entry points for paper-facing renders.
```

### v2 substrate (the base)

| Namespace | Role |
|---|---|
| `ukrn_v2_substrate.clj` | Static structure: load EDN priors, capability specs, NPT factor schema, T1 → D normalisation, A-projection. No dynamics. |
| `ukrn_v2_dynamics.clj` | The v2 dynamics: capability transitions, pattern firing under capability gating, hierarchical policy selector. Substantially superseded by v3 for the AIF apparatus, but still the source of truth for capability spec lookup and lever-effect computation. |
| `ukrn_v2_engagement.clj` | Path-integral willingness-to-pay computation against competitor coverage. |
| `ukrn_v2_runner.clj` | Multi-seed orchestration. The entry point most scripts call. |
| `ukrn_v2_analysis.clj` | Cross-seed aggregation, mode-cell tallying. |
| `ukrn_v2_contracts.clj` | Malli schemas for population-state and tick-level data structures. |

### v3 AIF apparatus

| Namespace | Role |
|---|---|
| `ukrn_v3_belief.clj` | Belief state schema (μ, Π per institution), predictive-coding belief update, status-gated update logic. |
| `ukrn_v3_kernel.clj` | The deterministic kernel — the shared function called by both live step and forward model. |
| `ukrn_v3_forward.clj` | The agent's predictive forward model: project candidate actions through the kernel under the agent's current beliefs. |
| `ukrn_v3_efe.clj` | Expected Free Energy decomposition — risk, ambiguity, budget-feasibility, pattern-EFE terms. The softmax-with-abstain policy selector. |
| `ukrn_v3_trace.clj` | Per-tick decision trace emission. The decision log that makes roll-out choices auditable. |

### Top-level entry points

| Namespace | Role |
|---|---|
| `ukrn_working_paper.clj` | Working-paper supporting notebook. |
| `ukrn_wp_supplement.clj` | Supplementary materials notebook. |
| `t1_synthetic.clj` | Synthetic T1 NPT generator (sensitivity prior, until the real T1 NPT survey lands). |

## Data flow per tick

```
                       ┌──────────────────────────────┐
                       │  Population state at tick t  │
                       └──────────┬───────────────────┘
                                  │
                                  ▼
                    ┌──────────────────────────────┐
                    │  Agent observes (D_i, A_i)   │
                    │  for each institution i      │
                    └──────────┬───────────────────┘
                               │
                               ▼
                   ┌────────────────────────────────┐
                   │  Belief update (μ, Π)          │      ← ukrn_v3_belief
                   │   — only for active+paused;    │
                   │     truncated freeze beliefs   │
                   └─────────┬──────────────────────┘
                             │
                             ▼
            ┌──────────────────────────────────────────┐
            │  Enumerate candidate capability roll-outs│
            │  (the action set for this tick)          │
            └─────────┬────────────────────────────────┘
                      │
                      ▼
       ┌──────────────────────────────────────────────────┐
       │  For each candidate:                             │
       │    - project forward via kernel under beliefs    │  ← ukrn_v3_forward
       │    - score: risk + ambiguity + budget + pattern  │  ← ukrn_v3_efe
       └─────────┬────────────────────────────────────────┘
                 │
                 ▼
       ┌──────────────────────────────┐
       │  Softmax(-EFE) → action OR   │
       │  abstain (if all worse than  │
       │  doing nothing)              │
       └─────────┬────────────────────┘
                 │
                 ▼
       ┌──────────────────────────────┐
       │  Live step: apply action via │  ← ukrn_v3_kernel (same fn as forward)
       │  the same kernel             │
       └─────────┬────────────────────┘
                 │
                 ▼
       ┌──────────────────────────────┐
       │  Emit trace row for tick t   │  ← ukrn_v3_trace
       └─────────┬────────────────────┘
                 │
                 ▼
       ┌──────────────────────────────┐
       │ Population state at tick t+1 │
       └──────────────────────────────┘
```

## Where the EDN files plug in

- `assumptions-v3.edn` is loaded once at namespace-load time by `ukrn_v2_substrate.clj`. It carries: T1 → D normalisation parameters, A-projection shape, NPT factor schema, NPT-axis assignment (which factors are D-side, A-side, shared), pattern definitions, institutional profiles (T3 NPT scores + T1 throughput baselines + observed-mode tags), the synthetic-population spec, and the lever-effect table.
- `assumptions-v3a.edn` carries synthetic T1 NPT scores for sensitivity exploration. Loaded only by `notebooks/t1_synthetic.clj` and downstream projection-comparison work; not by the main simulation runner.

Capability specs themselves (UKRN-S's ten capabilities and the five institutional capabilities) are not in the EDN — they live as Clojure data literals in `ukrn_v2_substrate.clj` (`ukrns-capabilities` and `institutional-capabilities` defs). This is deliberate: the cost numbers and dependency structure are model-design specifications, not empirical priors.

## Tests

The test layout mirrors the namespaces:

```
test/
├── notebooks/
│   ├── ukrn_v2_verification_test.clj     v2-level invariants: mode coverage,
│   │                                     lesion-pattern recovery, seed-stability
│   ├── ukrn_v3_belief_state_test.clj     Belief state schema + initialisation
│   ├── ukrn_v3_belief_update_test.clj    Predictive-coding update, status-gating
│   ├── ukrn_v3_kernel_test.clj           Kernel determinism + pure-function laws
│   ├── ukrn_v3_forward_test.clj          Forward model = live kernel
│   ├── ukrn_v3_efe_test.clj              EFE term properties + bounds
│   ├── ukrn_v3_pattern_efe_test.clj      R-1 vs R-3 pattern-EFE dual build
│   ├── ukrn_v3_conflict_resolution_test.clj  Three-level budget conflict resolution
│   ├── ukrn_v3_trace_test.clj            Trace emission schema + per-tick consistency
│   └── ukrn_v3_integration_test.clj      End-to-end: bit-equivalent baseline,
│                                         v3 actions discriminate from v2
└── fixtures/
    └── ho08_v11_headline_trajectory_v3_baseline.csv   Bit-equivalence regression
```

The slowest single test is `scenario-invariants` in `ukrn_v2_verification_test.clj`, which runs four multi-seed full-config simulations end-to-end. It dominates the ~16-minute wall-clock of the full harness. The `scripts/test_complement.clj` runner skips it (and two integration tests) for fast inner-loop work; `scripts/test_with_progress.clj` is the canonical signoff runner.

## What the architecture deliberately does *not* do

- **No online learning.** The agent maintains beliefs over the simulation horizon, but there is no across-run weight update. Re-running with refreshed priors is the mechanism for incorporating new data — see `feeding-new-data.md`.
- **No multi-step planning lookahead.** EFE is computed one step ahead. Multi-step rollouts were scoped and rejected on cost/benefit grounds at the v3 design phase.
- **No hierarchical-agent composition across institutions.** Each institution has its own (D, A) belief but the population-level policy is selected once per tick from a single agent's view. The hierarchical structure (R11 in `aif-completeness.md`) is reserved for future extension.

These exclusions are noted because they constitute the boundary between this simulation and the kind of multi-year live-operation tool the design's recommended five-role configuration would eventually need. The current scope is *batch simulation under stated priors*, not *live operation against streaming evidence*.
