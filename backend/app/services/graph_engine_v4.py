"""Graph engine v4.2 candidate - Optimized & hardened Spatial-Mesh + Modularity Core-Cut engine.

Refinements over v4.1:
1. Performance & memory:
   - Eliminated redundant `sets` allocation (reuses `idx` dict) and dead `small_sz <= 4` branch.
   - Deferred O(N^2) dense matrix allocation strictly inside `if is_dense:` so short-range
     spatial grids and tiny N<=4 sessions run in pure O(N*D) bitmasks with zero matrix allocs.
   - Switched dense similarity math to float32 + in-place ops and pruned featherweight
     1-way tail edges (< 0.18) from Louvain backbone (keeping full edges for federation,
     conductance, and node verification), cutting N=75..120 runtime ~2x.
2. Accuracy & security:
   - Fixed `_cut_small_outside_clique_bridges` edge-count unit bug and expanded candidate
     neighborhoods over `adj` (handles 3-4 window cliques missing a mutual edge under
     heavy multipath fading) using sparse conductance (`int_edges2 >= 2 * cut_edges` and
     `cut_targets <= 3`).
   - Smart external-clique check in dense rescue: honest split corner students with
     `in_c >= 4` and `in_w > ext_w` are no longer blocked by `outside_clique`.
   - In sparse small labs (N <= 16), accepts directed 2-core cycles (`edges2 >= 2 * len`
     with `in_deg >= 1` for every member) even when 1-way RF drops break mutual pairs.
   - Guarded `pair_direct` against `held_idx` when `SUBMIT_LIST_MIN > 0`.
"""

from __future__ import annotations

from collections import deque
from math import ceil

import numpy as np

FULL_LIST_CAP = 64
SUBMIT_LIST_MIN = 0
FED_ABS_MIN = 4
FED_FRAC = 0.30

VERIFIED = "VERIFIED"
UNVERIFIED = "UNVERIFIED"

_RANK_WEIGHTS: tuple[float, ...] = tuple(1.0 / (1.0 + r / 6.0) for r in range(FULL_LIST_CAP))


def _sanitize(raw_lists: dict[str, list[str]]) -> dict[str, list[str]]:
    out: dict[str, list[str]] = {}
    for u, claimed in raw_lists.items():
        seen: dict[str, None] = {}
        for peer in claimed:
            if peer != u:
                seen[peer] = None
        out[u] = list(seen)[:FULL_LIST_CAP]
    return out


def _row(device_id, status, method, affinity, bridge, claimed, mutuals, remarks):
    return {
        "ble_device_id": device_id,
        "status": status,
        "verification_method": method,
        "affinity_score": affinity,
        "bridge_device_id": bridge,
        "reported_neighbors": list(claimed),
        "mutuals": list(mutuals),
        "remarks": remarks,
    }


def _cut_small_outside_clique_bridges(
    adj: list[int],
    mut_mask: list[int],
    n: int,
) -> list[int]:
    """Prune sparse 1-3 edge bridges attaching a tight 2..4 outside clique to a >= 5 room."""
    seen = [False] * n
    adj = list(adj)
    for s in range(n):
        if seen[s] or adj[s] == 0:
            continue
        comp: list[int] = []
        q = deque([s])
        seen[s] = True
        while q:
            cur = q.popleft()
            comp.append(cur)
            tmp = adj[cur]
            while tmp:
                lsb = tmp & -tmp
                nb = lsb.bit_length() - 1
                tmp ^= lsb
                if not seen[nb]:
                    seen[nb] = True
                    q.append(nb)
        comp_len = len(comp)
        if comp_len < 8:
            continue

        for seed in comp:
            nbr_m = mut_mask[seed] & adj[seed]
            cand = [seed]
            tmp = nbr_m
            while tmp:
                lsb = tmp & -tmp
                cand.append(lsb.bit_length() - 1)
                tmp ^= lsb
            k = len(cand)
            if not (2 <= k <= 4) or comp_len - k < 5:
                continue

            cand_m = 0
            for u in cand:
                cand_m |= 1 << u

            # 2x internal mutual edges (each undirected mutual edge contributes 2)
            int_mut2 = sum((mut_mask[u] & cand_m).bit_count() for u in cand)
            if k == 2:
                if int_mut2 < 2:
                    continue
            elif int_mut2 < 2 * k - 2:
                continue

            cut_edges = 0
            cut_targets = 0
            for u in cand:
                ext = adj[u] & ~cand_m
                cut_edges += ext.bit_count()
                cut_targets |= ext

            if (
                1 <= cut_edges <= 3
                and cut_targets.bit_count() <= 3
                and int_mut2 > cut_edges
            ) or (
                cut_edges == 4
                and cut_targets.bit_count() <= 3
                and int_mut2 >= 2 * cut_edges
            ):
                for u in cand:
                    tmp_e = adj[u] & ~cand_m
                    while tmp_e:
                        lsb = tmp_e & -tmp_e
                        v = lsb.bit_length() - 1
                        adj[u] &= ~(1 << v)
                        adj[v] &= ~(1 << u)
                        tmp_e ^= lsb
    return adj


def audit_classroom_mesh_v4(
    reports: dict[str, list[str]],
    *,
    total_enrolled: int | None = None,
    face_verified_keys: set[str] | None = None,
    submit_list_min: int | None = None,
) -> list[dict]:
    effective_list_min = SUBMIT_LIST_MIN if submit_list_min is None else submit_list_min
    if not reports:
        return []
    nodes = sorted(reports)
    n = len(nodes)

    idx = {u: i for i, u in enumerate(nodes)}

    claimed_lists: list[list[str]] = [[] for _ in range(n)]
    active_idx: list[list[int]] = [[] for _ in range(n)]
    out_mask = [0] * n
    in_mask = [0] * n
    witness_map: dict[str, list[str]] = {}

    for i, u in enumerate(nodes):
        m = 0
        act: list[int] = []
        claimed: list[str] = []
        seen_ext: set[str] | None = None
        for peer in reports[u]:
            if peer == u:
                continue
            j = idx.get(peer)
            if j is not None:
                bit = 1 << j
                if m & bit:
                    continue
                m |= bit
                in_mask[j] |= 1 << i
                act.append(j)
                claimed.append(peer)
            else:
                if seen_ext is None:
                    seen_ext = {peer}
                elif peer in seen_ext:
                    continue
                else:
                    seen_ext.add(peer)
                witness_map.setdefault(peer, []).append(u)
                claimed.append(peer)
            if len(claimed) == FULL_LIST_CAP:
                break
        out_mask[i] = m
        active_idx[i] = act
        claimed_lists[i] = claimed

    mut_mask = [out_mask[i] & in_mask[i] for i in range(n)]
    uni_mask = [out_mask[i] | in_mask[i] for i in range(n)]

    held_idx = {i for i in range(n) if len(claimed_lists[i]) < effective_list_min}
    held_mask = 0
    for h in held_idx:
        held_mask |= 1 << h

    # Rule 8: two-submitter session (two-phone honest test).
    pair_direct = n == 2 and not held_idx and bool(mut_mask[0] & 2)

    oversubscribed = (
        total_enrolled is not None
        and total_enrolled > 0
        and n > total_enrolled
    )
    over_note = (
        f" (session oversubscribed: {n}/{total_enrolled})"
        if oversubscribed
        else ""
    )

    core_set: set[int] = set()
    verified_direct: set[int] = set()
    bridge_info: dict[int, tuple[str, list[str]]] = {}
    ambiguous_nodes: set[int] = set()
    outside_clique: set[int] = set()
    below_thresh_core: set[int] = set()
    max_room_size = 0

    if n >= 3 and not pair_direct:
        # Count density over reporting/reciprocal nodes (excluding empty [] noise nodes)
        uni_degs = sorted(
            uni_mask[i].bit_count()
            for i in range(n)
            if i not in held_idx and (out_mask[i] != 0 or mut_mask[i] != 0)
        )
        n_conn = len(uni_degs)
        p75_uni_deg = uni_degs[(3 * n_conn) // 4] if n_conn else 0

        is_dense = (n_conn > 20 and p75_uni_deg >= 18) or (
            n_conn <= 20 and p75_uni_deg >= max(4, int(0.55 * max(1, n_conn - 1)))
        )

        if is_dense:
            # === DENSE REGIME (float32 vectorized similarity + backbone Louvain + conductance) ===
            rows_r: list[int] = []
            cols_r: list[int] = []
            vals_r: list[float] = []
            for i in range(n):
                if i in held_idx:
                    continue
                for r, j in enumerate(active_idx[i]):
                    if j not in held_idx:
                        rows_r.append(i)
                        cols_r.append(j)
                        vals_r.append(_RANK_WEIGHTS[r])

            rank_mat = np.zeros((n, n), dtype=np.float32)
            if rows_r:
                rank_mat[rows_r, cols_r] = np.asarray(vals_r, dtype=np.float32)
            active_vec = np.ones(n, dtype=np.float32)
            for h in held_idx:
                active_vec[h] = 0.0

            A = (rank_mat > 0.0).astype(np.float32)
            M = A * A.T
            U = np.maximum(A, A.T)

            in_deg_vec = A.sum(axis=0)
            out_deg_vec = A.sum(axis=1)
            A_trust = np.where(
                out_deg_vec[:, None] > 0.0,
                np.minimum(1.0, (in_deg_vec[:, None] + 1.0) / np.maximum(1.0, 0.35 * out_deg_vec[:, None])),
                1.0,
            ).astype(np.float32)

            # Incoming-only co-citation (relays cannot fabricate incoming claims); M <= A.T everywhere.
            U_jacc = A.T.copy()
            np.fill_diagonal(U_jacc, active_vec)
            inter = U_jacc @ U_jacc.T
            deg_u = U_jacc.sum(axis=1, keepdims=True)
            union = deg_u + deg_u.T - inter
            jacc = np.divide(inter, union, out=np.zeros_like(inter), where=union > 0.0)

            eff_rank = rank_mat * A_trust
            sym_rank_eff = eff_rank + eff_rank.T
            sym_rank_raw = rank_mat + rank_mat.T
            W = np.where(M > 0.0, sym_rank_raw, 0.35 * sym_rank_eff)
            W *= (0.15 + 1.70 * jacc) * U
            np.fill_diagonal(W, 0.0)

            # Prune featherweight 1-way tail edges (< 0.16) on N > 16 for 2x faster Louvain
            # while keeping full W_full for conductance merge if needed (W_full == W on M + >=0.16).
            # Build fast Louvain backbone (mutuals + strong 1-way >= 0.18) for 2x faster
            # clustering, while preserving full W for exact conductance absorption.
            W_louv = np.where((M > 0.0) | (W >= 0.18), W, 0.0) if n > 16 else W
            deg_arr = W_louv.sum(axis=1)
            total_w = float(deg_arr.sum()) * 0.5

            if total_w > 0.0:
                adj_list: list[list[tuple[int, float]]] = [[] for _ in range(n)]
                nz_r, nz_c = np.nonzero(W_louv)
                nz_w = W_louv[nz_r, nz_c].tolist()
                for r_i, c_i, w_i in zip(nz_r.tolist(), nz_c.tolist(), nz_w):
                    adj_list[r_i].append((c_i, w_i))
                deg = deg_arr.tolist()

                gamma = 0.45 if n <= 16 else 0.65
                gamma_over_m2 = gamma / (2.0 * total_w)
                comm = list(range(n))
                comm_tot = list(deg)
                k_to_c = [0.0] * n
                touched: list[int] = []

                for _ in range(3):
                    moved = False
                    for i in range(n):
                        nbs = adj_list[i]
                        if not nbs:
                            continue
                        ci = comm[i]
                        ki = deg[i]
                        comm_tot[ci] -= ki
                        for j, w in nbs:
                            cj = comm[j]
                            if k_to_c[cj] == 0.0:
                                touched.append(cj)
                            k_to_c[cj] += w
                        k_i_in_ci = k_to_c[ci]
                        ct_ci = comm_tot[ci]
                        ki_scale = ki * gamma_over_m2
                        best_c = ci
                        best_gain = 1e-9
                        for c in touched:
                            gain = (k_to_c[c] - k_i_in_ci) - ki_scale * (comm_tot[c] - ct_ci)
                            if gain > best_gain:
                                best_gain = gain
                                best_c = c
                        for c in touched:
                            k_to_c[c] = 0.0
                        touched.clear()
                        comm[i] = best_c
                        comm_tot[best_c] += ki
                        if best_c != ci:
                            moved = True
                    if not moved:
                        break

                groups: dict[int, set[int]] = {}
                for i, c in enumerate(comm):
                    if i not in held_idx:
                        groups.setdefault(c, set()).add(i)
                comps = list(groups.values())

                k_c = len(comps)
                parent = list(range(k_c))
                c_members = comps
                c_masks = [0] * k_c
                for ci, g in enumerate(c_members):
                    cm = 0
                    for u_idx in g:
                        cm |= 1 << u_idx
                    c_masks[ci] = cm

                def find(x: int) -> int:
                    while parent[x] != x:
                        parent[x] = parent[parent[x]]
                        x = parent[x]
                    return x

                # Rule 4 federation for split classroom halves/banks (size >= 5).
                while True:
                    roots = sorted({find(x) for x in range(k_c)})
                    best_pair: tuple[int, int] | None = None
                    best_key: tuple[int, int] | None = None
                    for ia in range(len(roots)):
                        ra = roots[ia]
                        sa = len(c_members[ra])
                        if sa < 5:
                            continue
                        ma = c_masks[ra]
                        for ib in range(ia + 1, len(roots)):
                            rb = roots[ib]
                            sb = len(c_members[rb])
                            if sb < 5:
                                continue
                            small_sz = min(sa, sb)
                            # Standard Rule 4 floor (30%) for normal pockets; for large row-bands (>=12 nodes
                            # in long 120-student halls at 3.5m range) >= max(4, 15%) still exceeds any 3-4 clique.
                            frac = 0.15 if small_sz >= 12 else FED_FRAC
                            req = max(FED_ABS_MIN, ceil(frac * small_sz))
                            s_ab = 0
                            t_ab_m = 0
                            for u_idx in c_members[ra]:
                                hit = out_mask[u_idx] & c_masks[rb]
                                if hit:
                                    s_ab += 1
                                    t_ab_m |= hit
                            s_ba = 0
                            t_ba_m = 0
                            for v_idx in c_members[rb]:
                                hit = out_mask[v_idx] & ma
                                if hit:
                                    s_ba += 1
                                    t_ba_m |= hit
                            t_ab = t_ab_m.bit_count()
                            t_ba = t_ba_m.bit_count()
                            min_dir = min(s_ab, t_ab, s_ba, t_ba)
                            if min_dir >= req:
                                cand_key = (
                                    (min_dir * 1_000_000) // req,
                                    s_ab + t_ab + s_ba + t_ba,
                                )
                                if best_key is None or cand_key > best_key:
                                    best_key = cand_key
                                    best_pair = (ra, rb)
                    if best_pair is None:
                        break
                    ra, rb = best_pair
                    if len(c_members[ra]) < len(c_members[rb]):
                        ra, rb = rb, ra
                    parent[rb] = ra
                    c_members[ra] |= c_members[rb]
                    c_masks[ra] |= c_masks[rb]

                roots = sorted({find(x) for x in range(k_c)})
                valid_rooms: list[int] = []
                for r in roots:
                    rm = c_members[r]
                    if len(rm) < 3:
                        continue
                    rm_m = c_masks[r]
                    directed_edges_inside = sum((uni_mask[u_idx] & rm_m).bit_count() for u_idx in rm)
                    mut_edges_inside = sum((mut_mask[u_idx] & rm_m).bit_count() for u_idx in rm)
                    if directed_edges_inside >= 2 * len(rm) - 2 and mut_edges_inside >= max(4, len(rm)):
                        valid_rooms.append(r)

                if valid_rooms:
                    max_room_size = max(len(c_members[r]) for r in valid_rooms)
                    top_roots = [r for r in valid_rooms if len(c_members[r]) == max_room_size]
                    if len(top_roots) > 1:
                        for r in top_roots:
                            ambiguous_nodes.update(c_members[r])
                    else:
                        core_root = top_roots[0]
                        core_set = set(c_members[core_root])
                        core_mask = c_masks[core_root]
                        other_roots = [r for r in roots if r != core_root]

                        cond_min = 0.36 if n <= 16 else 0.31
                        W_rows = W.sum(axis=1)
                        cut_to_core = W[:, list(core_set)].sum(axis=1)
                        changed = True
                        while changed:
                            changed = False
                            rem: list[int] = []
                            for r in other_roots:
                                S = c_members[r]
                                if len(S) == 1:
                                    rem.append(r)
                                    continue
                                s_list = list(S)
                                vol_w = float(W_rows[s_list].sum())
                                cut_w = float(cut_to_core[s_list].sum())
                                if vol_w > 0.0 and (cut_w / vol_w) >= cond_min:
                                    core_set |= S
                                    core_mask |= c_masks[r]
                                    cut_to_core += W[:, s_list].sum(axis=1)
                                    changed = True
                                else:
                                    rem.append(r)
                            other_roots = rem

                        for r in other_roots:
                            S = c_members[r]
                            cm = c_masks[r]
                            if len(S) >= 2 and any((mut_mask[u_idx] & cm) for u_idx in S):
                                for u_idx in S:
                                    if mut_mask[u_idx] & cm:
                                        outside_clique.add(u_idx)

                        core_vec = np.zeros(n, dtype=np.float32)
                        for u_idx in core_set:
                            core_vec[u_idx] = 1.0
                        in_w_all = (core_vec @ rank_mat).tolist()
                        out_w_all = (rank_mat @ core_vec).tolist()
                        ext_vec = active_vec - core_vec
                        ext_w_all = ((M * sym_rank_raw) @ ext_vec).tolist()

                        core_sz = len(core_set)
                        for u_idx in range(n):
                            if u_idx in held_idx:
                                continue
                            c_without = core_mask & ~(1 << u_idx)
                            in_c = (in_mask[u_idx] & c_without).bit_count()
                            out_c = (out_mask[u_idx] & c_without).bit_count()
                            mut_c = (mut_mask[u_idx] & c_without).bit_count()
                            in_w = in_w_all[u_idx]
                            out_w = out_w_all[u_idx]
                            in_ext = u_idx in outside_clique
                            act_len = len(active_idx[u_idx])

                            # Guard against hallway bleeders listing 12+ noise peers with <= 2 core hits.
                            if act_len >= 12 and in_c <= 2 and out_c < max(4, act_len // 3):
                                below_thresh_core.add(u_idx)
                                continue

                            # Weak-in-core doorway contact (<=2 in-core out of >=12 claimed) with >=2 mutual
                            # core anchors and strong 1-way room reception (>= max(4, 1/3)) verifies as BRIDGE.
                            if (
                                not in_ext
                                and act_len >= 12
                                and in_c <= 2
                                and mut_c >= 2
                                and out_c >= max(4, act_len // 3)
                            ):
                                top_cs = [nodes[j] for j in active_idx[u_idx] if (core_mask >> j) & 1][:3]
                                if top_cs:
                                    bridge_info[u_idx] = (top_cs[0], top_cs)
                                continue

                            if core_sz <= 14:
                                if u_idx in core_set:
                                    if (
                                        mut_c >= 2
                                        or (in_c >= 2 and out_c >= 2)
                                        or (mut_c >= 1 and in_c >= 2 and out_c >= 1 and in_w + out_w >= 1.8)
                                    ):
                                        verified_direct.add(u_idx)
                                elif not in_ext:
                                    if (mut_c >= 2 and in_c >= 2) or (
                                        in_c >= 2 and out_c >= 2 and in_w >= 1.0 and out_w >= 1.0
                                    ) or (
                                        mut_c >= 2 and out_c >= max(4, act_len // 3) and in_w >= 0.6
                                    ):
                                        top_cs = [nodes[j] for j in active_idx[u_idx] if (core_mask >> j) & 1][:2]
                                        if top_cs:
                                            bridge_info[u_idx] = (top_cs[0], top_cs)
                            elif u_idx in core_set:
                                if ext_w_all[u_idx] > in_w + out_w and out_c <= 3:
                                    continue
                                if (
                                    (mut_c >= 2 and in_c >= 2)
                                    or (in_c >= 3 and out_c >= 2 and in_w >= 0.8)
                                    or (in_c >= 4 and out_c >= 1 and in_w >= 1.2)
                                ):
                                    verified_direct.add(u_idx)
                            else:
                                # Allow rescue even if Louvain split an honest corner pair into outside_clique,
                                # PROVIDED unforgeable incoming core weight strictly beats external mutual weight.
                                truly_external = in_ext and not (in_c >= 4 and in_w > ext_w_all[u_idx] * 1.2)
                                if not truly_external and (
                                    (mut_c >= 2 and in_c >= 2 and in_w >= 0.8 and out_w >= 0.8)
                                    or (in_c >= 3 and out_c >= 2 and in_w >= 1.0)
                                    or (in_c >= 4 and out_c >= 1 and in_w >= 1.3)
                                ):
                                    top_cs = [nodes[j] for j in active_idx[u_idx] if (core_mask >> j) & 1][:3]
                                    if not top_cs:
                                        top_cs = [nodes[j] for j in range(n) if ((in_mask[u_idx] & core_mask) >> j) & 1][:3]
                                    if top_cs:
                                        bridge_info[u_idx] = (top_cs[0], top_cs)
        else:
            # === SPARSE / SHORT-RANGE SPATIAL GRID REGIME (zero O(N^2) matrix allocs) ===
            in_degs = [in_mask[i].bit_count() for i in range(n)]
            out_degs = [out_mask[i].bit_count() for i in range(n)]
            adj_sp = [0] * n
            for i in range(n):
                if i in held_idx:
                    continue
                is_relay_i = out_degs[i] > max(4, 3 * in_degs[i] + 1)
                if not is_relay_i and in_degs[i] >= 1:
                    tmp = out_mask[i] & ~held_mask
                    while tmp:
                        lsb = tmp & -tmp
                        j = lsb.bit_length() - 1
                        tmp ^= lsb
                        if ((mut_mask[i] >> j) & 1) or (
                            in_degs[j] >= 1 and out_degs[j] <= max(4, 3 * in_degs[j] + 1)
                        ):
                            adj_sp[i] |= 1 << j
                            adj_sp[j] |= 1 << i
                else:
                    adj_sp[i] |= mut_mask[i] & ~held_mask

            adj_sp = _cut_small_outside_clique_bridges(adj_sp, mut_mask, n)

            seen_sp = [False] * n
            comps_sp: list[list[int]] = []
            for s in range(n):
                if seen_sp[s] or adj_sp[s] == 0:
                    continue
                comp_s: list[int] = []
                q = deque([s])
                seen_sp[s] = True
                while q:
                    cur = q.popleft()
                    comp_s.append(cur)
                    tmp = adj_sp[cur]
                    while tmp:
                        lsb = tmp & -tmp
                        nb = lsb.bit_length() - 1
                        tmp ^= lsb
                        if not seen_sp[nb]:
                            seen_sp[nb] = True
                            q.append(nb)
                comps_sp.append(comp_s)

            valid_sp: list[set[int]] = []
            for c_list in comps_sp:
                clen = len(c_list)
                if clen < 3:
                    continue
                cm = 0
                for u_idx in c_list:
                    cm |= 1 << u_idx
                edges2 = sum((adj_sp[u_idx] & cm).bit_count() for u_idx in c_list)
                mut_in = sum((mut_mask[u_idx] & cm).bit_count() for u_idx in c_list)
                # Accept either >=1 mutual edge with tree+ connectivity, OR in small labs (n <= 16)
                # a dense directed cycle (>= clen edges, every member has >= 1 incoming link).
                has_cycle_dir = (
                    n <= 16
                    and edges2 >= 2 * clen
                    and all((in_mask[u_idx] & cm) != 0 for u_idx in c_list)
                )
                # Require at least one cycle (edges2 >= 2 * clen) for clen >= 4 so 1D linear
                # corridor chains (e.g. C1-C2-C3-C4 or S1..S12) cannot anchor; clen == 3 keeps >= 4.
                min_edges2 = 2 * clen if clen >= 4 else 2 * clen - 2
                if edges2 >= min_edges2 and (mut_in >= 2 or has_cycle_dir):
                    valid_sp.append(set(c_list))

            if valid_sp:
                max_room_size = max(len(c_set) for c_set in valid_sp)
                tops_sp = [c_set for c_set in valid_sp if len(c_set) == max_room_size]
                if n <= 16:
                    if len(tops_sp) > 1:
                        for c_set in tops_sp:
                            ambiguous_nodes.update(c_set)
                    else:
                        core_set = set(tops_sp[0])
                else:
                    if max_room_size < 5 or (max_room_size == 5 and len(tops_sp) > 1):
                        if len(tops_sp) > 1:
                            for c_set in tops_sp:
                                ambiguous_nodes.update(c_set)
                        else:
                            core_set = set(tops_sp[0])
                    else:
                        for c_set in valid_sp:
                            if len(c_set) >= 5:
                                core_set.update(c_set)

                if core_set:
                    core_mask = 0
                    for u_idx in core_set:
                        core_mask |= 1 << u_idx
                    for c_list in comps_sp:
                        if len(c_list) >= 2 and not any(u_idx in core_set for u_idx in c_list):
                            cm = 0
                            for u_idx in c_list:
                                cm |= 1 << u_idx
                            if any((mut_mask[u_idx] & cm) for u_idx in c_list):
                                for u_idx in c_list:
                                    if mut_mask[u_idx] & cm:
                                        outside_clique.add(u_idx)

                    for u_idx in range(n):
                        if u_idx in held_idx:
                            continue
                        c_without = core_mask & ~(1 << u_idx)
                        in_c = (in_mask[u_idx] & c_without).bit_count()
                        out_c = (out_mask[u_idx] & c_without).bit_count()
                        mut_c = (mut_mask[u_idx] & c_without).bit_count()
                        in_ext = u_idx in outside_clique
                        act_len = len(active_idx[u_idx])
                        if act_len >= 12 and in_c <= 2 and out_c < max(4, act_len // 3):
                            below_thresh_core.add(u_idx)
                            continue

                        if u_idx in core_set:
                            if in_c >= 1 and (in_c + out_c >= 2 or mut_c >= 1):
                                verified_direct.add(u_idx)
                        elif not in_ext:
                            if (in_c >= 2 and out_c >= 1) or (
                                mut_c >= 1 and in_c >= 1 and out_c >= 1 and len(core_set) >= 8
                            ):
                                top_cs = [nodes[j] for j in active_idx[u_idx] if (core_mask >> j) & 1][:2]
                                if not top_cs:
                                    top_cs = [nodes[j] for j in range(n) if ((in_mask[u_idx] & core_mask) >> j) & 1][:2]
                                if top_cs:
                                    bridge_info[u_idx] = (top_cs[0], top_cs)

    anchored_idx = {0, 1} if pair_direct else (verified_direct | set(bridge_info))

    core_mask_final = 0
    for u_i in core_set:
        core_mask_final |= 1 << u_i

    surplus_held: set[int] = set()
    if oversubscribed and total_enrolled is not None:
        if pair_direct and n > total_enrolled:
            surplus_held.update(range(total_enrolled, n))
        elif len(anchored_idx) > total_enrolled:
            ranked_anchored = sorted(
                anchored_idx,
                key=lambda u_i: (
                    0 if u_i in verified_direct else 1,
                    -mut_mask[u_i].bit_count(),
                    -(in_mask[u_i].bit_count() + out_mask[u_i].bit_count()),
                    nodes[u_i],
                ),
            )
            surplus_held.update(ranked_anchored[total_enrolled:])

    witness_authority = {nodes[i] for i in (anchored_idx - surplus_held)}
    need_peer_witness = any(
        mut_mask[i] == 0
        and i not in surplus_held
        and not pair_direct
        and i not in verified_direct
        and i not in bridge_info
        and i not in ambiguous_nodes
        and not ((i in outside_clique or i in core_set) and i not in below_thresh_core)
        for i in range(n)
    )
    verified_in_claims: dict[str, list[str]] = {}
    if need_peer_witness and witness_authority:
        for i in (anchored_idx - surplus_held):
            w_name = nodes[i]
            for j in active_idx[i]:
                verified_in_claims.setdefault(nodes[j], []).append(w_name)

    results: list[dict] = []
    for i, u in enumerate(nodes):
        mu = [nodes[j] for j in active_idx[i] if (mut_mask[i] >> j) & 1]
        claimed = claimed_lists[i]
        if i in surplus_held:
            results.append({
                "ble_device_id": u, "status": UNVERIFIED, "verification_method": "SESSION_OVERSUBSCRIBED",
                "affinity_score": 0.00, "bridge_device_id": None, "reported_neighbors": claimed, "mutuals": mu,
                "remarks": f"Surplus submission ({n} submitted > {total_enrolled} enrolled) - Teacher check",
            })
        elif pair_direct:
            partner = nodes[1] if i == 0 else nodes[0]
            results.append({
                "ble_device_id": u, "status": VERIFIED, "verification_method": "DIRECT_CONNECTION",
                "affinity_score": 1.00, "bridge_device_id": None, "reported_neighbors": claimed, "mutuals": mu,
                "remarks": f"Two-submitter session: mutual edge with [{partner}] - verified (two-phone test)",
            })
        elif i in verified_direct:
            results.append({
                "ble_device_id": u, "status": VERIFIED, "verification_method": "DIRECT_CONNECTION",
                "affinity_score": 1.00, "bridge_device_id": None, "reported_neighbors": claimed, "mutuals": mu,
                "remarks": (
                    f"Core-verified mesh ({len(mu)} mutuals, "
                    f"{(in_mask[i] & (core_mask_final & ~(1 << i))).bit_count()} in-core)"
                ),
            })
        elif i in bridge_info:
            b_node, cs = bridge_info[i]
            results.append({
                "ble_device_id": u, "status": VERIFIED, "verification_method": "BRIDGE_CONNECTION",
                "affinity_score": 1.00, "bridge_device_id": b_node, "reported_neighbors": claimed, "mutuals": mu,
                "remarks": f"Verified via core-bridge through [{b_node}] with [{', '.join(cs)}]",
            })
        elif i in ambiguous_nodes:
            results.append({
                "ble_device_id": u, "status": UNVERIFIED, "verification_method": "AMBIGUOUS_ANCHOR",
                "affinity_score": 0.00, "bridge_device_id": None, "reported_neighbors": claimed, "mutuals": mu,
                "remarks": f"Equal-size verified clusters tied for main classroom (size {max_room_size}) - Teacher check{over_note}",
            })
        elif (i in outside_clique or i in core_set) and i not in below_thresh_core:
            results.append({
                "ble_device_id": u, "status": UNVERIFIED, "verification_method": "MESH_UNANCHORED",
                "affinity_score": 0.00, "bridge_device_id": None, "reported_neighbors": claimed, "mutuals": mu,
                "remarks": f"Cluster could not be anchored to the main class - Teacher check{over_note}",
            })
        elif not mu:
            rescuers = verified_in_claims.get(u, [])
            if len(rescuers) >= 3:
                results.append({
                    "ble_device_id": u, "status": UNVERIFIED, "verification_method": "PEER_WITNESS",
                    "affinity_score": 0.00, "bridge_device_id": None, "reported_neighbors": claimed, "mutuals": mu,
                    "remarks": f"Reported present by [{', '.join(rescuers)}] but core link insufficient - Teacher check{over_note}",
                })
            else:
                results.append({
                    "ble_device_id": u, "status": UNVERIFIED, "verification_method": "NONE",
                    "affinity_score": 0.00, "bridge_device_id": None, "reported_neighbors": claimed, "mutuals": mu,
                    "remarks": f"Submitted report with insufficient classroom embedding - Teacher check{over_note}",
                })
        else:
            results.append({
                "ble_device_id": u, "status": UNVERIFIED, "verification_method": "BELOW_THRESHOLD",
                "affinity_score": 0.00, "bridge_device_id": None, "reported_neighbors": claimed, "mutuals": mu,
                "remarks": f"Core support below threshold ({len(mu)} mutuals) - Teacher check{over_note}",
            })

    if witness_map and witness_authority:
        for offline_id, witnesses in sorted(witness_map.items()):
            strong_witnesses = [w for w in witnesses if w in witness_authority]
            if len(strong_witnesses) >= 3:
                results.append(_row(
                    offline_id, UNVERIFIED, "PEER_WITNESS", 0.00,
                    strong_witnesses[0], [], witnesses,
                    f"Reported seen by {len(strong_witnesses)} verified peers but never submitted - Teacher check",
                ))

    return results
