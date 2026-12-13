# Mesh Engine v3

from collections import deque
from math import ceil

# Mesh Constants
FULL_LIST_CAP = 64
DIRECT_THRESHOLD_CAP = 10
SUBMIT_LIST_MIN = 0
FED_ABS_MIN = 4
FED_FRAC = 0.30

VERIFIED = "VERIFIED"
UNVERIFIED = "UNVERIFIED"


# Mutual Threshold — caps direct requirement at 10 for large rooms
def _threshold(n: int) -> int:
    if n <= 1:
        return 1
    if n == 2 or n == 3:
        return 2
    return min(DIRECT_THRESHOLD_CAP, (n + 1) // 2)


# List Sanitization — preserves scan order while removing self-links and capping at 64
def _sanitize(raw_lists: dict[str, list[str]]) -> dict[str, list[str]]:
    out: dict[str, list[str]] = {}
    for u, claimed in raw_lists.items():
        seen: dict[str, None] = {}
        for peer in claimed:
            if peer != u:
                seen[peer] = None
        out[u] = list(seen)[:FULL_LIST_CAP]
    return out


# Mesh Audit
def audit_classroom_mesh_v3(
    reports: dict[str, list[str]],
    *,
    total_enrolled: int | None = None,
    face_verified_keys: set[str] | None = None,
    submit_list_min: int | None = None,
) -> list[dict]:
    # Peer Indexing
    effective_list_min = SUBMIT_LIST_MIN if submit_list_min is None else submit_list_min
    lists = _sanitize(reports)
    sets = {u: set(l) for u, l in lists.items()}

    active_peers = {u: [v for v in lists[u] if v in lists] for u in lists}
    active_rank_of = {u: {v: idx for idx, v in enumerate(active_peers[u])} for u in lists}
    rank_of = {u: {v: idx for idx, v in enumerate(l)} for u, l in lists.items()}

    # Triangle Corroboration — restricts mutual edges to 3-cliques so isolated fake pairs cannot verify
    mut = {u: [v for v in active_peers[u] if u in sets[v]] for u in lists}
    mutset = {u: set(peers) for u, peers in mut.items()}

    corroborated_pairs: set[tuple[str, str]] = set()
    for u, peers in mut.items():
        ms_u = mutset[u]
        for v in peers:
            if u < v and not ms_u.isdisjoint(mutset[v]):
                corroborated_pairs.add((u, v))
    strong = {
        u: [v for v in mut[u] if (u, v) in corroborated_pairs or (v, u) in corroborated_pairs]
        for u in lists
    }
    m = {u: len(strong[u]) for u in lists}
    t_of = {u: _threshold(len(active_peers[u])) for u in lists}

    # Direct Verification — accepts top-ranked local cores so far-edge noise does not inflate thresholds
    held = {u for u in lists if len(lists[u]) < effective_list_min}
    direct: set[str] = set()
    for u in lists:
        if u in held:
            continue
        if m[u] >= t_of[u]:
            direct.add(u)
        elif len(active_peers[u]) >= 6 and m[u] >= 3:
            core_k = min(12, max(4, len(active_peers[u]) // 2))
            strong_in_core = sum(1 for v in strong[u] if active_rank_of[u][v] < core_k)
            if strong_in_core >= _threshold(core_k):
                direct.add(u)

    # Bridge Verification — promotes 1-hop neighbors of direct nodes via 2-hop witnesses
    bridge_verified: set[str] = set()
    bridge_info: dict[str, tuple[str, list[str]]] = {}
    for u in lists:
        if u in direct or u in held:
            continue
        mu = strong[u]
        if not mu:
            continue
        mu_set = set(mu)
        need = max(1, t_of[u] - len(mu))
        allow_blind_2hop = len(mu) * 2 >= t_of[u]
        witness_rank: dict[str, int] = {}
        best_bridge: str | None = None
        best_score: tuple[int, int] | None = None
        for b in mu:
            if b not in direct:
                continue
            contrib = 0
            for c in strong[b]:
                if c != u and c not in mu_set:
                    has_direct_link = (c in sets[u]) or (u in sets[c])
                    if not has_direct_link and not allow_blind_2hop:
                        continue
                    contrib += 1
                    r = rank_of[b][c]
                    prev = witness_rank.get(c)
                    if prev is None or r < prev:
                        witness_rank[c] = r
            if contrib > 0:
                score = (-contrib, rank_of[u][b])
                if best_score is None or score < best_score:
                    best_score = score
                    best_bridge = b
        if best_bridge is not None and len(witness_rank) >= need:
            bridge_verified.add(u)
            ordered_cs = sorted(witness_rank, key=lambda c: (witness_rank[c], c))
            bridge_info[u] = (best_bridge, ordered_cs[:need])

    verified = direct | bridge_verified

    # Connected Components
    adjacency = {u: [v for v in strong[u] if v in verified] for u in verified}
    comps = _components(adjacency)
    comp_of = {u: i for i, comp in enumerate(comps) for u in comp}

    # Room Federation — merges components only when bidirectional claim floors hold
    n = len(comps)
    parent = list(range(n))

    # Disjoint-Set Lookup
    def find(x: int) -> int:
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    size = [len(comp) for comp in comps]
    root_min = list(range(n))

    # Cross-Component Claims
    cross_out: dict[int, dict[int, tuple[set[str], set[str]]]] = {}
    in_nbrs: dict[int, set[int]] = {}
    for u in verified:
        i = comp_of[u]
        for v in lists[u]:
            if v in verified:
                j = comp_of[v]
                if j != i:
                    entry = cross_out.setdefault(i, {}).get(j)
                    if entry is None:
                        entry = (set(), set())
                        cross_out[i][j] = entry
                        in_nbrs.setdefault(j, set()).add(i)
                    entry[0].add(u)
                    entry[1].add(v)

    # Greedy Merge
    active_roots = set(range(n))
    merged = True
    while merged:
        merged = False
        best_pair: tuple[int, int] | None = None
        best_key: tuple[int, int, int, int] | None = None
        for ra in active_roots:
            out_a = cross_out.get(ra)
            if not out_a:
                continue
            for rb in out_a:
                if rb <= ra or rb not in active_roots:
                    continue
                out_b = cross_out.get(rb)
                if not out_b or ra not in out_b:
                    continue
                req = max(
                    FED_ABS_MIN,
                    ceil(FED_FRAC * min(size[ra], size[rb])),
                )
                s_ab, t_ab = out_a[rb]
                s_ba, t_ba = out_b[ra]
                min_claims = min(len(s_ab), len(t_ab), len(s_ba), len(t_ba))
                if min_claims >= req:
                    total_claims = len(s_ab) + len(t_ab) + len(s_ba) + len(t_ba)
                    cand_key = (
                        (min_claims * 1_000_000) // req,
                        total_claims,
                        -min(root_min[ra], root_min[rb]),
                        -max(root_min[ra], root_min[rb]),
                    )
                    if best_key is None or cand_key > best_key:
                        best_key = cand_key
                        best_pair = (ra, rb)

        if best_pair is not None:
            ra, rb = best_pair
            small, big = (ra, rb) if size[ra] <= size[rb] else (rb, ra)
            parent[small] = big
            size[big] += size[small]
            root_min[big] = min(root_min[big], root_min[small])
            active_roots.discard(small)

            cross_out.get(small, {}).pop(big, None)
            cross_out.get(big, {}).pop(small, None)
            in_nbrs.get(small, set()).discard(big)
            in_nbrs.get(big, set()).discard(small)

            for k, (sk, tk) in cross_out.pop(small, {}).items():
                in_nbrs.get(k, set()).discard(small)
                in_nbrs.setdefault(k, set()).add(big)
                dest = cross_out.setdefault(big, {}).get(k)
                if dest is None:
                    cross_out[big][k] = (sk, tk)
                else:
                    dest[0].update(sk)
                    dest[1].update(tk)

            for k in in_nbrs.pop(small, ()):
                sk, tk = cross_out[k].pop(small)
                in_nbrs.setdefault(big, set()).add(k)
                dest = cross_out[k].get(big)
                if dest is None:
                    cross_out[k][big] = (sk, tk)
                else:
                    dest[0].update(sk)
                    dest[1].update(tk)

            merged = True

    # Room Anchoring — rejects tied top rooms to prevent split-brain anchoring
    rooms: dict[int, set[str]] = {}
    for i in range(n):
        r = find(i)
        rooms.setdefault(r, set()).update(comps[i])

    pair_ids = sorted(lists)
    pair_direct = (
        len(pair_ids) == 2
        and pair_ids[1] in sets[pair_ids[0]]
        and pair_ids[0] in sets[pair_ids[1]]
    )

    oversubscribed = (
        total_enrolled is not None
        and total_enrolled > 0
        and len(reports) > total_enrolled
    )
    anchored: set[str] = set()
    ambiguous_anchor_nodes: set[str] = set()
    max_room_size = 0
    if n:
        max_room_size = max(len(members) for members in rooms.values())
        top_roots = [r for r, members in rooms.items() if len(members) == max_room_size]
        if len(top_roots) == 1:
            anchored = rooms[top_roots[0]]
        else:
            for r in top_roots:
                ambiguous_anchor_nodes.update(rooms[r])

    # Surplus Holding — drops weakest anchored nodes when submissions exceed enrolled count
    surplus_held: set[str] = set()
    if oversubscribed:
        if pair_direct and len(pair_ids) > total_enrolled:
            surplus_held.update(pair_ids[total_enrolled:])
        elif len(anchored) > total_enrolled:
            ranked_anchored = sorted(
                anchored,
                key=lambda u: (0 if u in direct else 1, -m[u], t_of[u] - m[u], u),
            )
            surplus_held.update(ranked_anchored[total_enrolled:])

    # Witness Collection
    witness_authority = set(pair_ids) if pair_direct else anchored
    verified_in_claims: dict[str, list[str]] = {}
    for v in sorted(lists):
        if v not in witness_authority:
            continue
        for peer in lists[v]:
            if peer in lists:
                verified_in_claims.setdefault(peer, []).append(v)

    over_note = (
        f" (session oversubscribed: {len(reports)}/{total_enrolled})"
        if oversubscribed
        else ""
    )

    # Verdict Assembly
    results: list[dict] = []
    for u in sorted(lists):
        mu = strong[u]
        if u in surplus_held:
            results.append(_row(
                u, UNVERIFIED, "SESSION_OVERSUBSCRIBED", 0.00, None,
                lists[u], mu,
                f"Surplus submission ({len(reports)} submitted > "
                f"{total_enrolled} enrolled) - Teacher check",
            ))
        elif pair_direct:
            partner = pair_ids[1] if u == pair_ids[0] else pair_ids[0]
            results.append(_row(
                u, VERIFIED, "DIRECT_CONNECTION", 1.00, None,
                lists[u], mut[u],
                f"Two-submitter session: mutual edge with [{partner}] - "
                f"verified (two-phone test)",
            ))
        elif u in anchored:
            if u in direct:
                results.append(_row(
                    u, VERIFIED, "DIRECT_CONNECTION", 1.00, None,
                    lists[u], mu,
                    f"Direct mutual with [{', '.join(mu)}] "
                    f"({m[u]}/{t_of[u]} threshold met)",
                ))
            else:
                b_node, cs = bridge_info[u]
                results.append(_row(
                    u, VERIFIED, "BRIDGE_CONNECTION", 1.00, b_node,
                    lists[u], mu,
                    f"Verified via bridge path through [{b_node}] to "
                    f"[{', '.join(cs)}]",
                ))
        elif u in ambiguous_anchor_nodes:
            results.append(_row(
                u, UNVERIFIED, "AMBIGUOUS_ANCHOR", 0.00, None, lists[u], mu,
                f"Equal-size verified clusters tied for main classroom (size "
                f"{max_room_size}) - Teacher check{over_note}",
            ))
        elif u in verified:
            results.append(_row(
                u, UNVERIFIED, "MESH_UNANCHORED", 0.00, None, lists[u], mu,
                "Verified cluster could not be anchored to the main class "
                f"- Teacher check{over_note}",
            ))
        elif m[u] == 0:
            rescuers = verified_in_claims.get(u, [])
            if len(rescuers) >= 3:
                results.append(_row(
                    u, UNVERIFIED, "PEER_WITNESS", 0.00, None, lists[u], mu,
                    f"No corroborated mutuals but reported present by "
                    f"[{', '.join(rescuers)}] - likely radio failure - "
                    f"Teacher check{over_note}",
                ))
            else:
                results.append(_row(
                    u, UNVERIFIED, "NONE", 0.00, None, lists[u], mu,
                    "Submitted report with 0 corroborated mutuals - isolated "
                    f"desk or outside spoofer - Teacher check{over_note}",
                ))
        else:
            results.append(_row(
                u, UNVERIFIED, "BELOW_THRESHOLD", 0.00, None, lists[u], mu,
                f"Corroboration below threshold ({m[u]} mutuals, "
                f"needs {t_of[u]}) and bridge paths insufficient - "
                f"Teacher check{over_note}",
            ))

    # Offline Witnesses
    witness_map: dict[str, list[str]] = {}
    for u in lists:
        for peer in lists[u]:
            if peer not in lists:
                witness_map.setdefault(peer, []).append(u)
    for offline_id, witnesses in sorted(witness_map.items()):
        strong_witnesses = [w for w in witnesses if w in witness_authority]
        if len(strong_witnesses) >= 3:
            results.append(_row(
                offline_id, UNVERIFIED, "PEER_WITNESS", 0.00,
                strong_witnesses[0], [], witnesses,
                f"Reported seen by {len(strong_witnesses)} verified peers "
                f"but never submitted - Teacher check",
            ))

    return results


# Component Extraction
def _components(adjacency: dict[str, list[str]]) -> list[set[str]]:
    seen: set[str] = set()
    out: list[set[str]] = []
    for start in sorted(adjacency):
        if start in seen:
            continue
        comp: set[str] = set()
        queue = deque([start])
        seen.add(start)
        while queue:
            cur = queue.popleft()
            comp.add(cur)
            for nbr in adjacency[cur]:
                if nbr not in seen:
                    seen.add(nbr)
                    queue.append(nbr)
        out.append(comp)
    return out


# Result Row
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
