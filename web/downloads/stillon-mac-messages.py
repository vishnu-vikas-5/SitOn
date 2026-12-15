#!/usr/bin/env python3
"""
StillOn Local macOS Messages Exporter (100% offline, zero external packages).
Reads recent Apple Messages from ~/Library/Messages/chat.db locally on your Mac
and writes `stillon-mac-messages.txt` ready to drop into StillOn Web (or Android).

Requires Terminal to have Full Disk Access in:
  System Settings -> Privacy & Security -> Full Disk Access
"""

import argparse
import datetime
import os
import sqlite3
import sys

APPLE_EPOCH_OFFSET = 978307200  # seconds between 1970-01-01 and 2001-01-01


def apple_ns_to_local_dt(raw_date):
    if not raw_date:
        return None
    # Modern macOS stores nanoseconds since 2001-01-01; older stores seconds
    secs = raw_date / 1_000_000_000 if raw_date > 1_000_000_000_000 else raw_date
    return datetime.datetime.fromtimestamp(secs + APPLE_EPOCH_OFFSET)


def export_messages(days: int, output_path: str) -> int:
    db_path = os.path.expanduser("~/Library/Messages/chat.db")
    if not os.path.exists(db_path):
        print(f"Messages database not found at {db_path}", file=sys.stderr)
        return 1

    cutoff_dt = datetime.datetime.now() - datetime.timedelta(days=days)
    cutoff_apple_ns = int((cutoff_dt.timestamp() - APPLE_EPOCH_OFFSET) * 1_000_000_000)

    try:
        conn = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    except sqlite3.OperationalError as exc:
        print(
            "Cannot open ~/Library/Messages/chat.db.\n"
            "Grant Full Disk Access to Terminal in System Settings -> Privacy & Security -> Full Disk Access.\n"
            f"Details: {exc}",
            file=sys.stderr,
        )
        return 2

    query = """
        SELECT
            m.date,
            COALESCE(NULLIF(c.display_name, ''), NULLIF(h.id, ''), 'Messages') AS chat_label,
            CASE WHEN m.is_from_me = 1 THEN 'You' ELSE COALESCE(h.id, 'Contact') END AS sender,
            m.text
        FROM message m
        LEFT JOIN chat_message_join cmj ON cmj.message_id = m.ROWID
        LEFT JOIN chat c ON c.ROWID = cmj.chat_id
        LEFT JOIN handle h ON h.ROWID = m.handle_id
        WHERE m.text IS NOT NULL
          AND TRIM(m.text) != ''
          AND m.date >= ?
        ORDER BY m.date ASC
    """
    rows = conn.execute(query, (cutoff_apple_ns,)).fetchall()
    conn.close()

    lines = []
    for raw_date, chat_label, sender, text in rows:
        dt = apple_ns_to_local_dt(raw_date)
        if not dt:
            continue
        clean_text = " ".join(str(text).splitlines()).strip()
        if not clean_text:
            continue
        ts_str = dt.strftime("%Y-%m-%d, %H:%M:%S")
        lines.append(f"[{ts_str}] {sender} ({chat_label}): {clean_text}")

    with open(output_path, "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + ("\n" if lines else ""))

    print(f"Exported {len(lines)} local Messages entries (last {days} days) -> {output_path}")
    print("Now open StillOn Web -> 'Import Real Chat' and select this file.")
    return 0


def main():
    parser = argparse.ArgumentParser(description="Export local macOS Messages to StillOn format")
    parser.add_argument("--days", type=int, default=7, help="Number of past days to read (default: 7)")
    parser.add_argument(
        "--out",
        default=os.path.expanduser("~/Desktop/stillon-mac-messages.txt"),
        help="Output .txt path (default: ~/Desktop/stillon-mac-messages.txt)",
    )
    args = parser.parse_args()
    sys.exit(export_messages(args.days, args.out))


if __name__ == "__main__":
    main()
