# Tech note — Four-tier model fidelity and data dependence

**Status:** Open. Conceptual proposal; no code changes attached.
**Scope:** Whether and how to revise the v2 simulation (in `notebooks/ukrn_v2_*.clj`) to improve its recovery of the Absorbed operational mode, given the constraint that the simulation currently rests on two foundational data sources — T1 delivery counts and NPT factor scores — and that any added model dimension must be anchored to data that we have, or can plausibly collect, rather than to interpretive assertion.
**Audience:** Decision-makers on the simulation's future scope (decision points named in §7) and the next simulation maintainer.
**Provenance:** Drafted alongside the v11 working paper as a scoping document for a possible model-extension direction. Frames the proposed three-axis (D, A, P) extension and a deeper four-tier (genotype / phenotype / exotype / xenotype) reading of the institutional setting against the data the project currently has — or could plausibly collect — to anchor each move.

---

## 1. What the proposed revision is trying to fix

The v11 working paper's verification work documents one residual mismatch honestly. From `notebooks/ukrn_v2_substrate.clj` (around line 720):

> *Most of the observed-Absorbed profiles compute as Multiplied or Latent. We surface the geometric/qualitative gap rather than reformulating the projection to force agreement.*

The Absorbed mode in the companion qualitative paper is a *fragility judgement* — will the practice outlast the trainer? — and depends on contextual cues ("fragmented coordination", "no unified structure", "discovered CoP late") that an axis-summary projection over (D, A) under-determines. The current simulation classifies institutions by thresholding the two coordinates at 0.5; the (D, A) coordinates collapse two distinct things into each axis:

- **D** combines genotype stock (T1 throughput, the size of the trained cadre) with phenotype expression (whether the cadre is actually doing the practice). Currently the two are tied together by a sigmoid — practice is assumed proportional to throughput.
- **A** combines exotype state (local workflow / coordination capacity) with xenotype state (global sector stance, leadership-level commitments). Currently the two are summed across A-side and shared NPT factors.

The Absorbed pathology is specifically: *high genotype stock and high phenotype expression in the short run, but low xenotype coupling, so the practice is not durably institutionalised*. The current model cannot represent that because it has no slot for "expression rate that decays when workflow degrades" or "stance that exists at the institution but not in the sector layer". The four-tier reading developed in the customer-journeys conversation (genotype / phenotype / exotype / xenotype, with the practice as the phenotype and the higher tiers as developmental scaffolding) names the missing structure.

The question this note addresses is not *whether the framing is interpretively useful* — it is, and the working paper's prose can use it as a hidden layer. The question is whether a corresponding simulation revision is **defensible**, given that the simulation rests on only two foundational data sources.

## 2. What we have, foundationally

The simulation rests on two empirically-grounded inputs and a body of structural / theoretical scaffolding around them.

**Foundational inputs:**

- **T1 throughput.** Quarterly trainee counts per institution, 2024 to early 2026, 24 institutions, 2,816 trainees total. This is the genotype-stock data: how many people have been trained. The sigmoid normalisation in `ukrn_v2_substrate.clj` (`t1-to-d`) lifts this to the D coordinate. This is reliable count data; it is what the design's quantitative claims about reach and band-distribution rest on.
- **NPT factor scores.** Sixteen NPT factors scored per focus-group profile from transcript analysis, ten T3 trainer profiles (FG1-P1 through FG3-C). These are the institutional-condition data: under what NPT conditions does training take or fail to take. Loaded from `assumptions-v3.edn`. They are the *only* qualitative-to-quantitative bridge in the model; everything that is not a delivery count is derived from these scores.

**Structural / theoretical scaffolding (not foundational data):**

- The four operational modes (multiplied / absorbed / latent / mismatch) — a partition over (D, A) by threshold.
- The five institutional capabilities (`role-ownership-or` etc.) — substrate definitions with depth gradients but no per-institution data anchoring depth values.
- The ten UKRN-S capabilities and their dependency graph — design assertions, validated against the recommended-design rationale but not against external data.
- The competitor coverage table — a synthesis of public materials, not survey data.
- The priority taxonomy — sectoral, derived from public roadmap documents.

The risk Joe named in commissioning this note is the *tower-on-sand* risk: if we add model dimensions that are not anchored to data that we have, we are fitting parameters to nothing, and any extra fidelity the model claims is a writeup artefact rather than a simulation finding. **A revision that adds π and ξ as free parameters with no empirical correlate is exactly that risk realised.** The note's job is to differentiate revisions that are defensible from the existing foundations from revisions that are gated on new data collection.

## 3. The candidate dimensions and what they would need

Below: for each candidate added model dimension, what it would represent, what data could anchor it, and what the current data status is.

### 3.1 Phenotype-expression-rate π ∈ [0, 1]

**What it represents.** For each institution, the fraction of the trained genotype stock that is actually doing the practice (preregistering studies, depositing FAIR data, sharing code, etc.). Currently the simulation assumes π ≈ a fixed sigmoid function of T1 throughput; it does not vary by institution beyond what the sigmoid implies.

**Why we'd want it.** It is the Absorbed-mode mechanic. An institution with high genotype stock but low π (workflow can't sustain expression once the trainer leaves) sits in the same (D, A) cell as one with high genotype stock and high π, despite being qualitatively distinct.

**What data would anchor it.** Post-training follow-up: at 6 or 12 months after training, what fraction of trainees report (or are observed) practising. This is *precisely* the downstream evaluation wave (MRA-23/24-42968) that v11 §1.1 lists as one of "three things ORP did not settle":

> *Did the training actually change what people do? The downstream evaluation wave (asking trained researchers six to twelve months later whether their open-research practice has changed) was planned and ethics-approved at King's College London (MRA-23/24-42968), but it has not been run.*

So π's data dependency is *named in the paper itself* as an open question. Additionally, WP09 indicator pilots already produce practice-level data for a few open-research aspects (preregistration via registry traces; PIDs; metadata completeness) — these could in principle be cross-walked against institutional rosters to give an institution-level π estimate for those specific practices.

**Current data status.** Not available. The downstream evaluation wave has not been run; the WP09 cross-walk has not been built. Without these, π would be a free parameter with no anchor — exactly the tower-on-sand failure mode.

### 3.2 Xenotype-coupling ξ ∈ [0, 1]

**What it represents.** Strength of an institution's coupling to global sector stance: citable in sector-facing publications, named in OSMI/UUK work, visible in REF-cycle commitments, referenced in sector-survey synthesis documents.

**Why we'd want it.** It is the absorbed→multiplied bridge. Two institutions with the same workflow capacity (same exotype state) can have very different ξ depending on whether the sector is talking about them. The Convener role's effect is on ξ, not on workflow.

**What data would anchor it.** Public records that already exist but are not systematically coded:

- OSMI / OSMI-affiliated publication mentions of institutions.
- UUK and Universities UK Open Access Working Group materials.
- REF impact case study citations of named institutions on open-research themes.
- The 2022 UKRN-and-Bristol research-culture synthesis (`§2.3` of v11) and the February 2026 WP09 indicators final report — both name institutions in ways that could be coded for sector-stance signal.
- *UKRN-S' own future sector-translation outputs* — anything UKRN-S publishes that cites institutions becomes ξ data going forward.

**Current data status.** Partially available. The coding work has not been done, but the source documents exist and are public. ξ is the cheaper revision to anchor: a graduate student or research assistant could produce a per-institution sector-mention count over a defined publication window in a few weeks. It is also self-generating going forward — UKRN-S' operational outputs will produce ξ data as it accumulates.

### 3.3 Exotype state E (decomposed)

**What it represents.** Local workflow / coordination capacity at each institution. Currently partially carried in the five institutional capabilities (`role-ownership-or`, `in-flight-eval-loops-inst`, `pro-services-coordination`, `leadership-support`, `reward-recognition`).

**Why we'd want it.** To differentiate the Convener's effect (raises ξ; xenotype) from the Institutional Leads exchange's effect (raises E; exotype) from the Training Manager's effect (raises G/π; genotype/phenotype). Currently all of these affect the same A coordinate, so their differential effects are not legible in the simulation.

**What data would anchor it.** A Year-1 institutional condition survey is the natural source — the 2023 survey of training resources and priorities across eleven UKRN institutions is the precedent. Per-institution data on the observable signs the substrate already names (job descriptions for `role-ownership-or`; PDR templates for `reward-recognition`; strategy text for `leadership-support`; etc.) is the kind of survey instrument that could ground per-institution depth values.

**Current data status.** Partially available via the 2023 survey for eleven institutions; not at full network scale. The remaining gap is a defined survey instrument, not an open research question — so it is more tractable than the π data gap.

### 3.4 Re-attribution of existing NPT factors to tiers

**What it represents.** Not a new dimension — a relabelling of the existing 16 NPT factors into four-tier categories. Differentiation / individual-spec / internalisation are conceptual / heritable (genotype-ish); enrolment / legitimation / activation are local-engagement (exotype-ish); interactional-work / relational-integ / skill-set-work / contextual-integ are local-collective-action (exotype); systematisation / communal-appraisal / individual-appraisal / reconfiguration are system-level (xenotype-ish).

**Why we'd want it.** It is the cheapest expressively-useful move. It does not change the simulation dynamics but it makes the existing variables legible in four-tier terms, which then supports the writeup's use of the four-tier vocabulary as a hidden layer.

**What data would anchor it.** None additional. NPT factor scores already exist; the re-attribution is an interpretive reading. The risk is that NPT was not designed for tier-decomposition, so the mapping is *interpretive*, not literal — this needs to be flagged in any writeup that uses the relabelling.

**Current data status.** Available now; defensible immediately.

### 3.5 Four-tier explicit dynamics

**What it represents.** Drop (D, A) as primary state and run dynamics on the four-tier vector (G, P, E, X) directly, with per-tier transmission rates, decay rates, and cross-tier coupling rules. Derive (D, A) as projections for backward-compatible reporting.

**Why we'd want it.** Maximum scientific value: each role's effect on institutional state becomes distinct in the simulation, and the verification harness can directly check whether four-tier dynamics recover the focus-group profiles better than (D, A) dynamics.

**What data would anchor it.** All of the above — π data (downstream evaluation wave) plus ξ data (sector-mention coding) plus E data (institutional condition survey) plus the existing T1 and NPT data. This is the full data-collection programme implied by the v11 §1.1 list of unsettled questions, run to completion.

**Current data status.** Gated on Phase 2 data collection across all three of §3.1, §3.2, §3.3.

## 4. Recommended phasing — what is defensible when

The phasing follows the data-availability gradient.

### Phase 1 — Defensible now (no new data required)

**Two specific work items:**

**1.1. Tier attribution as substrate metadata.** Add explicit `:tier` keys to the existing 16 NPT factors and the existing 5 institutional capabilities in `ukrn_v2_substrate.clj`. Document the attribution rationale per factor / capability in a docstring. This is documentation work; the simulation behaviour is unchanged.

**1.2. Four-tier projection script — analytic overlay over existing trajectories.** Add a new file `notebooks/four_tier_projection.clj` that, given an existing trajectory row (config, seed, tick, institution, D, A, mode, plus the institution state at that tick), computes a four-tier state vector (G̃, P̃, Ẽ, X̃) deterministically from the existing model variables — using the tier attribution from 1.1. Then re-classify each row using a four-tier rule (e.g. *multiplied iff all four tiers above threshold; absorbed iff G + P high and X low; latent iff E + X high and G + P low; mismatch otherwise*) and compare the resulting classification against the focus-group `:observed-mode` labels in `empirical-profiles`.

**Falsifiable claim.** The four-tier projection improves Absorbed-mode recovery against the focus-group `:observed-mode` labels relative to the current 2-axis threshold. If it does, Phase 2 is justified; if it does not, the four-tier framing remains useful in prose but does not earn its way into the simulation. *This is the load-bearing empirical check the rest of the proposal hangs on.*

**What 1.1 + 1.2 cost.** Probably 1–2 days. No new data, no model change, no figure re-runs. The risk of being wrong is bounded: if the projection doesn't recover Absorbed better, we discard the analytic overlay and the writeup uses the four-tier vocabulary as a prose-only framing.

### Phase 2 — Gated on named data-collection actions

Each Phase-2 revision is paired with the specific data action that unlocks it. None should be commissioned without the data action also being commissioned.

**2.1. Add π as a per-institution state variable.** Gated on either: (a) running the downstream evaluation wave (MRA-23/24-42968), which gives a one-time empirical anchor for π per institution from post-training follow-up; or (b) cross-walking WP09 indicator pilot data against institutional rosters, which gives partial-practice π for the indicators that are currently measurable. Either gives an empirical π_i for at least a subset of institutions, against which the simulation's π dynamics can be calibrated.

**2.2. Add ξ as a per-institution state variable.** Gated on a coding exercise: per-institution count of sector-stance signal over a defined publication window (e.g. OSMI, REF impact, UKRN-and-Bristol-style synthesis materials, 2023–2026). Cheaper to commission than 2.1 — probably 2–4 weeks of research-assistant time — and self-extending: UKRN-S' own outputs from Year 1 onward feed into the coding stream.

**2.3. Add E as a richer per-institution state.** Gated on a Year-1 institutional condition survey along the lines of the 2023 UKRN survey of eleven institutions, extended to the full network of ~24–48 institutions and instrumented against the observable signs the substrate already names. This is the most operationally substantial of the three data actions.

**What 2.1 + 2.2 + 2.3 buy.** Each role in the recommended design becomes individually legible in the simulation — Training Manager → G/π; Evaluator → E + ξ via cross-institutional analysis; Convener → ξ; Institutional Leads → E; Researcher-Advisor → ξ via pattern induction. Differential effects of role configurations (which the current model conflates) become measurable.

### Phase 3 — Post-paper, optional

**Full four-tier explicit dynamics**, conditional on Phase 2 data + a demonstrated improvement in Absorbed-mode recovery from Phase 1. The case for Phase 3 is operational rather than scientific: if UKRN-S adopts the design and the simulation becomes a live operating tool (driving capability-roll-out decisions year by year), the four-tier dynamics give it the resolution to support those decisions. The case against is the engineering cost (1.5–2 weeks of development plus re-verification across all configs and lesions).

## 5. What we will not do under any phase

To keep this from drifting into tower-on-sand territory, an explicit exclusion list:

- **No free parameters with no data anchor.** Any state variable added to the model needs either a current-data anchor (T1, NPT) or a named, plausibly-collectable future-data source. If neither, the variable is not added.
- **No interpretive parameters that the verification harness can't address.** If the verification work in §4 of v11 cannot adjudicate whether a parameter value is right or wrong, the parameter is not added. The current verification check is: does the simulation classify each focus-group profile in the cell its original analysts identified? Any new state variable has to make that check sharper, not blurrier.
- **No "hidden" state with no operational correlate.** If a state variable is not connected to something a Year-1 UKRN-S operator could observe or commission a measurement of, the variable is conceptual furniture and belongs in the writeup's prose, not the model.
- **No retroactive fitting against the focus-group profiles.** The focus-group profiles are the *check set*, not the *training set*. Adding state variables to the model and then tuning them so the simulation classifies the profiles correctly is overfitting; the verification then proves nothing. Any per-institution state added must be derivable from external data, not chosen to make the existing check pass.

## 6. Connection to the v11 paper's argument

The phasing here aligns with v11's existing structure in two specific ways.

**v11 §1.1 ("Three things ORP did not settle")** lists impact, cross-institution learning, and local self-evaluation as open questions. Phase 2.1 (π) maps to impact; Phase 2.3 (E) maps to local self-evaluation; Phase 2.2 (ξ) and 2.3 together map to cross-institution learning. The four-tier simulation revision is *not a separate research agenda* — it is the model that the unsettled questions would have if they were settled. Tying the simulation roadmap to the data-collection roadmap makes the relationship explicit: each unsettled question is the data gate on a specific simulation revision.

**v11 §1.2 ("Four decisions UKRN Services owns")** includes role resourcing and evaluator configuration. The Phase 2 revisions make those decisions *quantitatively* answerable in the simulation — different role-resourcing configurations would produce visibly different (G, P, E, X) trajectories rather than (mostly indistinguishable) (D, A) trajectories. This is a direct value-of-information argument for commissioning the data work: the data + model revisions make the design's degrees of freedom legible to the people who have to commit to them.

## 7. Decision points

Joe to call:

**D1 — commission Phase 1?** Two days of work for the tier-attribution + four-tier projection script. Falsifiable claim attached: improves Absorbed-mode recovery against the focus-group labels. If yes, work item for the next simulation maintainer; if no, the four-tier framing stays in prose only.

**D2 — Phase 2 data actions to commission, if any.**
- **D2a:** Pursue the MRA-23/24-42968 downstream evaluation wave (largest, most operationally substantial, unlocks π). Decision likely belongs with UKRN-S board planning rather than with this paper, but the paper can name the simulation extension as a downstream payoff of running the wave.
- **D2b:** Commission the sector-mention coding exercise (cheapest data action, unlocks ξ, self-extending from Year 1 onward). Tractable as a 2–4 week RA-led exercise. Could be commissioned independently of UKRN-S decisions.
- **D2c:** Commission the Year-1 institutional condition survey (unlocks E). Decision likely belongs with UKRN-S Year-1 launch sequence rather than with this paper.

**D3 — Phase 3 — explicit re-architecture.** Only relevant once Phase 1 has validated the framing and at least one of the Phase 2 data actions has produced anchoring data. Should not be committed to in advance of those.

---

## 8. Why this note exists in this form

The four-tier framing the note works through — genotype / phenotype / exotype / xenotype, drawn from regulatory-systems vocabulary in adjacent literatures — emerged from a sequence of conceptual moves: customer journeys through customer-problem framing, modality differentiation, pricing structure, loss-leader / onramp logic, an Ashby mirror reading of UKRN-S' institutional capabilities, and finally the four-tier labels applied to the institutional setting. Each step added precision to the same structural claim: that UKRN-S is a four-tier regulatory operation whose roles operate at different tiers, and that the simulation's two-axis (D, A) projection collapses information about which tier coupling is failing. The note exists to keep the simulation honest about which parts of that structural claim it can presently carry — and to name, concretely and one by one, what data would have to land for it to carry more.

The discipline is the v10/v11-era discipline that `notes_v11_synthesis.md` records: *every framing introduced into the work has to earn its place under verification, with the empirical basis named.* The four-tier framing earns its place in prose now; whether it earns its place in the simulation depends on Phase 1's empirical check and on whether Phase 2's data actions get commissioned.
