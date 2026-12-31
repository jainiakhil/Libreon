#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Preserves leading and trailing spaces in document passwords (issue #45).

Usage: patch-engine-source.py <source folder>. Run by build-online.sh on $WORK.

The front-end sends the password in the text `load` command as `password=<raw value>`,
which the server splits on spaces, stripping leading and trailing whitespace from the
password. The source is patched in three places so spaces survive the trip:

 1. browser/src/app/Socket.ts: percent-encodes `this._map._docPassword` before appending
    it to the `load` command.
 2. browser/src/app/Socket.ts: percent-encodes `data` in the `loadwithpassword` mobile
    message. On the Android app that message reaches ClientSession, which calls
    loadDocument on the same tokens and therefore now decodes them; a raw value
    containing `%` would be corrupted.
 3. wsd/ClientSession.cpp: decodes the `password` option inside ClientSession::loadDocument
    before passing it to LoadCommand::findOption.

Refuses trees without common/LoadCommand.hpp (older sources also lose spaces between wsd
and kit). Each replacement must match exactly once; running on an already-patched tree is
a no-op and exits 0. All three edits are applied together or neither file is modified.
"""
import pathlib
import sys

SOCKET_REL = "browser/src/app/Socket.ts"
SESSION_REL = "wsd/ClientSession.cpp"
LOAD_CMD_REL = "common/LoadCommand.hpp"

SOCKET_OLD = "msg += ' password=' + this._map._docPassword;"
SOCKET_NEW = "msg += ' password=' + encodeURIComponent(this._map._docPassword);"

MOBILE_OLD = "window.postMobileMessage('loadwithpassword password=' + data);"
MOBILE_NEW = "window.postMobileMessage('loadwithpassword password=' + encodeURIComponent(data));"

SESSION_TARGET = "            const LoadOptionInfo* info = LoadCommand::findOption(name);"
SESSION_INSERT_LINES = (
    "            // Decode percent-encoded passwords so leading/trailing spaces survive splitting (issue #45).",
    '            if (name == "password")',
    "                value = Uri::decode(value);",
)


def read_text(path):
    return path.read_bytes().decode("utf-8")


def write_text(path, text):
    path.write_bytes(text.encode("utf-8"))


def detect_eol(text, needle):
    idx = text.find(needle)
    if idx != -1:
        end = text.find("\n", idx)
        if end > 0 and text[end - 1] == "\r":
            return "\r\n"
    return "\r\n" if "\r\n" in text else "\n"


def apply_patch(text, old, new, what):
    old_count = text.count(old)
    new_count = text.count(new)
    if new_count == 1 and old_count == new.count(old):
        return text, True
    if new_count == 0 and old_count == 1:
        return text.replace(old, new, 1), False
    sys.exit(
        f"patch-engine-source: '{what}' matched {old_count} times "
        f"(patched: {new_count}), expected 1"
    )


def main():
    if len(sys.argv) != 2:
        sys.exit("usage: patch-engine-source.py <source folder>")

    src = pathlib.Path(sys.argv[1])
    if not (src / LOAD_CMD_REL).is_file():
        sys.exit(
            f"patch-engine-source: missing {LOAD_CMD_REL}; source tree is too old "
            "(server-to-kit transfer would also drop password spaces)"
        )

    socket_path = src / SOCKET_REL
    session_path = src / SESSION_REL
    for path in (socket_path, session_path):
        if not path.is_file():
            sys.exit(f"patch-engine-source: missing {path}")

    socket_orig = read_text(socket_path)
    session_orig = read_text(session_path)

    eol = detect_eol(session_orig, SESSION_TARGET)
    session_new = eol.join(SESSION_INSERT_LINES) + eol + SESSION_TARGET

    socket_patched, socket_done = apply_patch(
        socket_orig, SOCKET_OLD, SOCKET_NEW, f"{SOCKET_REL} password encode"
    )
    socket_patched, mobile_done = apply_patch(
        socket_patched, MOBILE_OLD, MOBILE_NEW, f"{SOCKET_REL} mobile password encode"
    )
    session_patched, session_done = apply_patch(
        session_orig, SESSION_TARGET, session_new, f"{SESSION_REL} password decode"
    )

    if socket_done and mobile_done and session_done:
        print(f"patch-engine-source: already patched in {src}")
        return
    if socket_done or mobile_done or session_done:
        sys.exit("patch-engine-source: tree is only partially patched; refusing to continue")

    write_text(socket_path, socket_patched)
    try:
        write_text(session_path, session_patched)
    except OSError:
        write_text(socket_path, socket_orig)
        raise

    print(f"patched the engine source in {src}")


if __name__ == "__main__":
    main()
