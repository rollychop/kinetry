#!/usr/bin/env python3
"""Fails if network code appears outside :core:net (docs/diet-plan.md §7c).

Usage: python3 -I tools/net/check_net_usage.py   (from the repository root)
Kotlin and Java sources outside core/net/ may not mention okhttp3, HttpURLConnection, HttpsURLConnection,
openConnection(, openStream(, java.net.URL, URL(...), .toURL(), raw sockets (Socket(, SSLSocket,
SocketFactory, DatagramSocket), WebView or DownloadManager, and no Gradle build file other than core/net's may
declare OkHttp. Skipped: the top-level tools/ folder (local test runners, not app code) and Gradle's build/
output folders (a build/ folder next to a Gradle build file, or at the top). Python standard library only.
"""
import os
import re
import sys

PATTERN = re.compile(r"okhttp3|HttpURLConnection|HttpsURLConnection|openConnection\(|openStream\(|WebView|DownloadManager"
                     r"|java\.net\.URL\b|\bURL\(|\.toURL\(\)|\bSocket\(|SSLSocket|SocketFactory|DatagramSocket")
SKIP_ANYWHERE = {".git", ".gradle", "node_modules"}
SKIP_TOP = {"tools", "build"}


def skipped(root, d):
    """True for folders that aren't app source: see the module docstring."""
    if d in SKIP_ANYWHERE:
        return True
    if os.path.normpath(root) == "." and d in SKIP_TOP:
        return True
    return d == "build" and any(os.path.exists(os.path.join(root, g)) for g in ("build.gradle.kts", "build.gradle"))


def main():
    errors = []
    for root, dirs, files in os.walk("."):
        dirs[:] = [d for d in dirs if not skipped(root, d)]
        rel = os.path.relpath(root, ".")
        in_net = rel == os.path.join("core", "net") or rel.startswith(os.path.join("core", "net") + os.sep)
        for name in files:
            path = os.path.join(root, name)
            if name.endswith((".kt", ".java")) and not in_net:
                with open(path, encoding="utf-8", errors="replace") as f:
                    for i, line in enumerate(f, 1):
                        code = line.strip()
                        if code.startswith(("*", "//", "/*")):
                            continue  # comments may name what they guard against
                        if PATTERN.search(line):
                            errors.append(f"{path}:{i}: network code outside core/net: {line.strip()}")
            if name in ("build.gradle.kts", "build.gradle") and not in_net:
                with open(path, encoding="utf-8") as f:
                    if re.search(r"okhttp", f.read(), re.IGNORECASE):
                        errors.append(f"{path}: only core/net may declare OkHttp")
    for e in errors:
        print("FAIL:", e)
    if errors:
        return 1
    print("Network code is only in core/net.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
