"""Turn the benchmark CSVs in bench-results/ into PNG charts for the report.

Run from the project folder, after the benchmarks:
    python tools/plot_benchmarks.py
Charts are written to bench-results/charts/.
"""
import csv
import sys
from collections import defaultdict
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import PathPatch
from matplotlib.path import Path as MplPath

RESULTS = Path(sys.argv[1] if len(sys.argv) > 1 else "bench-results")
OUT = RESULTS / "charts"

# Reference palette, light mode (static images need only their own background).
SURFACE = "#ffffff"
INK = "#191919"
INK_2 = "#666666"
GRID = "#e7e7e7"
AXIS = "#c2c2c2"
SERIES = ["#257de0", "#f47230", "#00b894"]  # categorical slots 1-3, fixed order

DPI_LOGICAL = 100  # sizes below are in logical px; saved at 2x for print
SCALE = 2
BAR_MAX_PX = 24
CORNER_PX = 4
GAP_PX = 2

plt.rcParams.update({
    "font.family": ["Segoe UI", "DejaVu Sans"],
    "font.size": 10,
    "text.color": INK,
    "axes.edgecolor": AXIS,
    "axes.labelcolor": INK_2,
    "xtick.color": INK_2,
    "ytick.color": INK_2,
    "axes.facecolor": SURFACE,
    "figure.facecolor": SURFACE,
    "savefig.facecolor": SURFACE,
})


def read(name):
    with open(RESULTS / name, newline="") as f:
        return list(csv.DictReader(f))


def new_chart(title, subtitle, width=720, height=420):
    fig, ax = plt.subplots(figsize=(width / DPI_LOGICAL, height / DPI_LOGICAL), dpi=DPI_LOGICAL)
    fig.subplots_adjust(left=0.11, right=0.97, top=0.80, bottom=0.16)
    fig.text(0.11, 0.93, title, fontsize=14, fontweight="semibold", color=INK, ha="left")
    fig.text(0.11, 0.875, subtitle, fontsize=10, color=INK_2, ha="left")
    for side in ("top", "right", "left"):
        ax.spines[side].set_visible(False)
    ax.spines["bottom"].set_linewidth(1)
    ax.tick_params(length=0, pad=6)
    ax.set_axisbelow(True)
    return fig, ax


def px_to_data(ax, px, axis):
    """Convert logical pixels to data units along x or y (limits must be final)."""
    bbox = ax.get_window_extent()
    if axis == "x":
        lo, hi = ax.get_xlim()
        return px * (hi - lo) / bbox.width
    lo, hi = ax.get_ylim()
    return px * (hi - lo) / bbox.height


def rounded_bar(ax, x0, x1, y0, y1, color, horizontal=False):
    """Bar with a 4px rounded data-end and a square end at the baseline."""
    if horizontal:  # baseline at x0, data end at x1
        rx = min(px_to_data(ax, CORNER_PX, "x"), (x1 - x0) / 2)
        ry = min(px_to_data(ax, CORNER_PX, "y"), (y1 - y0) / 2)
        verts = [(x0, y0), (x1 - rx, y0), (x1, y0), (x1, y0 + ry), (x1, y1 - ry),
                 (x1, y1), (x1 - rx, y1), (x0, y1), (x0, y0)]
    else:  # baseline at y0, data end at y1
        rx = min(px_to_data(ax, CORNER_PX, "x"), (x1 - x0) / 2)
        ry = min(px_to_data(ax, CORNER_PX, "y"), (y1 - y0) / 2)
        verts = [(x0, y0), (x0, y1 - ry), (x0, y1), (x0 + rx, y1), (x1 - rx, y1),
                 (x1, y1), (x1, y1 - ry), (x1, y0), (x0, y0)]
    codes = [MplPath.MOVETO, MplPath.LINETO, MplPath.CURVE3, MplPath.CURVE3, MplPath.LINETO,
             MplPath.CURVE3, MplPath.CURVE3, MplPath.LINETO, MplPath.CLOSEPOLY]
    ax.add_patch(PathPatch(MplPath(verts, codes), facecolor=color, edgecolor="none", zorder=3))


def value_grid(ax, axis):
    ax.grid(axis=axis, color=GRID, linewidth=1, linestyle="-")


def save(fig, name):
    OUT.mkdir(parents=True, exist_ok=True)
    path = OUT / name
    fig.savefig(path, dpi=DPI_LOGICAL * SCALE)
    plt.close(fig)
    print("wrote", path)


def fmt_ms(v):
    return f"{v:,.0f}"


# --- 1. Indexing time by thread count -------------------------------------
def chart_index():
    rows = read("bench-index.csv")
    threads = [r["threads"] for r in rows]
    secs = [int(r["millis"]) / 1000 for r in rows]
    entries = max(int(r["entries"]) for r in rows)

    fig, ax = new_chart("Indexing gets faster with more threads, with diminishing returns",
                        f"Time to index the home folder (~{entries:,} items), seconds")
    n = len(rows)
    ax.set_xlim(-0.6, n - 0.4)
    ax.set_ylim(0, max(secs) * 1.18)
    value_grid(ax, "y")
    half = px_to_data(ax, BAR_MAX_PX * 1.5, "x") / 2  # single series: a little wider, still thin
    for i, s in enumerate(secs):
        rounded_bar(ax, i - half, i + half, 0, s, SERIES[0])
        label = f"{s:.1f} s"
        if i > 0:
            label += f"\n{secs[0] / s:.2f}× faster"
        ax.text(i, s + px_to_data(ax, 6, "y"), label, ha="center", va="bottom",
                fontsize=9, color=INK, linespacing=1.3)
    ax.set_xticks(range(n), [f"{t} thread{'s' if t != '1' else ''}" for t in threads])
    ax.yaxis.set_major_formatter(lambda v, _: f"{v:.0f} s")
    save(fig, "index-threads.png")


# --- 2. Copy throughput by method ------------------------------------------
def chart_copy():
    rows = read("bench-copy.csv")

    def name(r):
        if r["method"] == "transferTo":
            return "FileChannel.transferTo"
        b = int(r["buffer_bytes"])
        return f"Stream, {b // 1048576} MB buffer" if b >= 1048576 else f"Stream, {b // 1024} KB buffer"

    data = sorted(((name(r), float(r["mb_s"]), int(r["millis"])) for r in rows), key=lambda d: d[1])
    fig, ax = new_chart("Buffer size matters most: 4 KB streams are ~5× slower",
                        "Copy throughput for one test file, MB/s (higher is better)",
                        height=360)
    fig.subplots_adjust(left=0.30)
    for t in fig.texts:
        t.set_x(0.03)
    n = len(data)
    ax.set_ylim(-0.6, n - 0.4)
    ax.set_xlim(0, max(d[1] for d in data) * 1.38)
    value_grid(ax, "x")
    half = px_to_data(ax, BAR_MAX_PX, "y") / 2
    for i, (_, mbs, ms) in enumerate(data):
        rounded_bar(ax, 0, mbs, i - half, i + half, SERIES[0], horizontal=True)
        ax.text(mbs + px_to_data(ax, 6, "x"), i, f"{mbs:,.0f} MB/s  ({ms:,} ms)",
                va="center", fontsize=9, color=INK)
    ax.set_yticks(range(n), [d[0] for d in data])
    ax.tick_params(axis="y", labelcolor=INK)
    ax.spines["bottom"].set_visible(False)
    ax.spines["left"].set_visible(True)
    ax.xaxis.set_major_formatter(lambda v, _: f"{v:,.0f}")
    save(fig, "copy-throughput.png")


# --- Scheduling data -------------------------------------------------------
POLICY_NAMES = {"FCFS": "FCFS", "SJF": "SJF", "ROUND_ROBIN": "Round Robin"}


def sched_rows():
    by_policy = defaultdict(list)
    for r in read("bench-sched.csv"):
        by_policy[r["policy"]].append(r)
    return by_policy


def grouped(ax, groups, series_values, colors, labels_fmt):
    """Grouped columns: groups along x, one column per series, 2px gap between them."""
    k = len(series_values)
    n = len(groups)
    w = px_to_data(ax, BAR_MAX_PX, "x")
    gap = px_to_data(ax, GAP_PX, "x")
    step = w + gap
    for s, (vals, color) in enumerate(zip(series_values, colors)):
        for g, v in enumerate(vals):
            center = g + (s - (k - 1) / 2) * step
            rounded_bar(ax, center - w / 2, center + w / 2, 0, v, color)
            if labels_fmt:
                ax.text(center, v + px_to_data(ax, 4, "y"), labels_fmt(v), ha="center",
                        va="bottom", fontsize=8, color=INK)
    ax.set_xticks(range(n), groups)


def legend(ax, names, colors):
    handles = [plt.Rectangle((0, 0), 1, 1, facecolor=c, edgecolor="none") for c in colors]
    ax.legend(handles, names, loc="upper left", frameon=False, ncols=len(names),
              bbox_to_anchor=(0, 1.08), handlelength=1, handleheight=1, columnspacing=1.6,
              labelcolor=INK_2, borderaxespad=0)


# --- 3. Average wait and turnaround per policy -----------------------------
def chart_sched_avg():
    by = sched_rows()
    policies = [p for p in ("FCFS", "SJF", "ROUND_ROBIN") if p in by]
    avg = lambda p, col: sum(int(r[col]) for r in by[p]) / len(by[p])
    waits = [avg(p, "waiting_ms") for p in policies]
    tats = [avg(p, "turnaround_ms") for p in policies]
    switches = [by[p][0]["context_switches"] for p in policies]

    fig, ax = new_chart("SJF finishes jobs soonest; Round Robin starts them soonest",
                        f"Average over the same {len(by[policies[0]])} copy jobs, milliseconds (lower is better)")
    fig.subplots_adjust(top=0.74)
    ax.set_xlim(-0.6, len(policies) - 0.4)
    ax.set_ylim(0, max(tats) * 1.15)
    value_grid(ax, "y")
    grouped(ax, [f"{POLICY_NAMES[p]}\n{s} context switches" for p, s in zip(policies, switches)],
            [waits, tats], SERIES[:2], lambda v: f"{v:,.0f}")
    legend(ax, ["Average waiting time", "Average turnaround time"], SERIES[:2])
    ax.yaxis.set_major_formatter(lambda v, _: f"{v:,.0f}")
    save(fig, "sched-averages.png")


# --- 4. Turnaround per job, per policy -------------------------------------
def chart_sched_jobs():
    by = sched_rows()
    policies = [p for p in ("FCFS", "SJF", "ROUND_ROBIN") if p in by]
    jobs = by[policies[0]]
    groups = [f"Job {r['job_id']}\n{int(r['total_bytes']) // 1048576} MB" for r in jobs]
    series = [[int(r["turnaround_ms"]) for r in by[p]] for p in policies]

    fig, ax = new_chart("SJF keeps small jobs fast; Round Robin delays the large ones most",
                        "Turnaround time per job (submitted in this order), milliseconds",
                        width=820)
    fig.subplots_adjust(top=0.74, left=0.09)
    for t in fig.texts:
        t.set_x(0.09)
    ax.set_xlim(-0.6, len(groups) - 0.4)
    ax.set_ylim(0, max(max(s) for s in series) * 1.12)
    value_grid(ax, "y")
    grouped(ax, groups, series, SERIES[:len(policies)], lambda v: f"{v:,}")
    legend(ax, [POLICY_NAMES[p] for p in policies], SERIES[:len(policies)])
    ax.yaxis.set_major_formatter(lambda v, _: f"{v:,.0f}")
    save(fig, "sched-turnaround-per-job.png")


if __name__ == "__main__":
    chart_index()
    chart_copy()
    chart_sched_avg()
    chart_sched_jobs()
