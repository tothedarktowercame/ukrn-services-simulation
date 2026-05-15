"""v3 sanity-check figure renderer.

Reads the HO-08 v3 regression baseline CSV and produces a Figure-1-style
trajectory plot in (D, A) space, for visual sanity check of v3 output
shape while HO-08b is in flight to fix the belief-update regression.

The (D, A) trajectories should still be coherent under HO-08 (dynamics
intact; only belief tracking broken), so this figure tests whether the
v3 trajectory shape is plausibly different from v11's Figure 1.

Output: working-paper/ukrn_v3_sanity_landscape.png

Capability-promotion dots use the v2 baseline capabilities CSV
(notebooks/v2_headline_capabilities.csv) as a stand-in; the actual v3
capabilities trace is HO-09's deliverable. Slight cosmetic mismatch
between trajectory and dots is expected and not a finding.
"""
import sys
from pathlib import Path

# Reuse the existing renderer module
WP_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(WP_ROOT / "scripts"))

import render_v11_figures as r  # noqa: E402

import matplotlib.pyplot as plt  # noqa: E402

V3_TRAJ_CSV = WP_ROOT / "test" / "fixtures" / "ho08_v11_headline_trajectory_v3_baseline.csv"
V2_CAPS_CSV = WP_ROOT / "notebooks" / "v2_headline_capabilities.csv"
OUT_PATH = WP_ROOT / "ukrn_v3_sanity_landscape.png"


def main():
    print(f"  reading {V3_TRAJ_CSV}")
    trajs = r.load_trajectories(V3_TRAJ_CSV)
    print(f"    seeds: {sorted(trajs.keys())}")
    print(f"    institutions (seed 0): {sorted(trajs[0].keys())}")

    print(f"  reading {V2_CAPS_CSV} (v2 caps as stand-in)")
    caps = r.load_capabilities(V2_CAPS_CSV)

    fig, ax = plt.subplots(figsize=(7.6, 7.4))
    r.plot_trajectories(
        ax,
        trajs,
        "v3 sanity: per-institution (D, A) trajectories (HO-08 baseline; seed 0)",
        caps_this=caps[0] if caps else [],
        caps_baseline=caps[0] if caps else [],
    )
    r.band_legend(ax)
    fig.tight_layout()
    fig.savefig(OUT_PATH, dpi=150)
    plt.close(fig)
    print(f"  wrote {OUT_PATH}")


if __name__ == "__main__":
    main()
