#!/usr/bin/env python3
"""Fails if network code appears outside :core:net (docs/diet-plan.md §7c).

Usage: python3 -I tools/net/check_net_usage.py   (from the repository root)
Kotlin and Java sources outside core/net/ may not mention okhttp3, HttpURLConnection, HttpsURLConnection,
openConnection(, openStream(, WebView or DownloadManager, and no Gradle build file other than core/net's may
declare OkHttp. tools/ (local test runners) is not app code and is skipped. Python standard library only.
"""
import os
import re
import sys

PATTERN = re.compile(r"okhttp3|HttpURLConnection|HttpsURLConnection|openConnection\(|openStream\(|WebView|DownloadManager")
SKIP_DIRS = {".git", "build", ".gradle", "tools", "node_modules"}


def main():
    errors = []
    for root, dirs, files in os.walk("."):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        rel = os.path.relpath(root, ".")
        in_net = rel == os.path.join("core", "net") or rel.startswith(os.path.join("core", "net") + os.sep)
        for name in files:
            path = os.path.join(root, name)
            if name.endswith((".kt", ".java")) and not in_net:
                with open(path, encoding="utf-8", errors="replace") as f:
                    for i, line in enumerate(f, 1):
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
