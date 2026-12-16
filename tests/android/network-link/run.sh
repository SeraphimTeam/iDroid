#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Exercise the real NetworkLink against scripted, asynchronous Android callbacks.
# No sockets, Android SDK, firmware, or device required.
set -eu
cd "$(dirname "$0")/../../.."
src=tests/android/network-link
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
if command -v javac >/dev/null 2>&1; then
    set -- javac --release 8
else
    set -- java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -Xlint:-options
fi
"$@" -Xlint:all -encoding UTF-8 -d "$tmp" app/src/dev/idroid/panel/NetworkLink.java \
    "$src"/android/*/*.java "$src"/dev/idroid/panel/*.java
java -cp "$tmp" dev.idroid.panel.NetworkLinkTest "$tmp"
