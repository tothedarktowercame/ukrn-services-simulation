# Implementation plan: v12a-driven model upgrades

Two thematic upgrades follow from the v12a reviewer-comment pass on the
working paper (`/home/joe/npt/working-paper/UKRN_WP_draft_v12a.md`).
Theme 1 lands first; Theme 2 reads structure that Theme 1 creates.

Each handoff below is intended to be passed to a coding agent (Codex /
Agency / etc.) as a self-contained task. Each names files, change
points, and acceptance criteria. Where a change will likely break the
bit-equivalence regression test, that is called out explicitly — the
fixture refresh is a deliberate act (see
`docs/feeding-new-data.md:167-174`).

## Theme 1: High-fidelity evaluation

### Handoff 1.0 — Ingest 2025 ORP survey + wire into IL projection

**Goal.** Ground the IL projection in real per-institution survey data
from the 2025 UKRN ORP Open Research Programme Survey
(`/home/joe/ORP-survey-2025/`), while leaving the focus-group / NPT
architecture-side anchoring (`assumptions-v3.edn`) untouched. The
result is a **triangulation**: focus-group NPT anchors the (D, A)
plane; survey data anchors the IL channels (handoff 1.1's structure).

**Theoretical framing.** Response rate maps onto **likelihood
precision γ_A** in AIF terminal-vocabulary terms — high response rate
= high-precision signal for that institution. Encoded via a Beta-style
precision formula `γ_A(i) = n_i / (n_i + κ)`. Response rate also
serves as a substantive feature of IL engagement.

**Inputs.**
- `/home/joe/ORP-survey-2025/data/ukrn_survey_2025_all.csv` (per-respondent)
- `/home/joe/ORP-survey-2025/data/_inst_data.csv` (per-institution n)
- `/home/joe/ORP-survey-2025/codebooks/` (column documentation)

**Aggregation.** Per-institution Awareness / Use aggregates use a
two-level weighted mean: first per-practice within institution, then
re-weighted by full-population means of each practice (a proxy for
sector relevance implicit in the data). The Awareness–Use *gap* feeds
`:to-tm :delivery-readiness` multiplicatively, with a baseline
`curiosity_floor = 0.2` so closing the gap does not zero out
willingness to train on new practices.

**Per-channel survey contribution.**
- `:to-evaluator` (researcher-perspective evidence) — *strongly fed*
  by survey (Use aggregate, practice observability, response rate).
- `:to-tm` (training receptiveness) — *partially fed* (Awareness
  aggregate, gap + curiosity floor; `:attendance-signal` stays
  synthetic).
- `:to-convener` (sector posture) — *no survey contribution*; stays
  fully synthetic.

**Blending.** `v_final = γ_A(i) · v_survey + (1 - γ_A(i)) ·
v_synthetic` per channel. Institutions outside the survey's 20 get
γ_A = 0 ⇒ fully synthetic (preserves bit-equivalence outside the
survey set). An `ext-state` flag (suggested `:use-survey-priors?`)
gates the entire survey path so the default behaviour remains
identical to handoff 1.1.

**Files.**
- New: `scripts/ingest_orp_survey_2025.clj` (deterministic ingestion).
- New: `assumptions-v4-survey.edn` (the output data file, sitting
  alongside `assumptions-v3.edn` — neither overwrites the other).
- Modify: `notebooks/ukrn_v2_substrate.clj` (extend IL projection
  with optional survey blending).
- Modify: `notebooks/ukrn_v2_contracts.clj` (schemas for the new
  EDN structure).
- Modify: `test/notebooks/ukrn_v2_verification_test.clj` (or new test
  file) — determinism + blending boundary cases.

**Acceptance.**
- Deterministic ingestion (re-run ⇒ bit-identical EDN).
- Bit-equivalence regression preserved when `:use-survey-priors?` is
  false (the default).
- Blending boundary cases verified: γ_A = 1 ⇒ pure survey, γ_A = 0 ⇒
  pure synthetic, intermediate γ_A interpolates linearly.
- Institution-name mismatches surfaced explicitly, not silently
  papered over.

---

### Handoff 1.1 — IL signal: populate

**Goal.** Make Institutional Leads emit a structured signal as part of
their per-tick state.

**Files.**
- `notebooks/ukrn_v2_dynamics.clj` — `step-institution` (L564-657).

**Change.** Add an `:il-signal` field to each institution's per-tick
state. Populate as `{:to-tm ... :to-evaluator ... :to-convener ...}`
derived from current NPT factors and `:inst-capabilities`:
- `:to-tm` carries delivery-scheduling context (e.g. local capacity
  and attendance-decision signals).
- `:to-evaluator` carries local-evaluation evidence (the institution's
  own NPT-side observations).
- `:to-convener` carries sector-level institutional signals (REF SPRE
  posture, RDM/REF-cycle context).

The specific projections from NPT-factor / capability state into each
channel are a modelling choice; document them in code comments and
make them table-driven so they're easy to tune later.

**Acceptance.**
- `:il-signal` is present on every institution-state for every tick.
- Existing tests pass. If the bit-equivalence regression breaks because
  the institution-state shape changed, document the fixture refresh
  rather than silencing the test.

---

### Handoff 1.2 — IL signal: consume

**Goal.** Route the IL signal through engagement-step into the
scorers.

**Files.**
- `notebooks/ukrn_v2_engagement.clj` — `engagement-step` (L55-70).
- `notebooks/ukrn_v3_efe.clj` — `risk-term-v3` (L132-148);
  `priority-alignment-score`.

**Change.** Aggregate per-channel signals from the population in
`engagement-step` before `efe/v3-select-band-action`. Parameterise
`risk-term-v3` to optionally consume the routed signals. When no
signals are routed, the scorer's behaviour must be unchanged.

**Acceptance.**
- With no IL signals routed, output is bit-equivalent to the current
  baseline (proves the new code path is opt-in).
- A new test asserts that with IL signals routed, scorer output
  reflects them — same priors, different routed signals ⇒ different
  G.

---

### Handoff 1.3 — Network effect: institutional eval-loops actually
fire

**Goal.** Make `:in-flight-eval-loops-inst` produce a network-level
effect when adopted by ≥N institutions.

**Files.**
- `notebooks/ukrn_v2_dynamics.clj` — `a-side-lever-effectiveness`
  (L191-211); `design-multiplier` (L233); `step-institution`.

**Change.** Add a transition rule in `step-institution`: when ≥N
institutions have `:in-flight-eval-loops-inst` at depth ≥1, raise
`a-side-lever-effectiveness` (or feed a positive term into
`design-multiplier`). The threshold N is a tunable parameter via
`ext-state`.

**Acceptance.**
- New test: when M institutions enable the capability with M ≥ N,
  A-side lever effectiveness rises measurably. With M < N, no effect.
- Existing baseline behaviour preserved when no institutions have the
  capability (initial state).

---

### Handoff 1.4 — Cadence parameterisation

**Goal.** Make evaluation cadence configurable.

**Files.**
- New: `notebooks/ukrn_v3_evaluator.clj`.
- `notebooks/ukrn_v2_runner.clj` — `run-one-seed` (L61-73).
- `notebooks/ukrn_v2_engagement.clj`.

**Change.** Create the new namespace. Move evaluation-firing
decisions into it. A config of `:eval-cadence` controls when
`efe/v3-select-band-action` (or a new sub-call) is invoked:
- `:per-quarter` — current behaviour (every tick).
- `:per-course` — triggered by per-tick T1 throughput delta exceeding
  a threshold.
- `:per-trainee` — triggered by any ΔT1 ≥ 1.
- `:aperiodic` — triggered by belief-variance spikes above a
  threshold.

**Acceptance.**
- `:per-quarter` config is bit-equivalent to current baseline.
- Other cadences produce visibly different trajectories. Tests assert
  inequality (not specific values), so the test does not need refresh
  every time scoring tweaks land.

---

### Handoff 1.5 — Locus parameterisation

**Goal.** Make evaluation locus configurable.

**Files.**
- `notebooks/ukrn_v3_evaluator.clj` (extending from 1.4).
- `notebooks/ukrn_v3_efe.clj`.

**Change.** Refactor the single `efe/v3-select-band-action` into a
configurable set of "evaluators", each with their own
`(observation-filter, scoring-fn)` pair. Sum into a composite G; the
existing softmax/abstain (`ukrn_v3_efe.clj:283-300`) operates over the
composite. Configurable loci:
- `:ukrn-s-central` (the single evaluator, current behaviour).
- `:institutional` (per-institution evaluators contributing to a
  shared scoring).
- `:trainer` (per-trainer evaluator surface).
- `:trainee` (recipient-level evaluator surface; if no T1 data is
  available, this is a no-op).
- Composites, e.g. `:ukrn-s-and-institutional`.

**Acceptance.**
- `:ukrn-s-central` is bit-equivalent to current behaviour.
- `:institutional` config produces visibly different trajectories
  from `:ukrn-s-central` on the same seeds.

---

### Handoff 1.6 — Figure 3 sweep + plotting

**Goal.** Generate the comparison panels that become Figure 3 in the
paper. Shape analogous to Figure 2's lesion comparison.

**Files.**
- `scripts/run_v11_panels.clj` — `panel-configs` (L111-160; the
  existing `EVAL-DISABLED` config at L122 is the shape).
- Plotting scripts in the same panels chain.

**Change.** Append panel-configs entries for the new evaluation
configurations. Suggested panels:
- Quarterly + UKRN-S-central baseline (reproduces the §4.1 design
  trajectory; the reference point).
- Per-course + UKRN-S-central.
- Per-quarter + institutional.
- Per-quarter + trainer.
- Per-quarter + composite (UKRN-S + institutional).

Run the sweep over the same ten-seed envelope used for Figures 1 and 2.
Produce `ukrn_v3_evaluation_configurations.png` (or similar) with
panel layout matching Figure 2.

**Acceptance.**
- Figure 3 PNG exists in repo root.
- Per-config trajectory CSVs exist alongside, named consistently with
  Figure 1 / Figure 2 CSVs.

---

## Theme 2: Escher-like self-extension

### Handoff 2.1 — Passive meta-monitor read of historical traces (calibration)

**Goal.** Before any wiring, calibrate meta-monitor thresholds against
existing trace data.

**Files.**
- Read-only against existing trace CSVs (`v2_*_v3_trace.csv` and
  v3-era equivalents).
- New: `scripts/calibrate_meta_thresholds.clj`.

**Change.** A script that ingests historical trace CSVs and computes
per-run statistics for the three trigger surfaces already emitted by
`build-step-trace` (`ukrn_v3_trace.clj:34-49`):
- Abstain rate (rolling window of `abstain?` from `ukrn_v3_efe.clj:283-300`).
- Belief-variance trajectory (`:var-D`, `:var-A` from `ukrn_v3_belief.clj:33-39`).
- Free-energy floor (`free-energy` from `ukrn_v3_belief.clj:42-51`).

Output: a calibration report listing, for each existing run
(Figure 1, Figure 2 lesion variants, etc.), the ticks at which each
candidate trigger criterion *would have* fired under several candidate
threshold values.

**Acceptance.**
- Calibration report exists as a tabulated output (CSV + summary).
- The Evaluator-disabled lesion (Figure 2, top-left) produces at least
  one triggered criterion under reasonable thresholds; the baseline
  run (Figure 1) does not, or fires only sparsely.
- The recommended threshold set is written into the calibration report
  for Handoff 2.2 to consume.

---

### Handoff 2.2 — Meta-monitor namespace

**Goal.** Implement the meta-monitor as live code reading the trace
stream.

**Files.**
- New: `notebooks/ukrn_v3_meta.clj`.
- Integration: `notebooks/ukrn_v2_engagement.clj:69` (where step-trace
  is attached).

**Change.** Define meta-monitor functions:
- `rolling-abstain-rate` over a configurable window.
- `belief-variance-trajectory-monitor` (detects rising or collapsed
  variance).
- `free-energy-floor-watch` (detects sustained F above a ceiling).

Each consumes the trace stream emitted via `::trace/step-trace` and
emits `:r-a-trigger {:reason :abstain-rate-high|:variance-rising|
:variance-collapsed|:f-above-ceiling :tick N :details {...}}` into
`ext-state` under key `:r-a-attention`.

Default thresholds come from the Handoff 2.1 calibration report.

**Acceptance.**
- Running existing Figure 2 lesion configs through the meta-monitor
  reproduces the trigger events the calibration in 2.1 predicted.
- Default thresholds are conservative: clearly-pathological runs
  trigger, baseline runs do not (or rarely).

---

### Handoff 2.3 — Downstream consumer of `:r-a-attention`

**Goal.** Wire `:r-a-attention` to a downstream effect so the trigger
has consequence in the simulation.

**Files.**
- `notebooks/ukrn_v2_dynamics.clj`.
- `notebooks/ukrn_v3_efe.clj`.
- Possibly a new R/A-attention capability declaration alongside the
  existing capability list.

**Change.** When `:r-a-attention` is set in `ext-state`, the
simulation activates an "R/A-attention" capability with one of two
modelling choices (flag the choice in the implementation; pick (a) for
the first round):

- **(a)** Lift an ambiguity-damping term in the EFE — the agent gets
  to re-examine priors with reduced damping for that window.
- **(b)** Unlock a previously-locked sub-capability so the agent's
  action space expands.

**Acceptance.**
- A run with the meta-monitor active produces visibly different
  trajectories from one without, in cases where Handoff 2.1
  predicted firing.
- A new lesion config disables `:r-a-attention` to compare against
  the baseline.
- Per-tick decision log records which `:r-a-trigger` reason fired and
  what the downstream effect was, so the design's auditability claim
  (§4.4) continues to hold.

---

## After both themes land

These changes unblock a deferred working-paper edit: §3.2's second
bullet ("Evaluation feedback loops") was rewritten in conversation
during the v12a comment pass but held because the prose would have
overstated what the model could deliver. With Themes 1 and 2 in
place, that revision can land and the §3.2 second-bullet rewrite
becomes accurate.

Reference: the conversation thread in which the draft revision was
written is `/home/joe/npt/working-paper/UKRN_WP_draft_v12a.md` and the
deferred-edit note in this conversation's todo list. The draft prose
itself is recovered from there at the time §3.2 is updated.
