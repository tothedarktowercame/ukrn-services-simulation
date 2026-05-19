"""v11 figure renderer.

Reads the v11 panel CSVs and produces:

  ukrn_v2_empirical_landscape.png
      Baseline trajectories per institution in (D, A) space, with
      four-cell partition shading (Multiplied / Absorbed / Latent /
      Mismatch).

  ukrn_v2_lesion_comparison.png
      Four-panel 2x2 grid: eval-lesion, ra-lesion, gaussian-tails,
      rosy. Same axes and shading; trajectories show how each
      scenario shifts the population through the (D, A) plane.

  ukrn_v3_figure_3.png
      Six-panel 2x3 grid covering evaluation cadence, locus, and
      survey-prior configurations. Same trajectory / envelope language
      as Figure 2.

Output is written to the working-paper root so existing markdown
references resolve.
"""
import csv
from collections import defaultdict
from pathlib import Path

import matplotlib.patches as mpatches
import matplotlib.pyplot as plt
import numpy as np

# ---------------------------------------------------------------- Constants

WP_ROOT = Path(__file__).resolve().parent.parent
NOTEBOOKS = WP_ROOT / "notebooks"

CELL_COLORS = {
    "multiplied": "#cdebc1",   # soft green
    "absorbed":   "#ffe1b3",   # soft orange
    "latent":     "#d6e3f5",   # soft blue
    "mismatch":   "#f4d5d2",   # soft red
}

CELL_LABELS = {
    "multiplied": "Multiplied",
    "absorbed":   "Absorbed",
    "latent":     "Latent",
    "mismatch":   "Mismatch",
}

BAND_COLORS = {
    "high":   "#1f7a4d",
    "middle": "#1f4f96",
    "thin":   "#a3360a",
}

THETA = 0.5

# ---------------------------------------------------------------- IO

def load_trajectories(csv_path):
    """Return {seed: {institution: [(tick, D, A, band), ...]}}."""
    out = defaultdict(lambda: defaultdict(list))
    with open(csv_path, newline="") as f:
        for row in csv.DictReader(f):
            seed = int(row["seed"])
            inst = row["institution"]
            tick = int(row["tick"])
            d = float(row["D"])
            a = float(row["A"])
            band = row["band"]
            out[seed][inst].append((tick, d, a, band))
    for seed in out:
        for inst in out[seed]:
            out[seed][inst].sort(key=lambda t: t[0])
    return out


def load_capabilities(csv_path):
    """Return {seed: [(tick, capability_id, centroid_D, centroid_A), ...]}.
    Each row is a UKRN-S capability promotion event with the population
    centroid (D, A) at that tick."""
    out = defaultdict(list)
    if not csv_path.exists():
        return out
    with open(csv_path, newline="") as f:
        for row in csv.DictReader(f):
            seed = int(row["seed"])
            tick = int(row["tick"])
            cap = row["capability_id"]
            cd = float(row["pop_centroid_D"])
            ca = float(row["pop_centroid_A"])
            out[seed].append((tick, cap, cd, ca))
    for seed in out:
        out[seed].sort(key=lambda t: t[0])
    return out

# ---------------------------------------------------------------- Plot helpers

def shade_cells(ax, theta=THETA, alpha=0.55):
    """Shade the four (D, A) cells under the trajectory."""
    # Multiplied (top-right)
    ax.add_patch(mpatches.Rectangle((theta, theta), 1 - theta, 1 - theta,
                                    facecolor=CELL_COLORS["multiplied"],
                                    alpha=alpha, zorder=0, lw=0))
    # Absorbed (bottom-right): D >= theta, A < theta
    ax.add_patch(mpatches.Rectangle((theta, 0), 1 - theta, theta,
                                    facecolor=CELL_COLORS["absorbed"],
                                    alpha=alpha, zorder=0, lw=0))
    # Latent (top-left): D < theta, A >= theta
    ax.add_patch(mpatches.Rectangle((0, theta), theta, 1 - theta,
                                    facecolor=CELL_COLORS["latent"],
                                    alpha=alpha, zorder=0, lw=0))
    # Mismatch (bottom-left)
    ax.add_patch(mpatches.Rectangle((0, 0), theta, theta,
                                    facecolor=CELL_COLORS["mismatch"],
                                    alpha=alpha, zorder=0, lw=0))
    # Threshold lines
    ax.axhline(theta, color="#888", lw=0.6, ls="--", zorder=1)
    ax.axvline(theta, color="#888", lw=0.6, ls="--", zorder=1)


def label_cells(ax, theta=THETA):
    """Tag each cell with its name in the corner."""
    pad = 0.012
    ax.text(1 - pad, 1 - pad, CELL_LABELS["multiplied"],
            ha="right", va="top", fontsize=9, color="#306b3c", weight="bold",
            zorder=2)
    ax.text(1 - pad, pad, CELL_LABELS["absorbed"],
            ha="right", va="bottom", fontsize=9, color="#a8631d", weight="bold",
            zorder=2)
    # Latent label: shifted right of the band legend's upper-left corner.
    ax.text(0.30, 1 - pad, CELL_LABELS["latent"],
            ha="right", va="top", fontsize=9, color="#385c91", weight="bold",
            zorder=2)
    ax.text(pad, pad, CELL_LABELS["mismatch"],
            ha="left", va="bottom", fontsize=9, color="#9a3232", weight="bold",
            zorder=2)


def plot_trajectories(ax, trajs, title, seed=0, label_endpoints=True,
                      caps_this=None, caps_baseline=None):
    """Plot trajectories for one seed onto one axis. Optionally overlay
    UKRN-S capability-promotion dots: filled = promoted in this scenario;
    empty = promoted under baseline but blocked here.
    `caps_this` and `caps_baseline` are lists of (tick, cap_id, cd, ca)."""
    shade_cells(ax)
    label_cells(ax)
    # Envelope: plot all other seeds' trajectories at low alpha first, so
    # the seed-to-seed spread is visible as a faint band beneath the primary
    # seed=0 trajectory. Per-institution band-coloured.
    for other_seed, by_inst_other in trajs.items():
        if other_seed == seed:
            continue
        for inst, points in by_inst_other.items():
            if not points:
                continue
            ds_e = [p[1] for p in points]
            as_e = [p[2] for p in points]
            band_e = points[0][3]
            col_e = BAND_COLORS[band_e]
            ax.plot(ds_e, as_e, color=col_e, alpha=0.08, lw=0.6, zorder=2)
    # Primary seed
    by_inst = trajs[seed]
    for inst, points in by_inst.items():
        ticks = [p[0] for p in points]
        ds = [p[1] for p in points]
        as_ = [p[2] for p in points]
        band = points[0][3]
        col = BAND_COLORS[band]
        # Path
        ax.plot(ds, as_, color=col, alpha=0.7, lw=1.0, zorder=3)
        # Start (open marker) and end (filled)
        ax.plot(ds[0], as_[0], "o", color=col, mfc="white", mec=col,
                ms=4, zorder=4)
        ax.plot(ds[-1], as_[-1], "o", color=col, ms=5, zorder=4)
        # Endpoint labels
        if label_endpoints:
            ax.annotate(inst, xy=(ds[-1], as_[-1]),
                        xytext=(3, 3), textcoords="offset points",
                        fontsize=6.5, color=col, zorder=5)
    # Capability-promotion dots: collapsed by tick (so rosy, where 10 caps
    # promote at tick 0, doesn't stack 10 invisible dots inside each start
    # marker). For each tick where capabilities promoted in this scenario,
    # plot one filled dot per institution at a small upward offset from the
    # institution's (D, A) at that tick — visible adjacent to the start
    # marker, not buried inside it. Label: comma-separated list of
    # capabilities promoted at that tick. Empty dots: same treatment but
    # for capabilities that promoted in baseline but not in this scenario.
    if caps_this is not None and caps_baseline is not None:
        # Membership by capability_id only.
        this_cap_ids = {c for (_t, c, _, _) in caps_this}
        # Build per-tick {institution: (D, A)} lookup.
        tick_to_inst_xy = defaultdict(dict)
        for inst_name, points in by_inst.items():
            for (tick_, d_, a_, _band) in points:
                tick_to_inst_xy[tick_][inst_name] = (d_, a_)
        cap_dot_size = 3.0
        # Group caps_this events by tick → list of cap_ids.
        this_by_tick = defaultdict(list)
        for (t, c, _cd, _ca) in caps_this:
            this_by_tick[t].append(c)
        # Filled dots per tick — plotted ON the trajectory at that tick's
        # actual (D, A), not offset. White halo (mec=white, mew=0.5) keeps
        # the dot visible where it overlaps trajectory lines or shading.
        for t, caps_at_t in sorted(this_by_tick.items()):
            inst_xys = tick_to_inst_xy.get(t, {}).values()
            if not inst_xys:
                continue
            xs = [p[0] for p in inst_xys]
            ys = [p[1] for p in inst_xys]
            ax.plot(xs, ys, "o", mfc="black", mec="white",
                    ms=cap_dot_size, mew=0.5, zorder=6, linestyle="None")
            label = ", ".join(_short(c) for c in caps_at_t)
            top_idx = max(range(len(ys)), key=lambda i: ys[i])
            ax.annotate(f"t{t}: {label}", xy=(xs[top_idx], ys[top_idx]),
                        xytext=(4, 4), textcoords="offset points",
                        fontsize=5.5, color="black", zorder=7)
        # Empty dots: capabilities in baseline NOT in this scenario,
        # grouped by their baseline-tick.
        baseline_missing_by_tick = defaultdict(list)
        for (t, c, _cd, _ca) in caps_baseline:
            if c not in this_cap_ids:
                baseline_missing_by_tick[t].append(c)
        for t, caps_at_t in sorted(baseline_missing_by_tick.items()):
            inst_xys = tick_to_inst_xy.get(t, {}).values()
            if not inst_xys:
                continue
            xs = [p[0] for p in inst_xys]
            ys = [p[1] for p in inst_xys]
            ax.plot(xs, ys, "o", mfc="white", mec="black",
                    ms=cap_dot_size, mew=0.7, zorder=6, linestyle="None")
            label = ", ".join(_short(c) for c in caps_at_t)
            top_idx = max(range(len(ys)), key=lambda i: ys[i])
            ax.annotate(f"t{t}: {label}", xy=(xs[top_idx], ys[top_idx]),
                        xytext=(4, 4), textcoords="offset points",
                        fontsize=5.5, color="#444", zorder=7,
                        style="italic")
    ax.set_xlim(0, 1)
    ax.set_ylim(0, 1)
    ax.set_xlabel("Delivery Viability (D)")
    ax.set_ylabel("Architectural Sustainability (A)")
    ax.set_title(title, fontsize=10)
    ax.set_aspect("equal", adjustable="box")


CAP_SHORT = {
    "training-delivery": "TD",
    "cross-institutional-analysis": "CIA",
    "sector-translation": "ST",
    "pattern-induction": "PI",
    "verification-harness": "VH",
    "in-flight-eval-loops-ukrns": "IFE",
    "osmi-uuk-relationships": "OSMI",
    "indicators-track-operationalisation": "ITO",
    "topic-faceted-specialism": "TFS",
    "ref-cycle-alignment": "RCA",
}


def _short(cap_id):
    return CAP_SHORT.get(cap_id, cap_id[:4])


def band_legend(ax, loc="upper left", bbox=None):
    handles = [mpatches.Patch(color=c, label=b.capitalize() + " band")
               for b, c in BAND_COLORS.items()]
    kwargs = {"loc": loc, "fontsize": 8, "framealpha": 0.85,
              "title": "Reach band", "title_fontsize": 8.5}
    if bbox is not None:
        kwargs["bbox_to_anchor"] = bbox
    ax.legend(handles=handles, **kwargs)


# ---------------------------------------------------------------- Renderers

def render_empirical_landscape(out_path):
    trajs = load_trajectories(NOTEBOOKS / "v2_headline_trajectories.csv")
    caps = load_capabilities(NOTEBOOKS / "v2_headline_capabilities.csv")
    fig, ax = plt.subplots(figsize=(7.6, 7.4))
    # Baseline panel: dots are all "filled" (everything that happened did).
    plot_trajectories(ax, trajs,
                      "Baseline: per-institution trajectories (seed 0)",
                      caps_this=caps[0], caps_baseline=caps[0])
    band_legend(ax)
    fig.tight_layout()
    fig.savefig(out_path, dpi=150)
    plt.close(fig)


def render_lesion_comparison(out_path):
    panels = [
        ("v2_lesion_evaluator_trajectories.csv",
         "v2_lesion_evaluator_capabilities.csv",
         "Top-left: Evaluator role disabled"),
        ("v2_lesion_researcher_advisor_trajectories.csv",
         "v2_lesion_researcher_advisor_capabilities.csv",
         "Top-right: Researcher-Advisor role disabled"),
        ("v2_lesion_cash_strapped_trajectories.csv",
         "v2_lesion_cash_strapped_capabilities.csv",
         "Bottom-left: Gaussian-decay willingness-to-pay"),
        ("v2_rosy_trajectories.csv",
         "v2_rosy_capabilities.csv",
         "Bottom-right: Rosy (matured + favourable conditions)"),
    ]
    # Reference: baseline capability-promotion sequence (so empty dots
    # mark capabilities that promoted in baseline but didn't here).
    baseline_caps = load_capabilities(NOTEBOOKS / "v2_headline_capabilities.csv")
    fig, axes = plt.subplots(2, 2, figsize=(14.5, 14.0))
    for (traj_name, cap_name, title), ax in zip(panels, axes.flatten()):
        trajs = load_trajectories(NOTEBOOKS / traj_name)
        caps = load_capabilities(NOTEBOOKS / cap_name)
        plot_trajectories(ax, trajs, title,
                          caps_this=caps[0],
                          caps_baseline=baseline_caps[0])
    band_legend(axes[0, 0])
    fig.tight_layout()
    fig.savefig(out_path, dpi=150)
    plt.close(fig)


def render_evaluation_configurations(out_path):
    panels = [
        ("v3_fig3_baseline_trajectories.csv",
         "v3_fig3_baseline_capabilities.csv",
         "Top-left: Baseline central evaluation"),
        ("v3_fig3_survey_priors_trajectories.csv",
         "v3_fig3_survey_priors_capabilities.csv",
         "Top-middle: Survey priors on"),
        ("v3_fig3_per_course_trajectories.csv",
         "v3_fig3_per_course_capabilities.csv",
         "Top-right: Per-course cadence"),
        ("v3_fig3_institutional_trajectories.csv",
         "v3_fig3_institutional_capabilities.csv",
         "Bottom-left: Institutional locus"),
        ("v3_fig3_composite_trajectories.csv",
         "v3_fig3_composite_capabilities.csv",
         "Bottom-middle: Central + institutional"),
        ("v3_fig3_aperiodic_trajectories.csv",
         "v3_fig3_aperiodic_capabilities.csv",
         "Bottom-right: Aperiodic cadence"),
    ]
    baseline_caps = load_capabilities(NOTEBOOKS / "v3_fig3_baseline_capabilities.csv")
    fig, axes = plt.subplots(2, 3, figsize=(21.0, 13.8))
    for (traj_name, cap_name, title), ax in zip(panels, axes.flatten()):
        trajs = load_trajectories(NOTEBOOKS / traj_name)
        caps = load_capabilities(NOTEBOOKS / cap_name)
        plot_trajectories(ax, trajs, title,
                          caps_this=caps[0],
                          caps_baseline=baseline_caps[0])
    band_legend(axes[0, 0])
    fig.tight_layout()
    fig.savefig(out_path, dpi=150)
    plt.close(fig)


# ---------------------------------------------------------------- Entry point

def main():
    out_landscape = WP_ROOT / "ukrn_v2_empirical_landscape.png"
    out_lesion = WP_ROOT / "ukrn_v2_lesion_comparison.png"
    out_eval = WP_ROOT / "ukrn_v3_figure_3.png"
    render_empirical_landscape(out_landscape)
    print(f"  wrote {out_landscape}")
    render_lesion_comparison(out_lesion)
    print(f"  wrote {out_lesion}")
    render_evaluation_configurations(out_eval)
    print(f"  wrote {out_eval}")


if __name__ == "__main__":
    main()
