# Tech note — AIF completeness criteria

**Status:** The R1–R12 AIF completeness contract this repository's implementation satisfies is documented in the simulation-specific assessment at [`docs/aif-completeness.md`](aif-completeness.md). That document presents the criteria the implementation is measured against and which of them the simulation satisfies in its batch-simulation scope. This file resolves the working paper's `tech_note_aif_completeness_criteria.md` citation to that primary document.

The criteria themselves are calibrated against the original Friston / Da Costa / Parr formulation of Active Inference as predictive coding plus EFE-driven policy selection, and have been formulated to be **operationally checkable** — each criterion can be verified from the implementation source rather than from the prose around it. The simulation's source files referenced under each criterion in `aif-completeness.md` are the verification surface.

For the architectural decisions the implementation reflects and the validation properties it satisfies, see also [`tech_note_v12_v3_runner_aif_completion.md`](tech_note_v12_v3_runner_aif_completion.md).
