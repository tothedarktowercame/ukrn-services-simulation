# Feeding new data into the model

*A guide for updating the simulation as new measurements come online.*

The simulation is a Bayesian instrument: it carries beliefs about per-institution operational state, updates them against observations, and projects forward under a stated set of priors. As new data arrives — quarterly trainee counts, a fresh focus-group wave, the long-pending T1 NPT survey — most updates are **configuration changes**, not code changes: edit the priors, re-run, observe how the trajectories shift.

A smaller set of changes are **model extensions** — new observation channels, new EFE terms, new dynamics. Those touch code, and the design's Researcher-Advisor role is the one conventionally positioned to lead that work (pattern induction, verification harness, simulation maintenance). The last section of this document distinguishes the two cases and points at the engineering surfaces.

---

## What lives where

| Data | File | Update frequency |
|---|---|---|
| Per-institution cumulative T1 throughput (delivery axis) | `assumptions-v3.edn :institutions [* :t1-cumulative]` | Quarterly |
| Per-institution baseline quarterly throughput rate | `assumptions-v3.edn :institutions [* :t1-quarterly-baseline]` | Quarterly or as needed |
| Per-institution T3 NPT factor scores (architecture axis) | `assumptions-v3.edn :institutions [* :npt]` | When a new T3 focus-group wave lands |
| T1 → D normalisation parameters | `assumptions-v3.edn :t1-normalisation` | Rare; only if the saturation behaviour needs retuning |
| A-axis projection shape (`:min` vs `:mean`) | `assumptions-v3.edn :a-projection :shape` | Rare; sensitivity exploration |
| Pattern definitions (gates, supports) | `assumptions-v3.edn :pattern-model :patterns` | Rare; NPT-theoretical work |
| UKRN-S capability specs (costs, dependencies, depth gradients) | `notebooks/ukrn_v2_substrate.clj` (`ukrns-capabilities` def) | When design or pricing model changes |
| Synthetic T1 NPT scores (sensitivity prior) | `assumptions-v3a.edn` | When the real T1 NPT survey lands and replaces this |

The general principle: the empirical numbers live in EDN, the design specifications and dynamics live in Clojure source.

---

## Common task 1: refresh quarterly T1 counts

This is the most frequent update. The "Submit Your T1 Numbers" sheet produces a quarterly running total per institution; the simulation reads cumulative T1 throughput on the delivery axis via a hyperbolic normalisation.

For each institution whose count has changed, edit `assumptions-v3.edn`:

```clojure
{:id :fg1-p1
 :label "FG1-P1"
 :institution-name "King's College London"
 :t1-cumulative 262           ; <-- update this
 :t1-quarterly-baseline 44    ; <-- and optionally this if recent quarters show a different rate
 ...}
```

`:t1-cumulative` is the institution's running total of T1 trainees from programme start through the most recent quarter for which numbers are in. `:t1-quarterly-baseline` is the expected per-quarter throughput rate, used as the institution's tick-level baseline before any UKRN-S capability multipliers apply.

After editing, re-run the test harness to confirm the change is internally consistent, then regenerate the regression baseline if you intend to use the new numbers as the canonical reference point (see [Re-running the simulation](#re-running-the-simulation) below). The `:computed-da-at-tick0` annotation in the EDN is informational — if you want it to stay current you can re-derive it from the substrate's `t1-to-d` and `realised-a-from-npt` and edit by hand, but no code reads it.

The model has no opinion about what counts as a "quarter" beyond tick = 1 quarter; if you're feeding monthly data, aggregate to quarters before updating.

---

## Common task 2: refresh T3 NPT factor scores

This applies when a new T3 (trainer) focus-group wave runs under ethics and produces new qualitative material, which is then scored against the NPT factor schema (sixteen factors across coherence / cognitive participation / collective action / reflexive monitoring).

The scoring rubric is documented in §3 of the companion paper; the numerical levels are:

```
++ = 0.9, + = 0.7, ± = 0.4, - = 0.2, -- = 0.05, ? = 0.4
```

For each institution whose qualitative profile has been re-scored, edit the institution's `:npt` map:

```clojure
{:id :fg2a-p1
 :label "FG2A-P1"
 :npt-rescore-from-v2 {:relational-integ [0.7 0.4]  ; <-- record old → new for audit
                       :note "Reason for rescore..."}
 :npt
 {:differentiation 0.4
  :communal-spec 0.2
  :individual-spec 0.4
  ; ... fifteen more factors ...
  :reconfiguration 0.4}
 ...}
```

The `:npt-rescore-from-v2` map is convention, not enforced — but keeping the audit trail in the EDN means a future reader can reconstruct which scores changed and why without going back to git history. The rescore rationale belongs in the companion paper or a tech note.

If a new institution appears in the focus-group wave, follow [Adding a new institution](#adding-a-new-institution) below.

---

## Common task 3: bring T1 NPT data online when the survey lands

The T1 NPT survey carries ethics approval (KCL MRA-23/24-42968) but has not yet been administered at the time of this release. The simulation is set up to consume it as soon as it does.

Until then, `assumptions-v3a.edn` carries **synthetic** T1 NPT scores for sensitivity exploration; see `notes_v12_synthetic.md` for how the synthesis was constructed. The synthetic data is *not* a substitute for the survey — it's a placeholder that lets the architecture-side sensitivity work proceed.

When the real T1 NPT data lands:

1. Replace the `:institutions [* :t1-npt]` entries in `assumptions-v3a.edn` with the empirical scores (one map per institution, sixteen NPT factors using the scoring key above).
2. Remove or repurpose the `:t1-synthesis-spec` block (it documented how the synthetic data was generated; with real data it becomes archival).
3. If you want T1 NPT to feed into the projection alongside T3 NPT — rather than just sit as a sensitivity-check prior — that is a **model extension** (see [Model extension](#model-extension-researcher-advisor-territory) below): the projection currently uses T3 NPT only, and integrating T1 NPT requires deciding how the two evidence streams combine (e.g. weighted average, separate ε channel, or as a P-axis third dimension as scoped in `tech_note_v11_four_tier_model_fidelity.md`).

The simulation does *not* automatically reweight when new data arrives — re-running it against the updated priors is what produces the refreshed predictions. The Bayesian framing makes this clean: the priors change, the agent's beliefs update against the new observations, and the trajectories shift accordingly. No retraining loop, no fit-validate cycle.

---

## Common task 4: add a new institution

Append a new map to the `:institutions` vector in `assumptions-v3.edn`. At minimum:

```clojure
{:id :fg4-a
 :label "FG4-A"
 :description "..."
 :observed-mode :absorbed       ; one of :multiplied :absorbed :latent :mismatch
 :institution-name "..."
 :t1-source :transcript-aligned ; or :assigned-by-narrative-bucket
 :t1-cumulative 0
 :t1-quarterly-baseline 0
 :npt {:differentiation 0.4
       ; ... all sixteen NPT factors ...
       :reconfiguration 0.4}}
```

`:computed-da-at-tick0` is optional and informational. `:retag-from-v2` is only relevant when changing an existing institution's observed-mode tag.

If you're adding a synthetic institution rather than one with focus-group provenance, the convention is to add it to `:synthetic-population :anchor-institutions` and let the simulation generate its NPT vector by sampling and perturbation rather than coding it by hand. See the `:synthetic-population` block in `assumptions-v3.edn` for the pattern.

The simulation will pick up the new institution automatically — population size is read, not hard-coded — but verify by running:

```bash
clojure -Sdeps '{:paths ["test" "." "src" "resources" "scripts"]}' \
        -M -m scripts.test-with-progress
```

The `scenario-invariants` test asserts coverage of all four operational modes across the population; if your addition shifts the distribution materially, that test will tell you.

---

## Common task 5: change UKRN-S capability specs

Capability specs (costs, dependencies, depth gradients, entry conditions, priority profiles) live in `notebooks/ukrn_v2_substrate.clj` in the `ukrns-capabilities` def. To change them, edit the Clojure source — not the EDN.

This is a relatively rare change. Cost numbers are the most likely to move (e.g. when the financial model in §4.3 of the paper is rerun against fresh consulting-rate assumptions). To update a capability's setup cost:

```clojure
{:id :cross-institutional-analysis
 ...
 :cost {:setup 15 :maintenance-per-tick 3}}  ; <-- edit these numbers
```

Capability *additions* and *removal* are model extensions, not configuration changes. Adding a capability means deciding its dependencies, its priority profile across the eight competing-priority dimensions, and its expected effect on the institutional-priority computation. That is Researcher-Advisor work.

---

## Re-running the simulation

After any of the above updates, the recommended sequence is:

```bash
# 1. Full test harness — confirms no internal invariants have broken.
clojure -Sdeps '{:paths ["test" "." "src" "resources" "scripts"]}' \
        -M -m scripts.test-with-progress

# 2. Headline + lesion panel CSVs — produces the trajectory data Figures 1 and 2 are built from.
clojure -M -m scripts.run-v11-panels

# 3. Figure rendering.
python3 scripts/render_v11_figures.py        # Figure 2 (lesion panels)
python3 scripts/render_v3_sanity_figure.py   # Figure 1 (per-institution trajectories)
```

If the full harness has 0 failures and 0 errors, the change is internally consistent. The trajectory CSVs and rendered figures show how the new data shifts the predicted outcomes.

**If you want the new numbers to become the canonical regression baseline**, regenerate the fixture deliberately:

```bash
clojure -Sdeps '{:paths ["test" "." "src" "resources" "scripts"]}' \
        -M -m scripts.regenerate-v3-baseline
```

This rewrites `test/fixtures/ho08_v11_headline_trajectory_v3_baseline.csv` and the bit-equivalence regression test will then treat the new numbers as the reference. **Only do this when the change is deliberate** — the regression test exists precisely to catch accidental drift, so blindly regenerating it defeats the purpose.

For Clay-based notebook exploration, the notebooks in `notebooks/ukrn_v2_*.clj` and `notebooks/ukrn_v3_*.clj` can be rendered with `scripts/render-v2.clj` or via your editor's Clay integration; that path is for exploratory work rather than the headline figures.

---

## Model extension (Researcher-Advisor territory)

Some kinds of changes are not configuration updates but **extensions to the model itself**. These are the cases the design's Researcher-Advisor role is positioned to lead — pattern-induction, verification-harness, and topic-faceted-specialism capabilities are precisely the engineering surfaces the Researcher-Advisor maintains.

The most likely extension cases over the next few years:

**1. Adding a third axis (P, or Practice).** The current model is two-dimensional (Delivery × Architecture). `tech_note_v11_four_tier_model_fidelity.md` scopes a P-axis extension that would distinguish strategy / workflow / practice levels. This requires changes to: the population state schema (a new coordinate per institution), the projection (a new pattern set that produces P from NPT factors), the EFE term that penalises distance from preference state (a third dimension), and the dynamics core (a P-update rule per tick). Single-coordinate extension is tractable; the work is in deciding the projection function and the preference state, not the plumbing.

**2. Integrating T1 NPT as a real evidence channel.** If T1 NPT data is to feed projection (not just sit as a sensitivity prior), the architecture-axis projection function needs a decision: does T1 NPT combine with T3 NPT in a weighted average, does it feed a separate ε channel, or does it project to a different axis (P)? Each choice has downstream consequences for the EFE pattern-firing terms, which currently assume one architecture coordinate.

**3. New EFE terms.** The current Expected Free Energy decomposes into risk + ambiguity + budget-feasibility + pattern-firing terms. New terms are added in `notebooks/ukrn_v3_efe.clj`. The convention is: each EFE term has its own pure function with a documented input/output contract, an experimental variant (so the marginal contribution can be measured), and a regression test that asserts the term's value is in the expected range for canonical scenarios. See `handoffs/v3_runner/HO-06_pattern_efe_dual_build.md` for the R-1 vs R-3 dual build that established the pattern-EFE term.

**4. New observation channels.** The current observation schema produces tick-level scalar observations of (D, A) for each institution. New observation channels (e.g. recipient-level evaluation outputs from the WP09 indicators track, when they exist) require: an extension to the observation schema, an extension to the belief update to consume the new channel, and a precision parameter that says how informative the new channel is relative to the existing ones. The predictive-coding update structure is set up to consume additional channels without redesign.

**5. New dynamics.** Changes to how T1 throughput accumulates per tick, how budget is consumed, how engagement-status transitions work — these touch `notebooks/ukrn_v3_kernel.clj`, which is the simulation's deterministic kernel. The **shared kernel** pattern is important here: the same kernel function is called by the live simulation step *and* by the agent's predictive forward model, so any kernel change must be made in one place and propagates to both callers correctly. The test harness's `v3-headline-trajectories-remain-bit-equivalent-to-baseline` test guards against unintended kernel drift.

For each of these, the convention is to scope the work in a tech note first (the engineering surfaces and design decisions get exposed in writing before any code is touched), break it down into a set of handoffs with explicit acceptance criteria, and validate each handoff against the full test harness before signoff. The pattern is documented in `handoffs/v3_runner/README.md`.

---

## What this Bayesian framing buys

Two things, both load-bearing for the design's "learning system" claim.

**Updates compose.** Quarterly T1 numbers come in, a focus-group wave lands, the T1 NPT survey runs, the indicators track produces its first recipient-level outputs. Each can be integrated independently of the others — change the priors, re-run, see what shifts. There is no model retraining step, no train/validate split. The agent's beliefs simply update against whatever new evidence is in scope.

**Uncertainty is auditable.** The agent doesn't claim point predictions; it carries variance per institution and propagates it through the EFE scoring. When new data tightens that uncertainty (sharper observations, more institutions to compare against), the design's roll-out choices become correspondingly more confident. When new data widens it (an institution behaves in a way the priors didn't anticipate), the agent's choices become more exploratory. The per-tick decision log makes both visible.

The model does not claim to predict the future exactly. It produces a set of trajectories under stated assumptions, and the assumptions are explicit enough that varying them — or replacing them with fresh evidence as it accumulates — is a tractable exercise rather than a fundamental redesign.
