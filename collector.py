#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Fetch configured text sources and build a deduplicated VLESS link list."""

from __future__ import annotations

import ipaddress
import re
import sys
import urllib.request
from pathlib import Path
from urllib.parse import urlsplit
from uuid import UUID

ROOT = Path(__file__).resolve().parent
SOURCES_FILE = ROOT / "sources.txt"
OUTPUT_FILE = ROOT / "dist" / "vless.txt"
MAX_SOURCE_BYTES = 2 * 1024 * 1024
TIMEOUT_SECONDS = 15
VLESS_RE = re.compile(r"vless://[^\\s\\\"'<>]+", re.IGNORECASE)
DOMAIN_LABEL_RE = re.compile(r"^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$", re.IGNORECASE)


def load_sources() -> list[str]:
    if not SOURCES_FILE.exists():
        return []
    result = []
    for line in SOURCES_FILE.read_text(encoding="utf-8").splitlines():
        value = line.strip()
        if value and not value.startswith("#"):
            if value.startswith("https://"):
                result.append(value)
            else:
                print(f"[skip] Source must use HTTPS: {value[:80]}")
    return list(dict.fromkeys(result))


def fetch_text(url: str) -> str:
    request = urllib.request.Request(
        url,
        headers={"User-Agent": "wVless-catalog/1.0", "Accept": "text/plain,*/*"},
    )
    with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS) as response:
        data = response.read(MAX_SOURCE_BYTES + 1)
    if len(data) > MAX_SOURCE_BYTES:
        raise ValueError("source exceeds 2 MiB limit")
    return data.decode("utf-8-sig", errors="replace")


def valid_host(host: str) -> bool:
    if not host or any(ch.isspace() for ch in host):
        return False

    # urlsplit removes IPv6 brackets from .hostname.
    try:
        ipaddress.ip_address(host)
        return True
    except ValueError:
        pass

    # Accept DNS names, including internationalized names via IDNA.
    try:
        ascii_host = host.rstrip(".").encode("idna").decode("ascii")
    except UnicodeError:
        return False

    if not ascii_host or len(ascii_host) > 253:
        return False
    labels = ascii_host.split(".")
    return all(DOMAIN_LABEL_RE.fullmatch(label) for label in labels)


def valid_vless(link: str) -> bool:
    try:
        if not link or any(ch.isspace() or ord(ch) < 32 for ch in link):
            return False

        parsed = urlsplit(link)
        if parsed.scheme.lower() != "vless":
            return False
        if not parsed.netloc or parsed.password is not None:
            return False

        # A VLESS URI must contain a UUID as its user information.
        UUID(parsed.username or "")

        host = parsed.hostname
        if not valid_host(host or ""):
            return False

        port = parsed.port
        if port is None or not 1 <= port <= 65535:
            return False

        # VLESS links do not use a URL path; labels belong in the fragment.
        if parsed.path not in ("", "/"):
            return False

        return True
    except (ValueError, TypeError):
        return False


def main() -> int:
    sources = load_sources()
    found: dict[str, str] = {}

    for source in sources:
        try:
            text = fetch_text(source)
            for match in VLESS_RE.findall(text):
                link = match.rstrip(".,;)")
                if valid_vless(link):
                    found.setdefault(link, link)
        except Exception as exc:
            print(f"[error] {source}: {exc}")

    links = sorted(found.values())
    OUTPUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT_FILE.write_text(
        "\\n".join(links) + ("\\n" if links else ""),
        encoding="utf-8",
    )
    print(f"Sources: {len(sources)} | Valid unique links: {len(links)}")
    print(f"Output: {OUTPUT_FILE.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
