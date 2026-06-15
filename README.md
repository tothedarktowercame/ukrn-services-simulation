# UKRN Services Simulation

*A computational model of open-research training delivery and uptake at UK national-network scale, supporting the Working Paper "Evaluating Open Research Training as a Learning System" (UKRN, 2026).*

This repository contains the simulation engine, verification harness, and reproducible-figures pipeline that underwrite §4 of the working paper. The model is an Active-Inference-based agent that maintains beliefs about per-institution operational state, scores candidate capability roll-outs via Expected Free Energy, and projects population-wide trajectories under the recommended five-role design over a five-year horizon. The Bayesian framing means the simulation is built to **learn as new data arrives**: re-running it against updated quarterly counts, additional focus-group profiles, or recipient-level evaluation outputs produces refreshed predictions without redesign.

The repository is released under [Apache License 2.0](LICENSE) by Joseph Corneli (Oxford Brookes University), with funding from Research England via the UKRN Open Research Programme.

## What's in here

```
├── notebooks/
│   ├── ukrn_v2_*.clj        # Substrate, dynamics, engagement wrappers
│   └── ukrn_v3_*.clj        # AIF apparatus: belief state, kernel, forward model, EFE
├── test/
│   ├── notebooks/           # Per-namespace unit + property tests
│   ├── working_paper/       # Test runner entry point
│   └── fixtures/            # Regression baselines
├── scripts/
│   ├── run_v11_panels.clj           # Generate the headline + lesion panel CSVs
│   ├── render_v11_figures.py        # Render Figure 1 and Figure 2 from CSVs
│   ├── render_v3_sanity_figure.py   # Render Figure 1 against the v3 baseline
│   ├── regenerate_v3_baseline.clj   # Refresh the v3 regression fixture
│   ├── test_with_progress.clj       # Full test harness with per-test progress
│   ├── test_complement.clj          # Full harness minus slow well-trodden tests
│   └── test_three_failures.clj      # Targeted runner for a specific subset
├── assumptions-v3.edn       # Empirical priors (NPT factor scores, T1 throughput baselines)
├── assumptions-v3a.edn      # Synthetic T1 NPT scores (for sensitivity exploration)
├── deps.edn                 # Clojure dependencies
└── docs/
    ├── feeding-new-data.md  # How to update the model with fresh measurements
    ├── architecture.md      # Brief tour of the simulation's structure
    └── aif-completeness.md  # The R1–R12 contract this implementation satisfies
```

## What's not in here

- The original qualitative focus-group transcripts that underlie the NPT scoring. The transcripts carry KCL ethics approval (MRA-23/24-42968) and are not part of the public release. What *is* released is the **numerical scoring** derived from the transcripts (in `assumptions-v3.edn`), with the qualitative-to-numerical scoring rationale documented in the companion paper.
- Working-paper drafts and supporting prose. Those live in a separate paper repository.
- Annotation hypergraphs and internal coordination documents from the writing process.

## Quick start

### Prerequisites

- **JDK 11+** (any recent OpenJDK or Oracle JDK)
- **Clojure CLI** ([install guide](https://clojure.org/guides/install_clojure))
- **Python 3** with `matplotlib` and `numpy` (for figure rendering only)

### Run the test harness

```bash
clojure -Sdeps '{:paths ["test" "." "src" "resources" "scripts"]}' \
        -M -m scripts.test-with-progress
```

Expected output: ~55 tests, ~3280 assertions, 0 failures, 0 errors. Wall-clock around 16 minutes on a typical laptop — most of it spent in the `scenario-invariants` test which runs four multi-seed full-config simulations.

### Regenerate the panel CSVs and figures

```bash
clojure -M -m scripts.run-v11-panels         # writes notebooks/v2_*_trajectories.csv etc.
python3 scripts/render_v11_figures.py        # writes ukrn_v2_empirical_landscape.png and ukrn_v2_lesion_comparison.png
python3 scripts/render_v3_sanity_figure.py   # writes ukrn_v3_sanity_landscape.png against the v3 regression fixture
```

### Refresh the v3 regression baseline

```bash
clojure -Sdeps '{:paths ["test" "." "src" "resources" "scripts"]}' \
        -M -m scripts.regenerate-v3-baseline
```

This rewrites `test/fixtures/ho08_v11_headline_trajectory_v3_baseline.csv` to reflect the current simulation code's headline trajectory output. **Do this only deliberately** — the bit-equivalence regression test guards against accidental drift in the live path.

## How the simulation is built

The simulation has two layers:

1. **The deterministic dynamics core** (the *kernel*). For each tick, given the population state and the actions UKRN-S takes, this computes the next population state — NPT factor updates, T1 throughput accumulation, mode classification, budget debits, belief updates.

2. **The Active Inference agent**. For each tick, the agent observes the population's current state, maintains beliefs about per-institution `(D, A)` coordinates (with uncertainty), and scores candidate capability roll-outs via Expected Free Energy. The agent's risk term penalises predicted distance from the design's preference state; the ambiguity term favours information-gaining actions; a budget-feasibility term penalises actions that would predictively cause institutions to truncate engagement; pattern-EFE terms favour actions whose downstream pattern-firings are consistent with the predicted state.

The same kernel is called by both the *live step* (the actual simulation run) and the *predictive forward model* (what the agent uses to score candidate actions). One implementation, two callers — the shared kernel pattern means the agent's predictions never drift from what the simulation actually does.

The full AIF apparatus is documented against a cross-stack R1–R12 completeness contract at `docs/aif-completeness.md`. The contract names the eleven properties any AIF implementation in the stack needs to satisfy to honestly claim the label; this repository satisfies R1–R8 within its batch-simulation scope (R10 N/A by design — this is a batch, not live, AIF surface).

## Known limitations

### A belief-engagement feedback loop in v3

The v3 policy-selection apparatus is belief-aware: the agent maintains per-institution beliefs about `(D, A)` coordinates with uncertainty, and the EFE's budget-feasibility term predictively deprioritises institutions whose engagement budget would exhaust within the planning horizon.  Both moves are appropriate in isolation; together they create a structural concern.

The budget prediction depends on the agent's beliefs about institutional state, and those beliefs are shaped by which institutions the agent has previously engaged with.  This creates a feedback loop where institutions the agent has historically observed less become *less predictable* to the model, which makes their budget projections *more uncertain*, which makes them *easier to deprioritise* in subsequent ticks.  The loop has no external anchor in v3 — nothing in the current implementation forces the agent to re-engage with under-observed institutions on grounds the budget projection cannot capture.

This is the structural concern AIF+ invariant **I4 (Preference Exogeneity)** is meant to catch: the agent's action (which institutions to engage) shapes its own future preferences (via the belief structure that determines what the budget-feasibility term counts as viable), without going through an exogenous environmental signal that could correct the bias.  The same I4 concern shows up at the design level — once in the Convener role's policy-interpretation work and again at the institutional engagement level in v3 — which makes it a recurring rather than isolated property of this design.

### Detection mechanism (named, not yet automated)

The per-tick decision log (HO-09, in flight) records the agent's engagement-prioritisation history.  External re-evaluation against year-end indicators can test whether institutions deprioritised early were systematically the ones that most needed engagement.  §4.4 of the working paper names this as a refutation criterion of the design, so the *recognition* is present in the public-facing artefact; the *automated detection* against external indicators is a v4-cycle concern, not v3.

### What a future version (v4 cycle) would address

Three plausible mitigations, none implemented in v3:

1. **External-anchor observation channels.**  Add observation channels that don't depend on prior engagement (e.g., periodic external surveys of all institutions regardless of engagement status; cross-institutional indicators produced by the Evaluator role's analytical work regardless of which institutions UKRN-S is currently engaging).  The R-criteria already name this surface (cf. R3 in `docs/aif-completeness.md`); v3 doesn't satisfy it for the budget-feasibility prediction specifically.

2. **Belief-state regularisation under inattention.**  Prevent the agent's beliefs about under-observed institutions from drifting toward "low predictability" purely as a function of inattention.  Concrete implementation: a regulariser that holds the variance of an institution's belief distribution above a floor when the agent has not observed recent evidence, so an institution does not become *easier* to deprioritise simply because it has been deprioritised before.

3. **Engagement-history exclusion from the budget-feasibility term.**  Restructure the budget-feasibility prediction so it is a function of institutional priors and environmental observations only — not of how often the agent has previously chosen to engage with the institution.  This is the most structural of the three: it changes the EFE's input contract for one term.

The simulation's v3 outputs remain informative as descriptive trajectories under stated assumptions; the predictive judgements about which institutions to *deprioritise* are subject to the feedback risk above.  §4.4's refutation criterion is the design-level commitment; the three mitigations above are the engineering surfaces a v4 cycle would work through.

## Extending the model

If you have new data, see [`docs/feeding-new-data.md`](docs/feeding-new-data.md). The Bayesian framing means most data additions are *configuration changes*, not code changes: update the priors, re-run the simulation, observe how trajectories shift.

If you need to change the model itself (new observation channels, new EFE terms, new dynamics), that's *model extension* — see the relevant section of `feeding-new-data.md` for the kinds of extensions the design's Researcher-Advisor role would conventionally lead, and the engineering surfaces the simulation exposes for that work.

### A speculative future move: the modeller inside the model

The working paper (§6.4, extension item 5) sketches a recursive future-work direction: treat *Researcher-Advisor engagement triggers* — i.e., the events that cause the model itself to be upgraded — as endogenous to the simulation rather than as an implicit "as-needed" cadence. The idea is that the simulation could identify the conditions under which its own assumptions need refresh, closing the design's "learning system" loop one turn tighter. The current model treats R/A engagement as event-driven from outside; a future cycle could make those triggers first-class objects in the model's state space. Flagged here so it isn't lost between cycles.

## Citation

If you use this simulation in your work, please cite the working paper:

> Corneli, Joseph (2026). *Open Research Training as a Learning System: A Design Proposal for UKRN Services.* UKRN Working Paper. Oxford Brookes University.

Plus a reference to this repository:

> Corneli, Joseph (2026). *UKRN Services Simulation: AIF-based model of open-research training delivery.* GitHub: https://github.com/tothedarktowercame/ukrn-services-simulation

## Contact and contributions

See [`CONTRIBUTING.md`](CONTRIBUTING.md) for guidance on issues, pull requests, and the model-extension workflow.

Maintainer: Joseph Corneli, Oxford Brookes University.

## Acknowledgements

This work was funded by Research England via the UK Reproducibility Network's Open Research Programme. The qualitative work that underlies the focus-group NPT scoring was carried out under King's College London ethics MRA-23/24-42968 in a companion research paper.
