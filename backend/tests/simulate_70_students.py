# Auditorium Simulation

import math
import random
import time
from typing import Callable, Dict, List, Set, Tuple

from app.services.graph_engine import audit_classroom_mesh


# Audit v3
def audit_v3(reports):
    return audit_classroom_mesh(reports, engine_version="3.1")


# Audit v4
def audit_v4(reports):
    return audit_classroom_mesh(reports, engine_version="4.2")


# Auditorium Simulator
class AuditoriumClassroomSim:
    # Simulation Config
    def __init__(self, seed: int = 42, rssi_cutoff: float = -82.0, max_cluster_spoofers: int = 4, include_relay_attack: bool = False):
        random.seed(seed)
        self.tx_power_ref = -65.0
        self.path_loss_exp = 2.4
        self.rssi_cutoff = rssi_cutoff
        self.max_reported_neighbors = 64
        self.max_cluster_spoofers = max_cluster_spoofers
        self.include_relay_attack = include_relay_attack

    # Classroom Setup
    def generate_classroom_and_spoofers(self, trial_idx: int) -> Tuple[Dict[str, Tuple[float, float]], Dict[str, dict], Set[str], Set[str]]:
        positions = {}
        phone_profiles = {}
        in_class_ids = set()
        spoofer_ids = set()

        # Room Layout
        aisle1_w = random.uniform(1.6, 2.0)
        aisle2_w = random.uniform(1.6, 2.0)
        row_spacing = random.uniform(1.1, 1.25)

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

        scenario_roll = random.random()
        if scenario_roll < 0.50:
            target_students = 70
        elif scenario_roll < 0.80:
            target_students = random.randint(58, 68)
        else:
            target_students = random.randint(48, 57)

        # Seat Grid
        all_seats = []
        for r in range(10):
            y = 2.0 + r * row_spacing
            for c in range(7):
                all_seats.append((r, c, col_x[c], y))

        occupied_seats = random.sample(all_seats, target_students)

        # Student Profiles
        for idx, (r, c, x, y) in enumerate(occupied_seats, 1):
            sid = f"ST{idx:02d}"
            positions[sid] = (x, y)
            in_class_ids.add(sid)

            bank = "LEFT" if c <= 1 else ("CENTER" if c <= 4 else "RIGHT")
            phone_profiles[sid] = {
                "is_offline": False,
                "tx_bias": random.gauss(0, 2.2),
                "rx_bias": random.gauss(0, 2.0),
                "body_shield": random.choice([0.0, 0.0, 2.0, 4.0]),
                "is_spoofer": False,
                "bank": bank,
                "location_type": f"seat_r{r}_c{c}"
            }

        # Offline Students
        num_offline = random.randint(3, 7)
        offline_sids = random.sample(list(in_class_ids), min(num_offline, len(in_class_ids)))
        for sid in offline_sids:
            phone_profiles[sid]["is_offline"] = True

        # Spoofer Placement
        spoofer_configs = [
            ("SP_WIN_1", -1.5, random.uniform(3.0, 6.0), "window_cluster", 10.0),
            ("SP_WIN_2", -1.8, random.uniform(3.5, 6.5), "window_cluster", 10.0),
            ("SP_WIN_3", -2.1, random.uniform(4.0, 7.0), "window_cluster", 10.0),
        ]
        if self.max_cluster_spoofers >= 4:
            spoofer_configs.append(
                ("SP_WIN_4", -1.7, random.uniform(3.2, 6.2), "window_cluster", 10.0)
            )

        spoofer_configs.extend([
            ("SP_DOOR_1", room_x_max + 1.0, random.uniform(1.8, 3.0), "hallway_door", 16.0),
            ("SP_DOOR_2", room_x_max + 1.4, random.uniform(2.2, 3.5), "hallway_door", 16.0),
            ("SP_HALL_1", room_x_max + 1.2, random.uniform(5.5, 8.0), "hallway_walker", 16.0),
            ("SP_HALL_2", room_x_max + 1.5, random.uniform(6.5, 9.0), "hallway_walker", 16.0),
            ("SP_CAF_1", 35.0, 30.0, "cafeteria_clique", 30.0),
            ("SP_CAF_2", 35.5, 30.3, "cafeteria_clique", 30.0),
            ("SP_CAF_3", 35.2, 30.6, "cafeteria_clique", 30.0),
            ("SP_PARK_1", -30.0, -20.0, "parking_lot_lone", 30.0),
        ])
        if self.max_cluster_spoofers >= 4:
            spoofer_configs.append(("SP_CAF_4", 35.7, 30.1, "cafeteria_clique", 30.0))
        if self.include_relay_attack:
            spoofer_configs.append(("SP_RELAY_1", 30.0, -25.0, "telegram_relay", 30.0))

        for sid, sx, sy, ltype, wall_loss in spoofer_configs:
            positions[sid] = (sx, sy)
            spoofer_ids.add(sid)
            phone_profiles[sid] = {
                "is_offline": False,
                "tx_bias": random.gauss(0, 2.5),
                "rx_bias": random.gauss(0, 2.5),
                "body_shield": 0.0,
                "is_spoofer": True,
                "bank": "OUTSIDE",
                "location_type": ltype,
                "wall_loss": wall_loss
            }

        return positions, phone_profiles, in_class_ids, spoofer_ids

    # RSSI Model
    def compute_simulated_rssi(self, id_a: str, id_b: str, pos: Dict[str, Tuple[float, float]], profiles: Dict[str, dict]) -> float:
        xa, ya = pos[id_a]
        xb, yb = pos[id_b]
        distance = math.sqrt((xa - xb) ** 2 + (ya - yb) ** 2)
        if distance < 0.1:
            distance = 0.1

        path_loss = 10.0 * self.path_loss_exp * math.log10(distance)
        rssi = self.tx_power_ref - path_loss

        rssi += profiles[id_a]["tx_bias"]
        rssi += profiles[id_b]["rx_bias"]
        rssi -= profiles[id_a]["body_shield"]
        rssi -= profiles[id_b]["body_shield"]

        # Wall Attenuation
        a_is_spoofer = profiles[id_a]["is_spoofer"]
        b_is_spoofer = profiles[id_b]["is_spoofer"]
        if a_is_spoofer != b_is_spoofer:
            spoofer_prof = profiles[id_a] if a_is_spoofer else profiles[id_b]
            wall_loss = spoofer_prof.get("wall_loss", 16.0)
            rssi -= wall_loss

        # Shadow Fading
        shadow_fading = random.gauss(0.0, 4.0)
        rssi += shadow_fading

        return rssi

    # Report Generation
    def generate_reports(self, trial_idx: int):
        positions, profiles, in_class_ids, spoofer_ids = self.generate_classroom_and_spoofers(trial_idx)
        all_ids = list(positions.keys())
        reports: Dict[str, List[str]] = {}

        # Neighbor Scanning
        for observer in all_ids:
            if profiles[observer]["is_offline"]:
                continue

            observed_peers = []
            for target in all_ids:
                if target == observer:
                    continue

                rssi = self.compute_simulated_rssi(target, observer, positions, profiles)
                if rssi >= self.rssi_cutoff:
                    drop_prob = 0.0
                    if rssi < -76.0:
                        drop_prob = (rssi - (-76.0)) / (-6.0) * 0.40
                    if random.random() > drop_prob:
                        observed_peers.append((target, rssi))

            observed_peers.sort(key=lambda x: x[1], reverse=True)
            top_neighbors = [p[0] for p in observed_peers[:self.max_reported_neighbors]]
            reports[observer] = top_neighbors

        # Relay Attack — injects real online student IDs to simulate off-site list sharing
        if "SP_RELAY_1" in reports:
            online_class = [cid for cid in in_class_ids if not profiles[cid]["is_offline"]]
            forged = random.sample(online_class, min(25, len(online_class)))
            for sp_target in ("SP_RELAY_1", "SP_WIN_4"):
                if sp_target in reports:
                    for fid in forged:
                        if fid not in reports[sp_target]:
                            reports[sp_target].append(fid)
                    reports[sp_target] = reports[sp_target][:self.max_reported_neighbors]

        return reports, positions, profiles, in_class_ids, spoofer_ids

    # Audit Evaluation
    def evaluate_audit(self, reports, profiles, in_class_ids, spoofer_ids, audit_fn: Callable = audit_v3) -> dict:
        t0 = time.perf_counter()
        audit_results = audit_fn(reports)
        elapsed_ms = (time.perf_counter() - t0) * 1000.0
        res_map = {r["ble_device_id"]: r for r in audit_results}

        verified_in_class = 0
        online_in_class = 0
        online_verified_in_class = 0
        quarantined_in_class = 0
        rejected_in_class = 0

        verified_spoofers = 0
        quarantined_spoofers = 0
        rejected_spoofers = 0

        # Spoofer Tallies
        spoofer_details = {}
        for spid in spoofer_ids:
            rec = res_map.get(spid)
            if not rec:
                status = "COMPLETELY_IGNORED"
                method = "NONE"
                rejected_spoofers += 1
            else:
                status = rec["status"]
                method = rec.get("verification_method", "NONE")
                if status == "VERIFIED":
                    verified_spoofers += 1
                elif method in ("MESH_UNANCHORED", "BELOW_THRESHOLD", "PEER_WITNESS"):
                    quarantined_spoofers += 1
                else:
                    rejected_spoofers += 1
            spoofer_details[spid] = {
                "type": profiles[spid]["location_type"],
                "status": status,
                "method": method,
                "claimed": reports.get(spid, []),
                "remarks": rec["remarks"] if rec else "0 reports recorded"
            }

        # Student Tallies
        in_class_details = {}
        for cid in in_class_ids:
            is_off = profiles[cid]["is_offline"]
            if not is_off:
                online_in_class += 1
            rec = res_map.get(cid)
            if not rec:
                status = "DROPPED"
                method = "NONE"
                rejected_in_class += 1
            else:
                status = rec["status"]
                method = rec.get("verification_method", "NONE")
                if status == "VERIFIED":
                    verified_in_class += 1
                    if not is_off:
                        online_verified_in_class += 1
                elif status == "UNVERIFIED":
                    quarantined_in_class += 1
                else:
                    rejected_in_class += 1
            in_class_details[cid] = {
                "bank": profiles[cid]["bank"],
                "is_offline": is_off,
                "status": status,
                "method": method,
                "claimed": reports.get(cid, []),
                "remarks": rec["remarks"] if rec else "No record generated"
            }

        return {
            "elapsed_ms": elapsed_ms,
            "total_in_class": len(in_class_ids),
            "online_in_class": online_in_class,
            "online_verified_in_class": online_verified_in_class,
            "total_spoofers": len(spoofer_ids),
            "verified_in_class": verified_in_class,
            "quarantined_in_class": quarantined_in_class,
            "rejected_in_class": rejected_in_class,
            "verified_spoofers": verified_spoofers,
            "quarantined_spoofers": quarantined_spoofers,
            "rejected_spoofers": rejected_spoofers,
            "spoofer_details": spoofer_details,
            "in_class_details": in_class_details
        }

    # Single Trial
    def run_single_simulation(self, trial_idx: int, audit_fn: Callable = audit_v3) -> dict:
        reports, _, profiles, in_class_ids, spoofer_ids = self.generate_reports(trial_idx)
        return self.evaluate_audit(reports, profiles, in_class_ids, spoofer_ids, audit_fn=audit_fn)


# Monte Carlo
def run_monte_carlo(trials: int = 1000, rssi_cutoff: float = -82.0, max_cluster_spoofers: int = 4, include_relay_attack: bool = True, audit_fn: Callable = audit_v3, label: str = "BEFORE (v3.1)"):
    print("=================================================================")
    print(f"[{label}] {trials:,} MONTE CARLO AUDITORIUM SESSIONS | cutoff={rssi_cutoff} dBm | max_cluster={max_cluster_spoofers} | relay={include_relay_attack}")
    print("=================================================================")

    # Aggregate Counters
    total_in_class = 0
    total_online_in_class = 0
    total_online_verified = 0
    total_verified_innocent = 0
    total_quarantined_innocent = 0
    total_rejected_innocent = 0

    total_spoofers = 0
    total_breaches = 0
    total_quarantined_spoofers = 0
    total_rejected_spoofers = 0
    total_ms = 0.0

    breaches_by_type = {}
    quarantined_by_bank = {"LEFT": 0, "CENTER": 0, "RIGHT": 0}

    # Trial Loop
    for trial in range(trials):
        sim = AuditoriumClassroomSim(
            seed=2000 + trial,
            rssi_cutoff=rssi_cutoff,
            max_cluster_spoofers=max_cluster_spoofers,
            include_relay_attack=include_relay_attack,
        )
        res = sim.run_single_simulation(trial, audit_fn=audit_fn)
        total_ms += res["elapsed_ms"]

        total_in_class += res["total_in_class"]
        total_online_in_class += res["online_in_class"]
        total_online_verified += res["online_verified_in_class"]
        total_verified_innocent += res["verified_in_class"]
        total_quarantined_innocent += res["quarantined_in_class"]
        total_rejected_innocent += res["rejected_in_class"]

        total_spoofers += res["total_spoofers"]
        total_breaches += res["verified_spoofers"]
        total_quarantined_spoofers += res["quarantined_spoofers"]
        total_rejected_spoofers += res["rejected_spoofers"]

        for _, data in res["spoofer_details"].items():
            if data["status"] == "VERIFIED":
                t = data["type"]
                breaches_by_type[t] = breaches_by_type.get(t, 0) + 1

        for _, data in res["in_class_details"].items():
            if not data["is_offline"] and data["status"] == "UNVERIFIED":
                bank = data.get("bank", "UNKNOWN")
                if bank in quarantined_by_bank:
                    quarantined_by_bank[bank] += 1

    # Summary Output
    print(f"Avg Engine Time: {total_ms / trials:.3f} ms/session")
    print(f"CRITICAL SPOOFER BREACHES: {total_breaches} / {total_spoofers} ({total_breaches / total_spoofers * 100:.2f}%)")
    print(f"TOTAL SPOOFER CATCH RATE:  {(total_quarantined_spoofers + total_rejected_spoofers) / total_spoofers * 100:.2f}%")
    print(f"ONLINE HONEST VERIFIED:    {total_online_verified} / {total_online_in_class} ({total_online_verified / total_online_in_class * 100:.2f}%)")
    print(f"ALL IN-CLASS VERIFIED:     {total_verified_innocent} / {total_in_class} ({total_verified_innocent / total_in_class * 100:.2f}%)")
    print(f"Breaches by Threat Category: {breaches_by_type}")
    print(f"Online Honest Flagged by Bank: {quarantined_by_bank}")
    print("=================================================================\n")
    return {
        "avg_ms": total_ms / trials,
        "spoofer_breaches": total_breaches,
        "spoofer_total": total_spoofers,
        "breach_pct": total_breaches / total_spoofers * 100.0,
        "catch_pct": (total_quarantined_spoofers + total_rejected_spoofers) / total_spoofers * 100.0,
        "online_honest_verified": total_online_verified,
        "online_honest_total": total_online_in_class,
        "online_honest_pct": total_online_verified / total_online_in_class * 100.0,
        "breaches_by_type": breaches_by_type,
        "quarantined_by_bank": quarantined_by_bank,
    }


# CLI Entrypoint
if __name__ == "__main__":
    for cutoff in (-82.0, -86.0):
        run_monte_carlo(trials=500, rssi_cutoff=cutoff, max_cluster_spoofers=4, include_relay_attack=True, audit_fn=audit_v3, label=f"BEFORE v3.1 @ {cutoff}dBm")
        run_monte_carlo(trials=500, rssi_cutoff=cutoff, max_cluster_spoofers=4, include_relay_attack=True, audit_fn=audit_v4, label=f"AFTER  v4   @ {cutoff}dBm")
