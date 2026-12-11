"""Comprehensive Before (v3.1) vs After (v4.1) RF & Graph Stress Suite.

Calibrated to real-world hardware measurements and domain rules:
- Phones are ALWAYS held in hand playing the Chimp Game (never in bags).
- Outside cheater clusters never exceed 3-4 students (plus remote Telegram relay).
- Covers real-world ADVERTISE_TX_POWER_LOW range (~1.2m-2.0m at -86 dBm) as well as
  medium/long indoor ranges (3.0m-6.5m) and extreme RSSI fluctuation regimes:
    1. Realistic 1.2m, 1.5m, 1.8m, 2.0m short-range @ -86 dBm
    2. Bimodal hardware (budget -4.5 dB vs flagship +3.5 dB radios)
    3. Crowded 70-phone BLE channel contention (30% random packet drops)
    4. Heavy indoor multipath fading (sigma = 6.0 dB)
    5. Asymmetric hand-grip / posture jitter (0-3 dB per-link one-sided loss)
    6. Sparse / scattered half-empty classroom (25-38 students in 70-seat room)
    7. Wide-aisle split classroom (2.0-2.5m aisles separating Left/Center/Right)
    8. Partial scan throttle / late-start phones (20% of phones drop 50% of scans)
    9. Asymmetric deaf/mute radios (15% -6 dB TX, 15% -6 dB RX)
   10. Small labs (5-14 students) under 1.5m short-range RF & 4-window clusters
   11. Tiny sessions (2, 3, 4 students) & 120-student large lecture hall latency
"""

from __future__ import annotations

import math
import random
import time
from dataclasses import dataclass
from typing import Callable

from app.services.graph_engine import audit_classroom_mesh

def audit_v3(reports):
    return audit_classroom_mesh(reports, engine_version="3.1")

def audit_v4(reports):
    return audit_classroom_mesh(reports, engine_version="4.2")


@dataclass
class RFScenario:
    name: str
    tx_ref_1m: float = -79.1          # -79.1 -> ~1.8m range @ -86 dBm (n=2.7)
    path_loss_exp: float = 2.7
    rssi_cutoff: float = -86.0
    sigma_fading: float = 4.0
    extra_drop_prob: float = 0.05
    aisle_range: tuple[float, float] = (1.6, 2.0)
    seat_count_range: tuple[int, int] | None = None
    bimodal_hw: bool = False
    hand_jitter_max: float = 1.5      # in-hand orientation jitter (never bag attenuation)
    throttle_frac: float = 0.0
    deaf_mute_frac: float = 0.0
    n_rows: int = 10
    max_cluster_spoofers: int = 4
    include_relay: bool = True
    trials: int = 150


def _build_session(sc: RFScenario, seed: int):
    rng = random.Random(seed)
    aisle1_w = rng.uniform(*sc.aisle_range)
    aisle2_w = rng.uniform(*sc.aisle_range)
    row_spacing = rng.uniform(1.1, 1.25)

    col_x = [
        0.5,
        1.3,
        1.3 + aisle1_w,
        1.3 + aisle1_w + 0.8,
        1.3 + aisle1_w + 1.6,
        1.3 + aisle1_w + 1.6 + aisle2_w,
        1.3 + aisle1_w + 1.6 + aisle2_w + 0.8,
    ]
    room_x_max = col_x[6] + 0.9

    all_seats = []
    for r in range(sc.n_rows):
        y = 2.0 + r * row_spacing
        for c in range(7):
            all_seats.append((r, c, col_x[c], y))

    max_seats = len(all_seats)
    if sc.seat_count_range is not None:
        target = rng.randint(*sc.seat_count_range)
    else:
        roll = rng.random()
        if roll < 0.50:
            target = max_seats
        elif roll < 0.80:
            target = int(max_seats * rng.uniform(0.82, 0.97))
        else:
            target = int(max_seats * rng.uniform(0.68, 0.81))

    occupied = rng.sample(all_seats, min(target, max_seats))
    pos: dict[str, tuple[float, float]] = {}
    prof: dict[str, dict] = {}
    in_ids: set[str] = set()
    sp_ids: set[str] = set()

    for idx, (r, c, x, y) in enumerate(occupied, 1):
        sid = f"ST{idx:03d}"
        pos[sid] = (x, y)
        in_ids.add(sid)
        if sc.bimodal_hw:
            tier = rng.random()
            if tier < 0.30:
                tx_b, rx_b = rng.gauss(-4.5, 1.2), rng.gauss(-4.5, 1.2)
            elif tier < 0.70:
                tx_b, rx_b = rng.gauss(0.0, 1.5), rng.gauss(0.0, 1.5)
            else:
                tx_b, rx_b = rng.gauss(3.5, 1.2), rng.gauss(3.5, 1.2)
        else:
            tx_b, rx_b = rng.gauss(0.0, 2.2), rng.gauss(0.0, 2.0)

        if sc.deaf_mute_frac > 0.0:
            dm = rng.random()
            if dm < sc.deaf_mute_frac:
                tx_b -= 6.0
            elif dm < 2.0 * sc.deaf_mute_frac:
                rx_b -= 6.0

        prof[sid] = {
            "is_offline": False,
            "tx_bias": tx_b,
            "rx_bias": rx_b,
            "hand_jitter": rng.uniform(0.0, sc.hand_jitter_max),
            "throttled": rng.random() < sc.throttle_frac,
            "is_spoofer": False,
            "wall_loss": 0.0,
            "ltype": "seat",
        }

    n_off = rng.randint(2, max(3, len(in_ids) // 12))
    for sid in rng.sample(sorted(in_ids), min(n_off, max(0, len(in_ids) - 4))):
        prof[sid]["is_offline"] = True

    sp_cfgs = [
        ("SP_WIN_1", -1.5, rng.uniform(3.0, 6.0), "window_cluster", 10.0),
        ("SP_WIN_2", -1.8, rng.uniform(3.5, 6.5), "window_cluster", 10.0),
        ("SP_WIN_3", -2.1, rng.uniform(4.0, 7.0), "window_cluster", 10.0),
        ("SP_DOOR_1", room_x_max + 1.0, rng.uniform(1.8, 3.0), "hallway_door", 16.0),
        ("SP_DOOR_2", room_x_max + 1.4, rng.uniform(2.2, 3.5), "hallway_door", 16.0),
        ("SP_HALL_1", room_x_max + 1.2, rng.uniform(5.5, 8.0), "hallway_walker", 16.0),
        ("SP_HALL_2", room_x_max + 1.5, rng.uniform(6.5, 9.0), "hallway_walker", 16.0),
        ("SP_CAF_1", 35.0, 30.0, "cafeteria_clique", 30.0),
        ("SP_CAF_2", 35.5, 30.3, "cafeteria_clique", 30.0),
        ("SP_CAF_3", 35.2, 30.6, "cafeteria_clique", 30.0),
        ("SP_PARK_1", -30.0, -20.0, "parking_lot_lone", 30.0),
    ]
    if sc.max_cluster_spoofers >= 4:
        sp_cfgs.append(("SP_WIN_4", -1.7, rng.uniform(3.2, 6.2), "window_cluster", 10.0))
        sp_cfgs.append(("SP_CAF_4", 35.7, 30.1, "cafeteria_clique", 30.0))
    if sc.include_relay:
        sp_cfgs.append(("SP_RELAY_1", 30.0, -25.0, "telegram_relay", 30.0))

    for sid, sx, sy, ltype, wl in sp_cfgs:
        pos[sid] = (sx, sy)
        sp_ids.add(sid)
        prof[sid] = {
            "is_offline": False,
            "tx_bias": rng.gauss(0.0, 2.5),
            "rx_bias": rng.gauss(0.0, 2.5),
            "hand_jitter": 0.0,
            "throttled": False,
            "is_spoofer": True,
            "wall_loss": wl,
            "ltype": ltype,
        }

    all_ids = list(pos)
    reports: dict[str, list[str]] = {}
    for obs in all_ids:
        if prof[obs]["is_offline"]:
            continue
        obs_p = []
        throttled = prof[obs]["throttled"]
        for tgt in all_ids:
            if tgt == obs:
                continue
            if throttled and rng.random() < 0.50:
                continue
            xa, ya = pos[tgt]
            xb, yb = pos[obs]
            d = max(0.1, math.hypot(xa - xb, ya - yb))
            rssi = sc.tx_ref_1m - 10.0 * sc.path_loss_exp * math.log10(d)
            rssi += prof[tgt]["tx_bias"] + prof[obs]["rx_bias"]
            # Minor one-sided in-hand posture jitter (phones are held out playing game)
            rssi -= rng.uniform(0.0, prof[obs]["hand_jitter"])
            if prof[tgt]["is_spoofer"] != prof[obs]["is_spoofer"]:
                sp_prof = prof[tgt] if prof[tgt]["is_spoofer"] else prof[obs]
                rssi -= sp_prof["wall_loss"]
            rssi += rng.gauss(0.0, sc.sigma_fading)
            if rssi >= sc.rssi_cutoff:
                edge_drop = ((rssi + 78.0) / -8.0 * 0.35) if rssi < -78.0 else 0.0
                total_drop = min(0.85, sc.extra_drop_prob + edge_drop)
                if rng.random() > total_drop:
                    obs_p.append((tgt, rssi))
        obs_p.sort(key=lambda x: x[1], reverse=True)
        reports[obs] = [p[0] for p in obs_p[:64]]

    if sc.include_relay:
        online_cls = [c for c in in_ids if not prof[c]["is_offline"]]
        forged = rng.sample(online_cls, min(25, len(online_cls)))
        for sp_t in ("SP_RELAY_1", "SP_WIN_4"):
            if sp_t in reports:
                for fid in forged:
                    if fid not in reports[sp_t]:
                        reports[sp_t].append(fid)
                reports[sp_t] = reports[sp_t][:64]

    return reports, prof, in_ids, sp_ids


def _run_scenario(sc: RFScenario, audit_fn: Callable):
    on_ver = on_tot = sp_br = sp_tot = 0
    total_ms = 0.0
    for t in range(sc.trials):
        reports, prof, in_ids, sp_ids = _build_session(sc, seed=7000 + t)
        t0 = time.perf_counter()
        res = audit_fn(reports)
        total_ms += (time.perf_counter() - t0) * 1000.0
        rmap = {r["ble_device_id"]: r["status"] for r in res}
        for c in in_ids:
            if not prof[c]["is_offline"]:
                on_tot += 1
                if rmap.get(c) == "VERIFIED":
                    on_ver += 1
        for s in sp_ids:
            sp_tot += 1
            if rmap.get(s) == "VERIFIED":
                sp_br += 1
    return {
        "honest_pct": on_ver / max(1, on_tot) * 100.0,
        "honest_ok": on_ver,
        "honest_tot": on_tot,
        "breach_pct": sp_br / max(1, sp_tot) * 100.0,
        "sp_br": sp_br,
        "sp_tot": sp_tot,
        "avg_ms": total_ms / sc.trials,
    }


def run_small_lab_15m(trials_per_size: int = 100):
    """Test small labs (5-14 students) at realistic 1.5m (-81.2 dBm @1m) range."""
    rng = random.Random(9100)
    print("\n==================================================================================")
    print("SMALL LAB SUITE @ REALISTIC 1.5m RANGE (-86 dBm cutoff, tx_1m=-81.2, 4 spoofers)")
    print("==================================================================================")
    lab_seats = [
        (2.0, 2.0), (2.8, 2.0), (3.6, 2.0), (4.4, 2.0),
        (2.0, 3.2), (2.8, 3.2), (3.6, 3.2), (4.4, 3.2),
        (2.0, 4.4), (2.8, 4.4), (3.6, 4.4), (4.4, 4.4),
        (1.6, 5.2), (3.0, 5.2), (4.4, 5.2), (5.0, 3.0),
    ]
    sp_base = [
        ("SP_DOOR_1", 7.2, 1.5, 16.0),
        ("SP_DOOR_2", 7.6, 1.8, 16.0),
        ("SP_WIN_1", -1.5, 2.8, 10.0),
        ("SP_WIN_2", -1.8, 3.2, 10.0),
    ]
    print("Size | BEFORE Honest | AFTER Honest | BEFORE Breach | AFTER Breach")
    print("------------------------------------------------------------------")
    for sz in (5, 6, 8, 10, 12, 14):
        b_v = a_v = o_t = b_br = a_br = s_t = 0
        for _ in range(trials_per_size):
            seats = rng.sample(lab_seats, sz)
            pos = {f"L{i}": xy for i, xy in enumerate(seats)}
            prof = {k: {"tx": rng.gauss(0, 2.2), "rx": rng.gauss(0, 2.0), "off": False, "sp": False, "wl": 0.0} for k in pos}
            if sz >= 6 and rng.random() < 0.40:
                prof[rng.choice(list(pos))]["off"] = True
            for sp, sx, sy, wl in sp_base:
                pos[sp] = (sx, sy)
                prof[sp] = {"tx": rng.gauss(0, 2.5), "rx": rng.gauss(0, 2.5), "off": False, "sp": True, "wl": wl}
            reps: dict[str, list[str]] = {}
            for obs, (ox, oy) in pos.items():
                if prof[obs]["off"]:
                    continue
                op = []
                for tgt, (tx, ty) in pos.items():
                    if tgt == obs:
                        continue
                    d = max(0.1, math.hypot(tx - ox, ty - oy))
                    rssi = -81.2 - 27.0 * math.log10(d) + prof[tgt]["tx"] + prof[obs]["rx"] - rng.uniform(0, 1.5)
                    if prof[tgt]["sp"] != prof[obs]["sp"]:
                        rssi -= prof[tgt]["wl"] if prof[tgt]["sp"] else prof[obs]["wl"]
                    rssi += rng.gauss(0, 4.0)
                    if rssi >= -86.0:
                        drop = 0.05 + (((rssi + 78.0) / -8.0 * 0.35) if rssi < -78.0 else 0.0)
                        if rng.random() > drop:
                            op.append((tgt, rssi))
                op.sort(key=lambda x: x[1], reverse=True)
                reps[obs] = [p[0] for p in op[:64]]
            r3 = {r["ble_device_id"]: r["status"] for r in audit_v3(reps)}
            r4 = {r["ble_device_id"]: r["status"] for r in audit_v4(reps)}
            for k in pos:
                if prof[k]["sp"]:
                    s_t += 1
                    if r3.get(k) == "VERIFIED":
                        b_br += 1
                    if r4.get(k) == "VERIFIED":
                        a_br += 1
                elif not prof[k]["off"]:
                    o_t += 1
                    if r3.get(k) == "VERIFIED":
                        b_v += 1
                    if r4.get(k) == "VERIFIED":
                        a_v += 1
        print(
            f" {sz:2d}  |    {b_v/o_t*100:5.2f}%    |    {a_v/o_t*100:5.2f}%    |    {b_br/s_t*100:5.2f}%     |    {a_br/s_t*100:5.2f}%"
        )


def run_tiny_sessions_check():
    """Verify N=1,2,3,4 tiny session sanity (two-phone honest test + 3-4 student lab)."""
    cases = [
        ("N=1 lone", {"A": []}, {"A": "UNVERIFIED"}),
        ("N=2 mutual (2-phone test)", {"A": ["B"], "B": ["A"]}, {"A": "VERIFIED", "B": "VERIFIED"}),
        ("N=2 one-way", {"A": ["B"], "B": []}, {"A": "UNVERIFIED", "B": "UNVERIFIED"}),
        ("N=3 triangle", {"A": ["B", "C"], "B": ["A", "C"], "C": ["A", "B"]}, {"A": "VERIFIED", "B": "VERIFIED", "C": "VERIFIED"}),
        ("N=4 lab 4-cycle+diag", {"A": ["B", "D"], "B": ["A", "C", "D"], "C": ["B", "D"], "D": ["A", "B", "C"]}, {"A": "VERIFIED", "B": "VERIFIED", "C": "VERIFIED", "D": "VERIFIED"}),
        ("N=4 2v2 tie", {"A": ["B"], "B": ["A"], "C": ["D"], "D": ["C"]}, {"A": "UNVERIFIED", "B": "UNVERIFIED", "C": "UNVERIFIED", "D": "UNVERIFIED"}),
    ]
    print("\n==================================================================================")
    print("TINY SESSION SANITY CHECKS (v3.1 vs v4.1)")
    print("==================================================================================")
    for name, reps, expected in cases:
        o3 = {r["ble_device_id"]: r["status"] for r in audit_v3(reps)}
        o4 = {r["ble_device_id"]: r["status"] for r in audit_v4(reps)}
        print(f"  {name:26}: v3.1_ok={o3 == expected} | v4_ok={o4 == expected}")


def main():
    scenarios = [
        RFScenario("01. Realistic 1.2m range (-83.8 dBm@1m)", tx_ref_1m=-83.8, trials=120),
        RFScenario("02. Realistic 1.5m range (-81.2 dBm@1m)", tx_ref_1m=-81.2, trials=120),
        RFScenario("03. Realistic 1.8m range (-79.1 dBm@1m)", tx_ref_1m=-79.1, trials=120),
        RFScenario("04. Realistic 2.0m range (-77.9 dBm@1m)", tx_ref_1m=-77.9, trials=120),
        RFScenario("05. Medium 3.5m indoor range (-71.5 dBm@1m)", tx_ref_1m=-71.5, trials=120),
        RFScenario("06. Bimodal Budget/Flagship @ 1.8m", tx_ref_1m=-79.1, bimodal_hw=True, trials=120),
        RFScenario("07. 30% BLE Channel Contention Drops @ 1.8m", tx_ref_1m=-79.1, extra_drop_prob=0.30, trials=120),
        RFScenario("08. Heavy Multipath (sigma=6.0 dB) @ 1.8m", tx_ref_1m=-79.1, sigma_fading=6.0, trials=120),
        RFScenario("09. Hand-Grip Posture Jitter (0-3 dB) @ 1.8m", tx_ref_1m=-79.1, hand_jitter_max=3.0, trials=120),
        RFScenario("10. Half-Empty Scattered Room (25-38 students) @ 2.0m", tx_ref_1m=-77.9, seat_count_range=(25, 38), trials=120),
        RFScenario("11. Wide-Aisle Split (2.0-2.5m aisles) @ 1.8m", tx_ref_1m=-79.1, aisle_range=(2.0, 2.5), trials=120),
        RFScenario("12. 20% Scan-Throttled / Late Phones @ 1.8m", tx_ref_1m=-79.1, throttle_frac=0.20, trials=120),
        RFScenario("13. Asymmetric Deaf/Mute Phones (15%+15% -6dB) @ 2.0m", tx_ref_1m=-77.9, deaf_mute_frac=0.15, trials=120),
        RFScenario("14. Dense Auditorium (120 students, 17 rows) @ 3.5m", tx_ref_1m=-71.5, n_rows=17, trials=60),
    ]

    print("========================================================================================================")
    print("COMPREHENSIVE REAL-WORLD RF & FLUCTUATION BENCHMARK: BEFORE (v3.1) vs AFTER (v4.1)")
    print("Constraints: phones held in hands (no bags), max outside cheater cluster = 3-4 (+ Telegram relay)")
    print("========================================================================================================")
    print(f"{'Scenario':52} | {'BEFORE H%':9} | {'AFTER H%':9} | {'BEFORE B%':9} | {'AFTER B%':9} | {'ms(v3/v4)':11}")
    print("-" * 112)
    for sc in scenarios:
        b = _run_scenario(sc, audit_v3)
        a = _run_scenario(sc, audit_v4)
        print(
            f"{sc.name:52} | {b['honest_pct']:8.2f}% | {a['honest_pct']:8.2f}% | "
            f"{b['breach_pct']:8.2f}% | {a['breach_pct']:8.2f}% | {b['avg_ms']:4.2f}/{a['avg_ms']:4.2f}"
        )

    run_small_lab_15m(trials_per_size=100)
    run_tiny_sessions_check()


if __name__ == "__main__":
    main()
