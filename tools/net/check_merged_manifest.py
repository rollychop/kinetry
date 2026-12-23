#!/usr/bin/env python3
"""Checks the download-only network setup in the merged manifest (docs/diet-plan.md §7e).

Usage: python3 -I tools/net/check_merged_manifest.py debug release
Run from the repository root after a Gradle build of those variants. For each variant it reads the merged
AndroidManifest.xml under app/build/intermediates and fails (exit 1) unless:
- the permissions are exactly the expected ones (INTERNET and ACCESS_NETWORK_STATE are the network ones);
- datatransport's TransportBackendDiscovery service and its CCT backend meta-data are gone;
- the application sets android:networkSecurityConfig and allows no cleartext;
- the network security config trusts only the dead CA in its base config, lists exactly the hosts of
  core/net/allowed-hosts.txt (no subdomains) with system CAs, has no user CAs and no debug overrides;
- the dead CA file matches tools/net/kt_dead_ca.sha256.
The network security config is read from app/src/main/res/xml (the source), not from the packaged APK; no
other variant or flavour has its own copy today. Python standard library only.
"""
import hashlib
import os
import sys
import xml.etree.ElementTree as ET

A = "{http://schemas.android.com/apk/res/android}"

# Permissions the merged manifest may hold. Anything new must be added here on purpose.
EXPECTED_PERMISSIONS = {
    "android.permission.CAMERA",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.health.WRITE_EXERCISE",
    # D3: Settings → Food and body → Save weigh-ins to Health Connect (opt-in, write only; nothing is read).
    "android.permission.health.WRITE_WEIGHT",
    # Download-only network (food packs) and WorkManager's wait for Wi-Fi.
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    # WorkManager: wake lock while a download runs, and rescheduling a waiting download after a reboot.
    "android.permission.WAKE_LOCK",
    "android.permission.RECEIVE_BOOT_COMPLETED",
}
# androidx.core adds <applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION (signature-level, app-private).
DYNAMIC_SUFFIX = ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

TRANSPORT_DISCOVERY = "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery"
CCT_BACKEND = "backend:com.google.android.datatransport.cct.CctBackendFactory"


def find_manifest(variant):
    hits = []
    for root, _dirs, files in os.walk("app/build/intermediates"):
        if "AndroidManifest.xml" in files and "merged_manifest" in root and f"/{variant}" in root:
            hits.append(os.path.join(root, "AndroidManifest.xml"))
    hits.sort(key=lambda p: ("packaged" in p, "bundle" in p, len(p)))
    return hits[0] if hits else None


def read_hosts():
    with open("core/net/allowed-hosts.txt", encoding="utf-8") as f:
        return {l.strip() for l in f if l.strip() and not l.startswith("#")}


def check_nsc(errors):
    path = "app/src/main/res/xml/network_security_config.xml"
    root = ET.parse(path).getroot()
    if root.find("debug-overrides") is not None:
        errors.append("NSC has debug-overrides")
    base = root.find("base-config")
    if base is None or base.get("cleartextTrafficPermitted") != "false":
        errors.append("NSC base-config must set cleartextTrafficPermitted=false")
    else:
        srcs = [c.get("src") for c in base.iter("certificates")]
        if srcs != ["@raw/kt_dead_ca"]:
            errors.append(f"NSC base-config trust anchors must be only @raw/kt_dead_ca, got {srcs}")
    hosts = set()
    for dc in root.findall("domain-config"):
        if dc.get("cleartextTrafficPermitted") != "false":
            errors.append("NSC domain-config must set cleartextTrafficPermitted=false")
        for d in dc.findall("domain"):
            if d.get("includeSubdomains") != "false":
                errors.append(f"NSC domain {d.text} must not include subdomains")
            hosts.add((d.text or "").strip())
        srcs = [c.get("src") for c in dc.iter("certificates")]
        if srcs != ["system"]:
            errors.append(f"NSC domain-config anchors must be only system, got {srcs}")
    if any(c.get("src") == "user" for c in root.iter("certificates")):
        errors.append("NSC trusts user CAs")
    expected = read_hosts()
    if hosts != expected:
        errors.append(f"NSC hosts {sorted(hosts)} != core/net/allowed-hosts.txt {sorted(expected)}")
    with open("app/src/main/res/raw/kt_dead_ca.pem", "rb") as f:
        digest = hashlib.sha256(f.read()).hexdigest()
    with open("tools/net/kt_dead_ca.sha256", encoding="utf-8") as f:
        pinned = f.read().strip()
    if digest != pinned:
        errors.append(f"dead CA hash {digest} != tools/net/kt_dead_ca.sha256 {pinned}")


def check_manifest(path, errors):
    root = ET.parse(path).getroot()
    perms = {p.get(A + "name") for p in root.iter("uses-permission")}
    perms |= {p.get(A + "name") for p in root.iter("uses-permission-sdk-23")}
    extra = {p for p in perms - EXPECTED_PERMISSIONS if not p.endswith(DYNAMIC_SUFFIX)}
    missing = {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"} - perms
    if extra:
        errors.append(f"{path}: unexpected permissions {sorted(extra)} (all: {sorted(perms)})")
    if missing:
        errors.append(f"{path}: missing permissions {sorted(missing)}")
    app = root.find("application")
    for svc in root.iter("service"):
        if svc.get(A + "name") == TRANSPORT_DISCOVERY:
            errors.append(f"{path}: {TRANSPORT_DISCOVERY} is still declared")
    for md in root.iter("meta-data"):
        if md.get(A + "name") == CCT_BACKEND:
            errors.append(f"{path}: {CCT_BACKEND} meta-data is still declared")
    if app is None or not (app.get(A + "networkSecurityConfig") or "").endswith("xml/network_security_config"):
        errors.append(f"{path}: application has no networkSecurityConfig")
    if app is not None and app.get(A + "usesCleartextTraffic") == "true":
        errors.append(f"{path}: usesCleartextTraffic=true")
    print(f"{path}: permissions {sorted(perms)}")


def main(argv):
    variants = argv[1:] or ["debug"]
    errors = []
    check_nsc(errors)
    for v in variants:
        m = find_manifest(v)
        if not m:
            errors.append(f"no merged manifest for {v} under app/build/intermediates")
            continue
        check_manifest(m, errors)
    for e in errors:
        print("FAIL:", e)
    if errors:
        return 1
    print("Merged manifest checks passed for", ", ".join(variants))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
