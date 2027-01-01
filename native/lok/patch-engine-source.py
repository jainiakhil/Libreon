#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Small fixes to the Collabora Online source, applied by build-online.sh before it builds.

Usage: patch-engine-source.py <source folder>. Running it again changes nothing. Each replacement
must match exactly once, so a newer upstream fails loudly instead of half working.

 1. Spaces in document passwords (issue #45, found and first patched by @vadd98 in PR #46). The
    password travels inside the "load" command, which is split at spaces twice: on its way from
    the page to the document broker, and from there to the engine. The page now percent-encodes it
    (patch-front-end.py), and every reader decodes it.
"""
import pathlib
import sys

EDITS = [
    ("common/Session.cpp",
     "        _docPassword = std::move(value);\n",
     "        _docPassword = Uri::decode(value);\n"),
    ("wsd/ClientSession.cpp",
     "                setDocPassword(docPassword);\n",
     "                setDocPassword(Uri::decode(docPassword));\n"),
    ("wsd/ClientSession.cpp",
     '            oss << " password=" << getDocPassword();\n',
     '            appendEncodedLoadToken(oss, "password", getDocPassword());\n'),
]


def main():
    source = pathlib.Path(sys.argv[1])
    texts = {}
    for name, old, new in EDITS:
        text = texts.get(name) or (source / name).read_text(encoding="utf-8")
        if text.count(new) == 1 and old not in text:
            texts[name] = text
            continue
        if text.count(old) != 1:
            sys.exit(f"patch-engine-source: {name}: expected one match, found {text.count(old)}: {old.strip()}")
        texts[name] = text.replace(old, new)
    for name, text in texts.items():
        path = source / name
        if path.read_text(encoding="utf-8") != text:
            path.write_text(text, encoding="utf-8")
            print("patched", name)


main()
