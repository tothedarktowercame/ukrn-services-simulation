# Active Inference Framework: how we use it in this work

This note pins the Active Inference Framework (AIF) terminal vocabulary as instantiated for the UKRN Services simulation. It is the project-specific companion to the abstract terminal vocabulary in `~/code/futon5/docs/core-terminal-vocabulary.md`. The working paper refers to a few AIF terms (notably **precision** in the form of γ_A); this note explains what they mean here and where the implementation lives.

It is intended to keep the paper readable for a non-technical audience while preserving the option for a technical reader to follow the underlying machinery.

## The core loop in this domain

```
OBSERVABLES (o) ──► BELIEFS (μ) ──► POLICIES (π) ──► ACTIONS (a)
     │                   │               │                 │
     │                   ▼               ▼                 │
     │            EXPECTATIONS (C)  POLICY SELECTION       │
     │                   │               │                 │
     │                   └───────┬───────┘                 │
     │                           ▼                         │
     │                    FREE ENERGY (G)                  │
     │                                                     │
     └──────────────────── world dynamics ─────────────────┘
```

| Abstract concept | UKRN-S instantiation | Where in the code |
|---|---|---|
| **Observable (o)** | Per-institution `(D, A)` coordinates; T1 throughput; capability adoption; external `ext-state` flags (REF docs available, etc.) | `notebooks/ukrn_v3_trace.clj` (build-step-trace), `notebooks/ukrn_v2_runner.clj` |
| **Belief (μ)** | Per-institution posterior over `(D, A)` with variance — `mu_mean_D`, `mu_mean_A`, `mu_var_D`, `mu_var_A` | `notebooks/ukrn_v3_belief.clj` |
| **Expectation (C) / preferred** | Target outcome cells (Multiplied for engaged institutions); the design's intended trajectory shape | `notebooks/ukrn_v3_efe.clj` (priority-alignment-score) |
| **Policy (π)** | The agent's choice of which UKRN Services capabilities to bring online next | `notebooks/ukrn_v3_efe.clj` (v3-select-band-action) |
| **Action (a)** | The selected capability promotion; per-tick engagement decision per institution | `notebooks/ukrn_v2_engagement.clj`, `notebooks/ukrn_v2_dynamics.clj` |
| **Free Energy (G)** | Expected Free Energy combining ambiguity, risk, and pragmatic terms; softmax over candidate policies, with abstain when discriminability is low | `notebooks/ukrn_v3_efe.clj` |

## Precision (γ): inverse variance, weighted reliability

In standard AIF, **precision** appears as the inverse-variance scaling that says "how reliable is this signal?" High precision means the signal sharply constrains the model's beliefs; low precision means the signal is noisy and the model should weight it less.

Three precisions appear in this domain:

- **Belief precision** — the inverse of `mu_var_D` / `mu_var_A`. Belief variance starts at 0.04 (a moderate prior); evolves as observations arrive. Higher variance ≡ lower belief precision ≡ "the model is uncertain about this institution's coordinates".

- **Likelihood precision γ_A** — used in the IL-signal blending (§3.2 of the working paper). For each institution that responded to the 2025 ORP survey, we compute `γ_A(i) = n_i / (n_i + κ)` (Beta-style precision formula) where `n_i` is the number of survey respondents at institution `i` and `κ = 100` is a tunable pseudocount. The interpretation: a higher response rate is a higher-precision signal of that institution's open-research-practice state, so the IL signal for that institution is blended toward the survey-derived value more strongly. Code: `notebooks/ukrn_v2_substrate.clj` (IL-SIGNAL-PROJECTION-RULES), `scripts/ingest_orp_survey_2025.clj`.

- **Policy precision (implicit)** — the temperature parameter in the softmax over candidate policies. Higher policy precision ≡ the agent commits more sharply to its preferred policy; lower precision ≡ exploration. Code: `notebooks/ukrn_v3_efe.clj` (softmax and abstain logic).

The "γ_A" notation used in the working paper specifically denotes the **likelihood precision** of survey-derived IL signals.

## The recursive self-attention loop (Theme 2)

A meta-monitor watches three trace signals (`notebooks/ukrn_v3_meta.clj`):

- Rolling **abstain rate** — agent abstaining for many consecutive ticks indicates it can't discriminate among policies.
- **Belief variance trajectory** — sustained-high variance indicates the model is unsure; collapsed variance against ongoing surprise indicates over-confidence.
- **Free-energy floor** — sustained F above a ceiling indicates the observation model is misspecified.

Calibrated thresholds (`scripts/calibrate_meta_thresholds.clj`) were derived from historical trace data so that *stressed* configurations (e.g. institutional-locus runs) trigger the meta-monitor while *baseline* runs do not. When a trigger fires, an `:r-a-attention` capability activates, *relaxing the ambiguity-damping* term in the EFE for the affected institution on the next tick. This is the AIF analogue of "the modeller decides to re-examine assumptions" — except the model itself initiates it.

This closes a recursive loop: the modeller's instrument (the meta-monitor) acts on the modeller's belief state.

## What we are *not* claiming about AIF

This project uses AIF as a *modelling vocabulary* and a *predictive forward model*. We are not claiming neural-mechanistic plausibility for the institutional actors. The Markov-blanket structure (per `annotations-v12.edn :system`), the precision-weighted observation blending, and the EFE-driven policy selection are organisational choices made because they give us a tractable, auditable, learning-system-shaped simulation — not because UK research institutions are *literally* AIF agents.

## Further reading

- Abstract terminal vocabulary: `~/code/futon5/docs/core-terminal-vocabulary.md`
- AIF completeness criteria as applied to this project: `docs/aif-completeness.md`
- Project architecture (broader): `docs/architecture.md`
- Four-tier model fidelity (the (D, A, P) extension direction): `docs/tech_note_v11_four_tier_model_fidelity.md`
