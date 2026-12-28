#!/usr/bin/env python3
"""Generate a deterministic CycloneDX 1.5 JSON SBOM for an Aptura release build.

Reads the resolved runtime dependency graph produced by `writeReleaseRuntimeDependencies`
(`group:artifact:version <- parent1, parent2`) and optionally the pinned LGPL FFmpeg
bundle properties (`gradle/ffmpeg-bundle.properties`).

Output is byte-for-byte deterministic for identical inputs (sorted components, sorted
dependency edges, no random UUIDs or wall-clock timestamps unless `--timestamp` is given).

Exit codes:
  0  SBOM written cleanly
  2  bad input: missing, unreadable, empty, or malformed report or bundle properties
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path
from typing import Iterable

OK, BAD_INPUT = 0, 2

DEPENDENCY_LINE = re.compile(r"^([\w.\-]+):([\w.\-]+):(\S+)\s*<-\s*(.+)$")
ROOT_PROJECT_PREFIX = "project "
SHA256_HEX = re.compile(r"^[0-9a-f]{64}$")
BUNDLE_TAG_FROM_URL = re.compile(r"/download/([^/]+)/")


def _maven_purl(group: str, artifact: str, version: str) -> str:
    return f"pkg:maven/{group}/{artifact}@{version}"


def _parent_ref(parent: str, root_ref: str) -> str:
    cleaned = parent.strip()
    if cleaned.startswith(ROOT_PROJECT_PREFIX):
        return root_ref
    parts = cleaned.split(":")
    if len(parts) == 3 and all(parts):
        return _maven_purl(parts[0], parts[1], parts[2])
    return cleaned


def parse_dependency_report(text: str) -> list[tuple[str, str, str, list[str]]]:
    """Parse `group:artifact:version <- parent1, parent2` lines; reject malformed lines loudly."""
    entries: list[tuple[str, str, str, list[str]]] = []
    for line_no, raw in enumerate(text.splitlines(), start=1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        match = DEPENDENCY_LINE.match(line)
        if not match:
            raise ValueError(f"dependency report line {line_no} is malformed: {raw!r}")
        group, artifact, version, parents_raw = match.groups()
        parents = [p.strip() for p in parents_raw.split(",") if p.strip()]
        if not parents:
            raise ValueError(f"dependency report line {line_no} has no parents: {raw!r}")
        entries.append((group, artifact, version, parents))
    if not entries:
        raise ValueError("dependency report contains no dependencies")
    return entries


def parse_ffmpeg_bundle(text: str) -> dict[str, str]:
    """Parse key=value entries from `gradle/ffmpeg-bundle.properties` and validate required fields."""
    props: dict[str, str] = {}
    for line_no, raw in enumerate(text.splitlines(), start=1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            raise ValueError(f"ffmpeg bundle line {line_no} is not key=value: {raw!r}")
        key, value = line.split("=", 1)
        props[key.strip()] = value.strip()

    url = props.get("url", "")
    sha256 = props.get("sha256", "")
    decoders = props.get("decoders", "")
    if not url:
        raise ValueError("ffmpeg bundle properties missing required 'url'")
    if not SHA256_HEX.match(sha256):
        raise ValueError(f"ffmpeg bundle 'sha256' must be 64 lowercase hex characters, got {sha256!r}")
    if not decoders or not any(d.strip() for d in decoders.split(",")):
        raise ValueError("ffmpeg bundle properties missing required 'decoders'")
    return {"url": url, "sha256": sha256, "decoders": ",".join(sorted(d.strip() for d in decoders.split(",") if d.strip()))}


def build_sbom(
    dependencies: Iterable[tuple[str, str, str, list[str]]],
    *,
    app_name: str = "aptura-android",
    app_group: str = "org.aptura.player",
    app_version: str = "1.0.0",
    ffmpeg_bundle: dict[str, str] | None = None,
    timestamp: str | None = None,
) -> dict:
    """Build a sorted, deterministic CycloneDX 1.5 JSON dictionary."""
    root_ref = f"pkg:generic/{app_group}/{app_name}@{app_version}"
    components_by_ref: dict[str, dict] = {}
    depends_on: dict[str, set[str]] = {root_ref: set()}

    for group, artifact, version, parents in dependencies:
        ref = _maven_purl(group, artifact, version)
        components_by_ref[ref] = {
            "type": "library",
            "bom-ref": ref,
            "group": group,
            "name": artifact,
            "version": version,
            "purl": ref,
            "scope": "required",
        }
        depends_on.setdefault(ref, set())
        for parent in parents:
            parent_ref = _parent_ref(parent, root_ref)
            depends_on.setdefault(parent_ref, set()).add(ref)

    if ffmpeg_bundle is not None:
        tag_match = BUNDLE_TAG_FROM_URL.search(ffmpeg_bundle["url"])
        bundle_version = tag_match.group(1) if tag_match else ffmpeg_bundle["sha256"][:12]
        bundle_ref = f"pkg:generic/org.aptura.player/ffmpeg-audio-bundle@{bundle_version}"
        components_by_ref[bundle_ref] = {
            "type": "library",
            "bom-ref": bundle_ref,
            "group": "org.aptura.player",
            "name": "ffmpeg-audio-bundle",
            "version": bundle_version,
            "purl": bundle_ref,
            "scope": "required",
            "hashes": [{"alg": "SHA-256", "content": ffmpeg_bundle["sha256"]}],
            "licenses": [{"license": {"id": "LGPL-2.1-or-later"}}],
            "externalReferences": [{"type": "distribution", "url": ffmpeg_bundle["url"]}],
            "properties": [{"name": "aptura:ffmpeg:decoders", "value": ffmpeg_bundle["decoders"]}],
        }
        depends_on[root_ref].add(bundle_ref)
        depends_on.setdefault(bundle_ref, set())

    metadata: dict = {
        "component": {
            "type": "application",
            "bom-ref": root_ref,
            "group": app_group,
            "name": app_name,
            "version": app_version,
            "licenses": [{"license": {"id": "Apache-2.0"}}],
        }
    }
    if timestamp:
        metadata["timestamp"] = timestamp

    dependency_list = []
    for ref in sorted(depends_on):
        children = sorted(depends_on[ref])
        entry: dict = {"ref": ref}
        if children:
            entry["dependsOn"] = children
        dependency_list.append(entry)

    return {
        "bomFormat": "CycloneDX",
        "specVersion": "1.5",
        "version": 1,
        "metadata": metadata,
        "components": [components_by_ref[k] for k in sorted(components_by_ref)],
        "dependencies": dependency_list,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Generate a deterministic CycloneDX 1.5 JSON SBOM for Aptura.")
    parser.add_argument("report", help="Path to release-runtime-dependencies.txt")
    parser.add_argument("--ffmpeg-bundle", dest="ffmpeg_bundle", help="Path to gradle/ffmpeg-bundle.properties")
    parser.add_argument("--app-version", dest="app_version", default="1.0.0", help="App version for metadata.component")
    parser.add_argument("--timestamp", help="Optional RFC 3339 timestamp; omitted by default for reproducibility")
    parser.add_argument("--output", "-o", required=True, help="Destination JSON file path")
    args = parser.parse_args(argv)

    try:
        report_text = Path(args.report).read_text(encoding="utf-8")
        entries = parse_dependency_report(report_text)
        ffmpeg_info = None
        if args.ffmpeg_bundle:
            bundle_text = Path(args.ffmpeg_bundle).read_text(encoding="utf-8")
            ffmpeg_info = parse_ffmpeg_bundle(bundle_text)
    except (OSError, ValueError) as exc:
        print(f"cannot generate SBOM: {exc}", file=sys.stderr)
        return BAD_INPUT

    sbom = build_sbom(
        entries,
        app_version=args.app_version,
        ffmpeg_bundle=ffmpeg_info,
        timestamp=args.timestamp,
    )
    out_path = Path(args.output)
    try:
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(sbom, indent=2) + "\n", encoding="utf-8")
    except OSError as exc:
        print(f"cannot write SBOM to {out_path}: {exc}", file=sys.stderr)
        return BAD_INPUT

    print(f"[PASS] wrote CycloneDX 1.5 SBOM with {len(sbom['components'])} component(s) to {out_path}")
    return OK


if __name__ == "__main__":
    raise SystemExit(main())
