#!/usr/bin/env python3
"""Promotes the checked beta content index to stable (reviews/3d-packs-plan.md §3.4, review R-W3): the stable
payload is the live beta payload with only seq, channel and published changed, never a fresh build from main.

    python3 -I tools/content/promote.py BETA_ENVELOPE --keys tools/content/keys --seq N --published STAMP --out p.json

BETA_ENVELOPE is the live index-beta.json. Before anything is written: its signature must verify (openssl) with the
committed public key it names (KEYS/<kid>.pub.pem), its payload must be canonical (the bytes build_index.py writes),
on the beta channel, with a seq below N. The output is checked the same way the other way round: decoded, it differs
from the beta payload in seq, channel and published only. Standard library + openssl; no key needed (the signing
job signs the output as it signs any payload).
"""
import argparse
import base64
import json
import os
import re
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_index  # noqa: E402

KID = re.compile(r"k[0-9]{1,3}")
CHANGED = {"seq", "channel", "published"}
MAX_SEQ = 1 << 53


class PromoteError(Exception):
    pass


def whole(v):
    return isinstance(v, int) and not isinstance(v, bool)


def open_beta(env_bytes, keys_dir):
    """The verified beta payload bytes of a live envelope."""
    try:
        env = json.loads(env_bytes.decode("utf-8"))
    except (UnicodeDecodeError, ValueError) as e:
        raise PromoteError(f"beta envelope is not JSON: {e}")
    if not isinstance(env, dict) or set(env) != {"v", "kid", "alg", "payload", "sig"}:
        raise PromoteError("beta envelope: unexpected fields")
    if not whole(env["v"]) or env["v"] != 1 or env["alg"] != "ES256":
        raise PromoteError("beta envelope: version or algorithm")
    kid = env["kid"]
    if not isinstance(kid, str) or not KID.fullmatch(kid):
        raise PromoteError("beta envelope: kid")
    pub = os.path.join(keys_dir, kid + ".pub.pem")
    if not os.path.isfile(pub):
        raise PromoteError(f"no committed public key {kid}.pub.pem")
    try:
        payload = base64.b64decode(env["payload"], validate=True)
        sig = base64.b64decode(env["sig"], validate=True)
    except (TypeError, ValueError):
        raise PromoteError("beta envelope: base64")
    with tempfile.TemporaryDirectory() as t:
        p, s = os.path.join(t, "payload"), os.path.join(t, "sig.der")
        with open(p, "wb") as f:
            f.write(payload)
        with open(s, "wb") as f:
            f.write(sig)
        r = subprocess.run(["openssl", "dgst", "-sha256", "-verify", pub, "-signature", s, p], capture_output=True)
    if r.returncode != 0:
        raise PromoteError("the beta signature does not verify")
    return payload


def promote(env_bytes, keys_dir, seq, published):
    if not whole(seq) or not 1 <= seq <= MAX_SEQ:
        raise PromoteError(f"seq {seq!r}")
    if not build_index.STAMP.fullmatch(published or ""):
        raise PromoteError("published: YYYY-MM-DDTHH:MM:SSZ")
    payload = open_beta(env_bytes, keys_dir)
    try:
        beta = json.loads(payload.decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        raise PromoteError("beta payload is not JSON")
    if not isinstance(beta, dict) or build_index.canonical(beta) != payload:
        raise PromoteError("beta payload is not canonical (not written by build_index.py)")
    if beta.get("channel") != "beta":
        raise PromoteError(f"source channel {beta.get('channel')!r}, want beta")
    if not whole(beta.get("seq")) or beta["seq"] >= seq:
        raise PromoteError(f"seq {seq} is not above the beta seq {beta.get('seq')!r}")
    stable = dict(beta, seq=seq, channel="stable", published=published)
    out = build_index.canonical(stable)
    back = json.loads(out.decode("utf-8"))
    changed = {k for k in set(beta) | set(back) if beta.get(k) != back.get(k)}
    if not changed <= CHANGED or back["channel"] != "stable" or back["seq"] != seq:
        raise PromoteError(f"promoted payload differs in {sorted(changed - CHANGED)}")
    return out, beta, changed


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("beta")
    ap.add_argument("--keys", default=os.path.join(HERE, "keys"))
    ap.add_argument("--seq", type=int, required=True)
    ap.add_argument("--published", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args(argv)
    if not os.path.isfile(a.beta):
        print(f"FAIL: no live beta index ({a.beta}): publish beta first")
        return 1
    with open(a.beta, "rb") as f:
        env = f.read()
    try:
        out, beta, changed = promote(env, a.keys, a.seq, a.published)
    except PromoteError as e:
        print(f"FAIL: {e}")
        return 1
    with open(a.out, "wb") as f:
        f.write(out)
    print(f"promoted beta seq {beta['seq']} to stable seq {a.seq} ({len(out)} bytes); changed: {', '.join(sorted(changed))}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
