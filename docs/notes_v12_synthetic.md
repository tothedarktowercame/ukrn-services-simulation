# Notes — v12 synthetic T1 projection

**Status:** Companion note to `tech_note_v11_four_tier_model_fidelity.md`. Documents the synthetic T1 NPT projection used for sensitivity exploration ahead of the MRA-23/24-42968 wave landing.
**Source files:** `assumptions-v3a.edn` (synthetic T1 NPT scores), `notebooks/t1_synthetic.clj` (generator + (D, A, P) projection), `notebooks/t1_projection_compare.csv` (output table).
**Revision note:** A first draft of this note computed a *T1-side A* by running the trainee NPT vector through the substrate's existing (SM, CP, VI) pattern formulas. That was a category error — those formulas were designed against the trainer-side reading of institutional structure, not against trainee-side practice change. This revision corrects the geometry: A stays as a single coordinate from the T3 NPT vector (upstream), and trainee-side data populates a third dimension, **P**, computed independently from the practice-change subset of T1 factors. The earlier "A_gap" framing is replaced by the cleaner three-axis projection.

## The geometric move

The simulation's (D, A) plane is upstream: D from cumulative T1 throughput, A from the trainer-side institutional-structure NPT vector. Both are programme- or institution-level signals. Trainee-level information (whether the practice is actually changing for the people who attended training) is what the MRA-23/24-42968 wave will produce, and it is structurally a *different kind of signal* from D or A — it belongs on its own axis rather than being folded into one of the existing two.

**The space becomes (D, A, P):**

- **D** — delivery throughput. From T1 cumulative count. Unchanged.
- **A** — institutional / trainer-side structure. From the T3 NPT vector via the substrate's existing min(SM, CP, VI) pattern projection. Unchanged.
- **P** — trainee-side practice signal. From a *separate* aggregation over the practice-change subset of the T1 NPT factors: 2.4 activation, 3.3 skill-set-workability, 3.4 contextual-integration, 4.4 reconfiguration (q6, optional). These are the four T1-instrument factors that directly speak to *did the practice move?* — as distinct from the coherence / appraisal / perception factors the instrument also covers.

P is independent of A by construction. The other T1-instrument factors (1.1, 1.2, 2.1, 2.2, 2.3, 4.1, 4.2) carry trainee-side coherence/appraisal signal that could be aggregated separately if needed, but should not be collapsed into the practice axis — keeping them out keeps the three axes measurably independent.

**ΔP — change in P between consecutive waves** — is the diagnostic signal of interest. The T1 instrument's working null hypothesis is that *a single training encounter makes no measurable difference*; ΔP is precisely the quantity that null is about. A positive ΔP across multiple waves is the model's operational signature of practice-change firing.

## Synthetic data: same file, recomputed projection

`assumptions-v3a.edn` is unchanged — synthetic T1 NPT scores for the 10 T3-anchored institutions across 5 annual waves (Y1 end → Y5 end), generated under a mode-conditioned synthesis spec (see `:t1-synthesis-spec`). What changed is the projection downstream of the data. The script now computes:

- D from T1 cumulative (unchanged)
- A from T3 NPT (unchanged)
- P from the practice-change subset of synthetic T1 NPT at each wave
- ΔP between consecutive waves

## What the (D, A, P) projection shows

### Y5 end snapshot

(Values × 1000.)

| Inst | Observed | D | A | P | ΔP | mode_2D(D,A) | mode_3D(D,A,P) |
|---|---|---|---|---|---|---|---|
| FG1-P1 | multiplied | 724 | 628 | 781 | +31 | multiplied | **multiplied** |
| FG3-C | multiplied | 713 | 600 | 524 | −9 | multiplied | **multiplied** |
| FG1-P2 | absorbed | 673 | **490** | 219 | −18 | absorbed | **delivery-stalled** |
| FG2A-P1 | absorbed | 545 | **369** | 215 | −7 | absorbed | **delivery-stalled** |
| FG2B-P1 | absorbed | 828 | **376** | 297 | +21 | absorbed | **delivery-stalled** |
| FG3-B | absorbed | 689 | **468** | 237 | −11 | absorbed | **delivery-stalled** |
| FG2B-P2 | latent | 130 | 437 | 292 | +23 | mismatch | mismatch |
| FG2A-P2 | mismatch | 29 | 172 | 65 | +9 | mismatch | mismatch |
| FG2A-P3 | mismatch | 29 | 355 | 76 | +1 | mismatch | mismatch |
| FG3-A | mismatch | 0 | 145 | 95 | −15 | mismatch | mismatch |

Three observations.

### 1. The 3D classifier reveals the absorbed-tagged institutions are actually delivery-stalled, not absorbed

The four institutions v3 tagged as **observed-:absorbed** all have A in [0.37, 0.49] — that is, *under* the 0.5 structural threshold under the min-projection. The 2D classifier puts them in the (high D, low A) quadrant and labels that quadrant "absorbed" by convention, but the 3D reading separates the question: *the structure side is below threshold,* and *the practice side is also below threshold*. The cleaner label is **:delivery-stalled** — training has been delivered (high D), but neither the institutional structure (low A) nor the trainee practice (low P) is above threshold. This matches the qualitative narrative for these profiles ("fragmented coordination", "no unified structure", "library team but no institution-wide architecture") better than the term "absorbed" does, because the original Absorbed mode in the companion paper specifically meant *institutional structure is sufficient but the practice will not outlast the trainer* — which requires A to be above threshold, not below it.

This is a substantive geometric finding: **the (D, A) projection has been calling these institutions absorbed, but on the cleaner 3D reading they are delivery-stalled, with the structural shortfall as the binding constraint**, not the practice shortfall. The true Absorbed cell (high D, high A, low P) requires institutional structure to be present *and* practice not to be propagating, and on the existing 10-profile data the only institution that briefly visits that cell is FG3-C at wave 1.

### 2. FG3-C's wave-by-wave transition is now visible

FG3-C (the multiplied profile retagged in v3 from absorbed, with a documented narrowness footnote) starts at (D=713, A=600, **P=480**) at wave 1 — the only institution that sits in the (high D, high A, low P) cell. By wave 2 onward P climbs to 500+ and FG3-C lands in :multiplied. The 2D classifier missed this transition (it called FG3-C multiplied from wave 1 onward); the 3D classifier *sees the transition* in the wave-1 snapshot. This is exactly the kind of fine-grained signal that v3's retagging footnote ("institutionally absorbed within RIO, not across the institution") was trying to express qualitatively.

### 3. ΔP discriminates trajectory class even when the static cell does not

Mean ΔP across waves 2..5 by observed-mode tag (synthesised, but the pattern is the point):

| Observed mode | Sample profile | ΔP trajectory (waves 2..5) | Mean ΔP |
|---|---|---|---|
| Multiplied | FG1-P1 | +24, +29, +11, +31 | **+24** (sustained growth) |
| Latent | FG2B-P2 | +16, +66, +40, +23 | **+36** (the latent-unlock signature) |
| Absorbed (delivery-stalled in 3D) | FG1-P2 | +19, +25, −11, −18 | **+4** (drifting; rises early then falls) |
| Mismatch | FG3-A | +9, −16, +13, −15 | **−2** (flat with noise) |

Three findings:

- **Latent has the highest mean ΔP**, even though its static cell stays in mismatch (D too low). The trajectory is what discriminates it — *practice change is firing even though delivery hasn't caught up.* This is the signature the four-tier framing predicted and that a one-off T1 wave cannot produce.
- **Absorbed/delivery-stalled has small, often-flipping ΔP** — practice change is not sustained. The FG1-P2 trajectory's late waves go negative (−11, −18) — consistent with the "trained person leaves, practice fades" pathology that motivated the geometric revision in the first place.
- **Mismatch has near-zero mean ΔP** with high variance. Both T3 and T1 are at floor; nothing is moving.

This is the trajectory-class signal that the (D, A) cell classifier cannot deliver. **A static (D, A) snapshot cannot tell latent from mismatch when D is low; a static (D, A, P) snapshot cannot reliably tell delivery-stalled from absorbed when A is near threshold; but the ΔP trajectory across multiple T1 waves discriminates all four cleanly.**

## Verdict — answering Joe's original question

**Does T1 data make a difference in the (D, A) projection?** Once we stop forcing it through trainer-side pattern formulas, it does not change the (D, A) cells *because it shouldn't* — D and A are upstream, T1 data is downstream, and the right move is to add an axis rather than to revise the existing two.

**Does a one-off T1 wave at Y1 end justify itself?** Adds a third coordinate (P) at one tick; allows the 3D cell classification of the population at one moment; surfaces the FG3-C boundary case. Useful but limited: no ΔP available from one wave; no trajectory diagnostic.

**Does ongoing T1 data justify itself?** Yes, distinctly. The ΔP signal discriminates trajectory class (latent-unlock vs absorbed-drift vs mismatch-flat vs multiplied-sustained) in a way that no single-snapshot projection can. This is precisely the longitudinal signal the Evaluator role assumes when its in-flight cross-institutional analysis is described as the dependency root for most of UKRN-S' design.

**What the simulation should carry going forward.** Move from a two-axis (D, A) projection to a three-axis (D, A, P) projection, with ΔP as the operational diagnostic. The 8-cell 3D classifier names cells the 2D classifier conflated:

- **multiplied** — high D, high A, high P (full mirror)
- **absorbed** — high D, high A, low P (the *clean* absorbed reading — empty in current focus-group data)
- **delivery-stalled** — high D, low A, low P (the four v3-tagged "absorbed" institutions actually land here)
- **latent** — low D, high A, low P
- **latent-active** — low D, high A, high P (unusual; structure activates practice ahead of delivery)
- **heroic-individual** — low D, low A, high P (practice change despite zero institutional support)
- **delivery-without-structure** — high D, low A, high P (rare, but the v3 retag of FG3-C tested this region)
- **mismatch** — low D, low A, low P

This is not "more parameters". It is a *more honest* projection — the upstream signals stay where they are; the downstream signal (practice change) goes on its own axis where it can be read and tracked without distorting the upstream representation. The geometric correction is the simulation-side analogue of Joe's editorial principle that T1 data shouldn't pollute the (D, A) projection because it isn't (D, A) data.

## Forward-looking workplan: what generates ongoing P / ΔP

The MRA-23/24-42968 wave gives the Y1 anchor for P. Ongoing P-shaped data, at the operational cost UKRN-S can sustain, comes from:

1. **Exit + N-month follow-up surveys at training events.** Five-minute NPT-tagged exit + a follow-up email at 6 months covering Q1–Q5 of the T1 instrument. Per cohort, per institution. Lightweight; continuous; runs as a byproduct of the Training Manager role's delivery cycle. *Primary ΔP feedstock.*
2. **Quarterly Institutional-Leads check, 2–3 NPT-tagged items.** Two or three practice-change-tagged items in the Institutional-Leads exchange's quarterly report ("did trainees report changing what they do?" → 2.4; "did practice show up in audit traces?" → 4.1). Lower fidelity than the instrument; quarterly cadence outweighs fidelity loss. *Per-tick ΔP estimate, even between formal waves.*
3. **WP09 indicator cross-walk.** Practices the WP09 pilots track (preregistration, FAIR data deposits, OA shares, ORCID adoption) cross-walked against institutional rosters give an observed-practice intensity at network scale — a behavioural anchor for P that bypasses self-report entirely. *Periodic high-confidence P calibration.*
4. **Repeat of the MRA-23/24-42968 wave every 2–3 years.** Full-fidelity periodic refresh. The formal anchor that calibrates the lower-fidelity sources.

The four sources stack: (1) and (2) feed weekly/quarterly; (3) feeds quarterly; (4) refreshes the calibration every few years. The model would consume a per-institution per-quarter P with a reliability weight per source. UKRN-S' operational cost is essentially the (1) and (2) increments — neither is a new instrument, both are tags onto activity that is going to happen anyway.

## Files produced

- `assumptions-v3a.edn` — synthetic T1 NPT scores + synthesis spec (unchanged from earlier draft)
- `notebooks/t1_synthetic.clj` — generator + (D, A, P) projection script
- `notebooks/t1_projection_compare.csv` — comparison table (50 rows; columns: D, A, P, ΔP, mode_2D, mode_3D)
- `notes_v12_synthetic.md` — this note
