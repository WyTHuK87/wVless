#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Fetch configured text sources and build a deduplicated VLESS link list."""

from __future__ import annotations

import re
import socket
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from urllib.parse import urlsplit
from uuid import UUID

ROOT = Path(__file__).resolve().parent
SOURCES_FILE = ROOT / "sources.txt"
OUTPUT_FILE = ROOT / "dist" / "vless.txt"
MAX_SOURCE_BYTES = 2 * 1024 * 1024
TIMEOUT_SECONDS = 15
VLESS_RE = re.compile(r"vless://[^\s\"'<>]+", re.IGNORECASE)

TCP_TIMEOUT = 2.0
TCP_WORKERS = 50
MAX_REAL_TEST = 200
REAL_TEST_TIMEOUT = 60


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


def valid_vless(link: str) -> bool:
    try:
        parsed = urlsplit(link)
        if parsed.scheme.lower() != "vless":
            return False
        UUID(parsed.username or "")
        if not parsed.hostname:
            return False
        port = parsed.port
        if port is None or not 1 <= port <= 65535:
            return False
        return True
    except (ValueError, TypeError):
        return False


def tcp_ping(link: str, timeout: float = TCP_TIMEOUT) -> tuple[str, bool, float]:
    """TCP-пинг одной VLESS-ссылки, возвращает (link, alive, rtt_ms)."""
    try:
        parsed = urlsplit(link)
        host = parsed.hostname
        port = parsed.port
        if not host or not port:
            return link, False, 9999.0
        start = time.monotonic()
        with socket.create_connection((host, port), timeout=timeout):
            rtt = (time.monotonic() - start) * 1000
        return link, True, rtt
    except Exception:
        return link, False, 9999.0


def filter_working_links(links: list[str]) -> list[str]:
    """TCP-отсев, реальная проверка топ-200. Сохраняем только TCP-живые:
    реально проверенные — в начале, остальные TCP-живые — после них."""
    if not links:
        return []

    # --- 1. TCP-пинг всех ссылок, параллельно ---
    print(f"[tcp] TCP-пинг {len(links)} ссылок...")
    alive: list[tuple[str, float]] = []
    with ThreadPoolExecutor(max_workers=TCP_WORKERS) as pool:
        futures = [pool.submit(tcp_ping, link) for link in links]
        for fut in as_completed(futures):
            link, ok, rtt = fut.result()
            if ok:
                alive.append((link, rtt))

    print(f"[tcp] Живых: {len(alive)} / {len(links)}")
    if not alive:
        return []

    alive_links = [link for link, _ in alive]

    # --- 2. Сортировка по TCP RTT, берём первые MAX_REAL_TEST ---
    alive.sort(key=lambda x: x[1])
    to_test = [link for link, _ in alive[:MAX_REAL_TEST]]
    print(f"[test] Отправляю на реальную проверку {len(to_test)} лучших ссылок (таймаут {REAL_TEST_TIMEOUT}с)...")

    # --- 3. Реальная проверка через python-v2ray ---
    working: list[str] = []
    try:
        from python_v2ray.config_parser import parse_uri
        from python_v2ray.downloader import BinaryDownloader
        from python_v2ray.tester import ConnectionTester
    except ImportError:
        print("[warn] python-v2ray не установлен, реальная проверка пропущена")
        return alive_links

    downloader = BinaryDownloader(ROOT)
    downloader.ensure_all()

    tag_to_link: dict[str, str] = {}
    parsed = []
    for uri in to_test:
        p = parse_uri(uri)
        if p:
            parsed.append(p)
            tag = getattr(p, "tag", None) or getattr(p, "name", None) or getattr(p, "remark", None)
            if tag:
                tag_to_link[tag] = uri

    if parsed:
        tester = ConnectionTester(
            vendor_path=str(ROOT / "vendor"),
            core_engine_path=str(ROOT / "core_engine"),
        )
        results = tester.test_uris(parsed, timeout=REAL_TEST_TIMEOUT)
        for r in results:
            if r.get("status") == "success":
                tag = r.get("tag")
                link = tag_to_link.get(tag)
                if link:
                    working.append(link)

    print(f"[test] Реально рабочих: {len(working)} / {len(parsed)}")

    # --- 4. Итог: реально проверенные в начале, остальные TCP-живые после ---
    working_set = set(working)
    rest_alive = [link for link in alive_links if link not in working_set]
    result = list(dict.fromkeys(working + rest_alive))
    return result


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
    links = filter_working_links(links)

    OUTPUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT_FILE.write_text(
        "\n".join(links) + ("\n" if links else ""),
        encoding="utf-8",
    )
    print(f"Sources: {len(sources)} | Valid unique links: {len(links)}")
    print(f"Output: {OUTPUT_FILE.relative_to(ROOT)}")
    return 

if __name__ == "__main__":
    sys.exit(main())
